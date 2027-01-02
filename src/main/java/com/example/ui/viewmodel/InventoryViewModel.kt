package com.example.ui.viewmodel

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.InventoryApp
import com.example.data.cloud.CloudBackupItem
import com.example.data.cloud.CloudMonthlyReportReference
import com.example.data.preferences.SavedReportTemplate
import com.example.data.preferences.SavedReportArchive
import com.example.data.cloud.CreatedDeviceCredentials
import com.example.data.cloud.DevicePermissions
import com.example.data.cloud.DeviceRole
import com.example.data.cloud.GoogleApiHttpException
import com.example.data.cloud.GoogleOAuthHelper
import com.example.data.cloud.LinkedSubDevice
import com.example.data.cloud.ManagedSubDeviceMember
import com.example.data.cloud.WarehousePermission
import com.example.data.cloud.OAuthTokenResult
import com.example.data.cloud.SupabaseAuthClient
import com.example.data.cloud.SecurityDashboardSnapshot
import com.example.data.dao.VoucherWithItems
import com.example.data.model.BackupRecord
import com.example.data.model.Beneficiary
import com.example.data.model.Item
import com.example.data.model.ItemCategory
import com.example.data.model.ItemStatus
import com.example.data.model.ItemUnit
import com.example.data.model.ItemUnitSerialRecord
import com.example.data.model.AmmunitionSubUnitCount
import com.example.data.model.WarehouseItemSerialSummary
import com.example.data.model.DuplicateSerialGroup
import com.example.data.model.SerialSubUnit
import com.example.data.model.OperationAuditLog
import com.example.data.model.PersonnelRecord
import com.example.data.model.PersonnelLookupOption
import com.example.data.model.PERSONNEL_WAREHOUSE_NAME
import com.example.data.repository.PersonnelImportResult
import com.example.data.model.ItemStockInfo
import com.example.data.model.SmallerUnit
import com.example.data.model.Supplier
import com.example.data.model.Voucher
import com.example.data.model.VoucherItem
import com.example.data.model.VoucherType
import com.example.data.model.Warehouse
import com.example.data.model.WarehouseItemAssociation
import com.example.data.model.WarehouseParty
import com.example.data.repository.StockSnapshot
import com.example.data.repository.SerialUnitDeletionResult
import com.example.data.sync.SupabaseSyncWorker
import com.example.data.sync.DailyGoogleDriveBackupWorker
import com.example.data.sync.CloudJoinRequest
import com.example.ui.theme.AppTheme
import com.example.util.AppNotificationManager
import com.example.util.AppDiagnostics
import com.example.util.ArabicErrorFormatter
import com.example.util.SecurityUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.put
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private data class SerialRecordChange(
    val before: ItemUnitSerialRecord?,
    val after: ItemUnitSerialRecord
)

class InventoryViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as InventoryApp
    private val repository = app.repository
    private val preferences = app.preferencesManager
    private val cloudBackupRepo = app.cloudBackupRepository
    private val cloudSyncEngine = app.cloudSyncEngine
    private val cloudOperationRepository = app.cloudOperationRepository
    private val notificationManager = AppNotificationManager(application)
    private val connectivityManager = application.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val connectivitySyncLock = Any()
    private var lastValidatedNetwork: Network? = null
    private var connectivitySyncJob: Job? = null
    private var lastCloudReachabilityProbeAt = 0L
    private var lastCloudReachabilityProbeResult = false
    private val connectivityCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            // Connectivity is not equivalent to Supabase reachability. Wait until Android
            // validates internet and then let an authenticated request prove the cloud path.
            _isCloudConnected.value = false
            synchronized(connectivitySyncLock) {
                lastCloudReachabilityProbeAt = 0L
                lastCloudReachabilityProbeResult = false
            }
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            val validated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            if (!validated || connectivityManager?.activeNetwork != network) {
                _isCloudConnected.value = false
                return
            }

            // Android can emit onCapabilitiesChanged repeatedly for the same network.
            // A single validated transition gets one foreground sync, not one full
            // download/merge for every capability update.
            val shouldSync = synchronized(connectivitySyncLock) {
                if (lastValidatedNetwork == network) {
                    false
                } else {
                    lastValidatedNetwork = network
                    true
                }
            }
            if (!shouldSync) return

            val job = viewModelScope.launch(Dispatchers.IO) {
                try {
                    awaitLocalDatabaseStartupReadiness()
                    SupabaseAuthClient.awaitInitialization()
                    if (connectivityManager?.activeNetwork != network ||
                        !preferences.hasCompletedLocalDatabaseStartupPreparation() ||
                        SupabaseAuthClient.currentUserIdOrNull().isNullOrBlank()
                    ) return@launch

                    app.supabaseSyncEngine.syncOnce()
                    _lastSyncError.value = null
                    _isCloudConnected.value = true
                    preferences.updateLastSync(preferences.lastAppliedRevisionFlow.first() + 1L)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    _isCloudConnected.value = verifyCloudReachability()
                    if (isTransientCloudFailure(error)) {
                        // Let WorkManager retry on a validated connection; never keep
                        // a foreground polling loop running while the user is working.
                        SupabaseSyncWorker.requestImmediate(application)
                    } else {
                        _lastSyncError.value = formatCloudSyncFailure(error)
                    }
                }
            }
            synchronized(connectivitySyncLock) {
                connectivitySyncJob = job
            }
        }

        override fun onLost(network: Network) {
            val active = connectivityManager?.activeNetwork
            if (active == null || active == network) {
                _isCloudConnected.value = false
                synchronized(connectivitySyncLock) {
                    if (lastValidatedNetwork == network) lastValidatedNetwork = null
                    lastCloudReachabilityProbeAt = 0L
                    lastCloudReachabilityProbeResult = false
                }
            }
        }

        override fun onUnavailable() {
            _isCloudConnected.value = false
        }
    }

    // Preferences & Theme
    val theme: StateFlow<AppTheme> = preferences.themeFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppTheme.LIGHT)

    val userName: StateFlow<String> = preferences.userNameFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "عيسى عبدربه")

    suspend fun getSavedReportTemplates(ownerKey: String, reportType: String): List<SavedReportTemplate> =
        preferences.getSavedReportTemplates(ownerKey, reportType)

    suspend fun saveReportTemplate(ownerKey: String, reportType: String, name: String, payload: String) {
        preferences.saveReportTemplate(ownerKey, reportType, name, payload)
    }

    suspend fun deleteReportTemplate(ownerKey: String, reportType: String, name: String) {
        preferences.deleteReportTemplate(ownerKey, reportType, name)
    }

    suspend fun getSavedReportArchives(ownerKey: String, reportType: String): List<SavedReportArchive> =
        preferences.getSavedReportArchives(ownerKey, reportType)

    suspend fun saveReportArchive(ownerKey: String, reportType: String, archive: SavedReportArchive) {
        preferences.saveReportArchive(ownerKey, reportType, archive)
    }

    suspend fun deleteReportArchive(ownerKey: String, reportType: String, archiveId: String) {
        preferences.deleteReportArchive(ownerKey, reportType, archiveId)
    }

    suspend fun renameReportArchive(ownerKey: String, reportType: String, archiveId: String, newName: String) {
        preferences.renameReportArchive(ownerKey, reportType, archiveId, newName)
    }

    val orgName: StateFlow<String> = preferences.orgNameFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "المؤسسة العامة للتوريد والمخازن")

    // Multi-Device States (Zero Google Auth / Zero API Key / Zero Fingerprint)
    val deviceRole: StateFlow<DeviceRole> = preferences.deviceRoleFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DeviceRole.SUB)

    val isMainDevice: StateFlow<Boolean> = preferences.isMainDeviceFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val devicePermissions: StateFlow<DevicePermissions> = preferences.devicePermissionsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DevicePermissions(isMainDevice = false))

    val workspaceCode: StateFlow<String> = preferences.workspaceCodeFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    val mainHostUrl: StateFlow<String> = preferences.mainHostUrlFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    val subSessionToken: StateFlow<String> = preferences.subSessionTokenFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    // Keep the approved linked-device label current even when a screen is not
    // actively collecting it, so every new voucher/audit event gets the same name.
    val deviceName: StateFlow<String> = preferences.deviceNameFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    val linkedSubDevices: StateFlow<List<LinkedSubDevice>> = preferences.linkedSubDevicesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _managedWorkspaceMembers = MutableStateFlow<List<ManagedSubDeviceMember>>(emptyList())
    val managedWorkspaceMembers: StateFlow<List<ManagedSubDeviceMember>> = _managedWorkspaceMembers.asStateFlow()

    val lastSyncAt: StateFlow<Long> = preferences.lastSyncAtFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)

    val pairingLockedUntil: StateFlow<Long> = preferences.pairingLockedUntilFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)

    val isSubConnected: StateFlow<Boolean> = combine(
        deviceRole,
        subSessionToken,
        devicePermissions
    ) { role, token, perms ->
        role == DeviceRole.SUB && token.isNotBlank() && !perms.isKicked
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    private val _createdDeviceCredentials = MutableStateFlow<CreatedDeviceCredentials?>(null)
    val createdDeviceCredentials: StateFlow<CreatedDeviceCredentials?> = _createdDeviceCredentials.asStateFlow()

    private val _sessionPairingCredentials = MutableStateFlow<Map<String, CreatedDeviceCredentials>>(emptyMap())
    val sessionPairingCredentials: StateFlow<Map<String, CreatedDeviceCredentials>> = _sessionPairingCredentials.asStateFlow()

    private val _isPairingInProgress = MutableStateFlow(false)
    val isPairingInProgress: StateFlow<Boolean> = _isPairingInProgress.asStateFlow()

    private val _pairingError = MutableStateFlow<String?>(null)
    val pairingError: StateFlow<String?> = _pairingError
        .map { it?.let(ArabicErrorFormatter::translate) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _pendingAccountJoinRequests = MutableStateFlow<List<CloudJoinRequest>>(emptyList())
    val pendingAccountJoinRequests: StateFlow<List<CloudJoinRequest>> = _pendingAccountJoinRequests.asStateFlow()

    private val _isApprovingAccountJoinRequest = MutableStateFlow(false)
    val isApprovingAccountJoinRequest: StateFlow<Boolean> = _isApprovingAccountJoinRequest.asStateFlow()

    private val _isOwnershipTransferBusy = MutableStateFlow(false)
    val isOwnershipTransferBusy: StateFlow<Boolean> = _isOwnershipTransferBusy.asStateFlow()

    private val _accountJoinStatus = MutableStateFlow<String?>(null)
    val accountJoinStatus: StateFlow<String?> = _accountJoinStatus.asStateFlow()

    private val _joinRequestWorkspaceId = MutableStateFlow<String?>(null)

    private val _isSyncingNow = MutableStateFlow(false)
    val isSyncingNow: StateFlow<Boolean> = _isSyncingNow.asStateFlow()

    private val _activeOperationCount = MutableStateFlow(0)
    val isOperationInProgress: StateFlow<Boolean> = _activeOperationCount
        .map { it > 0 }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    private val activeBusyOperationTokens = mutableSetOf<String>()
    private val busyOperationTimeoutJobs = mutableMapOf<String, Job>()

    private fun beginBusyOperation(timeoutMessage: String): String {
        val token = UUID.randomUUID().toString()
        activeBusyOperationTokens.add(token)
        _activeOperationCount.value = activeBusyOperationTokens.size
        busyOperationTimeoutJobs[token] = viewModelScope.launch {
            delay(10_000L)
            if (activeBusyOperationTokens.remove(token)) {
                busyOperationTimeoutJobs.remove(token)
                _activeOperationCount.value = activeBusyOperationTokens.size
                _userMessage.tryEmit(timeoutMessage)
            }
        }
        return token
    }

    private fun endBusyOperation(token: String) {
        busyOperationTimeoutJobs.remove(token)?.cancel()
        if (activeBusyOperationTokens.remove(token)) {
            _activeOperationCount.value = activeBusyOperationTokens.size
        }
    }

    private val activeSyncIndicatorTokens = mutableSetOf<String>()
    private val syncIndicatorTimeoutJobs = mutableMapOf<String, Job>()

    private fun beginSyncIndicator(timeoutMessage: String): String {
        val token = UUID.randomUUID().toString()
        activeSyncIndicatorTokens.add(token)
        _isSyncingNow.value = true
        syncIndicatorTimeoutJobs[token] = viewModelScope.launch {
            delay(10_000L)
            if (activeSyncIndicatorTokens.remove(token)) {
                syncIndicatorTimeoutJobs.remove(token)
                _isSyncingNow.value = activeSyncIndicatorTokens.isNotEmpty()
                _userMessage.tryEmit(timeoutMessage)
            }
        }
        return token
    }

    private fun endSyncIndicator(token: String) {
        syncIndicatorTimeoutJobs.remove(token)?.cancel()
        if (activeSyncIndicatorTokens.remove(token)) {
            _isSyncingNow.value = activeSyncIndicatorTokens.isNotEmpty()
        }
    }

    private val _lastSyncError = MutableStateFlow<String?>(null)
    val lastSyncError: StateFlow<String?> = _lastSyncError

    private val _securityDashboard = MutableStateFlow<SecurityDashboardSnapshot?>(null)
    val securityDashboard: StateFlow<SecurityDashboardSnapshot?> = _securityDashboard.asStateFlow()
    private val _securityDashboardLoading = MutableStateFlow(false)
    val securityDashboardLoading: StateFlow<Boolean> = _securityDashboardLoading.asStateFlow()
    private val _securityDashboardError = MutableStateFlow<String?>(null)
    val securityDashboardError: StateFlow<String?> = _securityDashboardError.asStateFlow()
    private val _isResolvingSecurityIssues = MutableStateFlow(false)
    val isResolvingSecurityIssues: StateFlow<Boolean> = _isResolvingSecurityIssues.asStateFlow()

    fun refreshSecurityDashboard() {
        if (!isMainDevice.value || _securityDashboardLoading.value || _isResolvingSecurityIssues.value) return
        viewModelScope.launch(Dispatchers.IO) {
            awaitLocalDatabaseStartupReadiness()
            _securityDashboardLoading.value = true
            _securityDashboardError.value = null
            try {
                try {
                    AppDiagnostics.flushPending(
                        context = app,
                        cloud = cloudOperationRepository,
                        preferences = preferences
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A queued telemetry upload must not prevent the dashboard
                    // from loading; the local queue remains available for retry.
                }
                _securityDashboard.value =
                    cloudOperationRepository.getOwnerSecurityDashboard(preferences, windowHours = 24)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _securityDashboardError.value =
                    ArabicErrorFormatter.translate(error.localizedMessage ?: error.javaClass.simpleName).take(180)
            } finally {
                _securityDashboardLoading.value = false
            }
        }
    }

    /**
     * Performs only non-destructive recovery steps: submit queued health events,
     * run the normal Supabase sync, and reload the dashboard. Historical crashes
     * and ANRs are reports, not data that can be repaired or erased.
     */
    fun resolveSecurityIssues() {
        if (!isMainDevice.value || _isResolvingSecurityIssues.value || _securityDashboardLoading.value) return
        viewModelScope.launch(Dispatchers.IO) {
            awaitLocalDatabaseStartupReadiness()
            _isResolvingSecurityIssues.value = true
            _securityDashboardLoading.value = true
            _securityDashboardError.value = null
            try {
                AppDiagnostics.flushPending(
                    context = app,
                    cloud = cloudOperationRepository,
                    preferences = preferences
                )
                val syncResult = app.supabaseSyncEngine.syncOnce()
                preferences.updateLastSync(preferences.lastAppliedRevisionFlow.first() + 1L)
                _lastSyncError.value = null
                _isCloudConnected.value = true

                _securityDashboard.value =
                    cloudOperationRepository.getOwnerSecurityDashboard(preferences, windowHours = 24)

                val pendingCount = AppDiagnostics.pendingEvents(app).size
                val pendingMessage = if (pendingCount == 0) {
                    "لا توجد أحداث محلية معلقة."
                } else {
                    "بقي $pendingCount حدث محلي ينتظر الإرسال بسبب مشكلة اتصال أو صلاحية."
                }
                _userMessage.emit(
                    "اكتملت محاولة الإصلاح الآمن. مزامنة الخدمة السحابية: رفع ${syncResult.uploaded} واستلام ${syncResult.downloaded}. $pendingMessage لم يتم حذف أي رصيد أو عملية."
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val message = ArabicErrorFormatter.translate(error.localizedMessage ?: error.javaClass.simpleName)
                _lastSyncError.value = message
                _securityDashboardError.value = message
                _isCloudConnected.value = false
                _userMessage.emit("تعذر إكمال الإصلاح التلقائي: $message")
            } finally {
                _securityDashboardLoading.value = false
                _isResolvingSecurityIssues.value = false
            }
        }
    }

    private val _isCloudConnected = MutableStateFlow(false)
    val isCloudConnected: StateFlow<Boolean> = _isCloudConnected.asStateFlow()

    private val _kickedAlertMessage = MutableStateFlow<String?>(null)
    val kickedAlertMessage: StateFlow<String?> = _kickedAlertMessage.asStateFlow()

    private val _diagnosticsReport = MutableStateFlow<DiagnosticsReport?>(null)
    val diagnosticsReport: StateFlow<DiagnosticsReport?> = _diagnosticsReport.asStateFlow()

    private val _isRunningDiagnostics = MutableStateFlow(false)
    val isRunningDiagnostics: StateFlow<Boolean> = _isRunningDiagnostics.asStateFlow()

    // Cloud Backup (Google account picker + app-private Google Drive data; no email OTP or Firebase)

    val verifiedGoogleEmail: StateFlow<String> = preferences.verifiedGoogleEmailFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    private val _cloudBackupsState = MutableStateFlow<CloudBackupUiState>(CloudBackupUiState.SignedOut)
    val cloudBackupsState: StateFlow<CloudBackupUiState> = _cloudBackupsState.asStateFlow()
    private val _monthlyReportCloudReferences = MutableStateFlow<List<CloudMonthlyReportReference>>(emptyList())
    val monthlyReportCloudReferences: StateFlow<List<CloudMonthlyReportReference>> = _monthlyReportCloudReferences.asStateFlow()
    private val _monthlyReportCloudBusy = MutableStateFlow(false)
    val monthlyReportCloudBusy: StateFlow<Boolean> = _monthlyReportCloudBusy.asStateFlow()
    private val _monthlyReportCloudError = MutableStateFlow<String?>(null)
    val monthlyReportCloudError: StateFlow<String?> = _monthlyReportCloudError.asStateFlow()
    private val _downloadedMonthlyReportJson = MutableStateFlow<String?>(null)
    val downloadedMonthlyReportJson: StateFlow<String?> = _downloadedMonthlyReportJson.asStateFlow()

    private val _isCloudBackupBusy = MutableStateFlow(false)
    val isCloudBackupBusy: StateFlow<Boolean> = _isCloudBackupBusy.asStateFlow()

    private val _cloudSyncOperationLabel = MutableStateFlow<String?>(null)
    val cloudSyncOperationLabel: StateFlow<String?> = _cloudSyncOperationLabel.asStateFlow()

    private val _cloudAuthError = MutableStateFlow<String?>(null)
    val cloudAuthError: StateFlow<String?> = _cloudAuthError.asStateFlow()

    private val _pendingConsentRequest = MutableStateFlow<PendingConsentRequest?>(null)
    val pendingConsentRequest: StateFlow<PendingConsentRequest?> = _pendingConsentRequest.asStateFlow()

    private var pendingPostConsentAction: PendingPostConsentAction? = null

    val lastCloudBackupAt: StateFlow<Long> = preferences.lastCloudBackupAtFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)
    val lastCloudBackupEmail: StateFlow<String> = preferences.lastCloudBackupEmailFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")
    val lastCloudBackupName: StateFlow<String> = preferences.lastCloudBackupNameFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")
    val autoBackupNeedsConsent: StateFlow<Boolean> = preferences.autoBackupNeedsConsentFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val savedCloudEmails: StateFlow<List<String>> = preferences.savedCloudEmailsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Stock & Inventory Data — hide warehouses that were not granted to a secondary device.
    private fun visibleWarehouseIds(allIds: List<Long>, permissions: DevicePermissions): Set<Long> =
        if (permissions.isMainDevice || permissions.canViewAllWarehouses) allIds.toSet()
        else permissions.warehousePermissions.filter { it.canView }.map { it.warehouseId }.toSet()

    val warehouses: StateFlow<List<Warehouse>> = combine(repository.allWarehouses, devicePermissions) { all, perms ->
        if (perms.isMainDevice || perms.canViewAllWarehouses) all
        else all.filter { warehouse -> perms.warehousePermissions.any { it.warehouseId == warehouse.id && it.canView } }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val stockSnapshot: StateFlow<StockSnapshot?> = combine(repository.getCombinedStockStream(), devicePermissions) { source, perms ->
        if (source == null || perms.isMainDevice || perms.canViewAllWarehouses) return@combine source
        val allowedIds = visibleWarehouseIds(source.warehouses.map { it.id }, perms)
        val visibleWarehouses = source.warehouses.filter { it.id in allowedIds }
        val visibleStocks = source.warehouseItemStocks.filter { it.warehouseId in allowedIds }
        // Do not reveal the global catalogue to a secondary device that can see only selected stores.
        // The catalogue is shared for users who can view at least one warehouse.
        // Without any visible warehouse, no workspace catalogue is exposed.
        val visibleItems = if (visibleWarehouses.isNotEmpty()) source.items else emptyList()
        // A linked user sees an operation when at least one of its warehouses is
        // explicitly granted to that user. The other endpoint is resolved only against
        // the visible warehouse list and is never looked up from hidden warehouse data.
        val visibleVouchers = source.vouchers.filter { v ->
            listOfNotNull(v.voucher.sourceWarehouseId, v.voucher.destinationWarehouseId)
                .any { it in allowedIds }
        }
        val scopedItemStocks = visibleItems.map { item ->
            val itemWarehouseRows = visibleStocks.filter { it.itemId == item.id }
            val qty = itemWarehouseRows.sumOf { it.currentStock }
            val combinedMinStock = itemWarehouseRows.sumOf { it.minStockLevel }
                .takeIf { it > 0.0 } ?: item.minStockLevel
            val low = qty > 0.0001 && qty <= combinedMinStock
            ItemStockInfo(item, qty, qty * item.purchasePrice, low, qty <= 0.0001)
        }
        val visibleSummaries = source.warehouseSummaries.filter { it.warehouseId in allowedIds }
        val visibleStockMap = source.stockMap.filterKeys { it.first in allowedIds }
        source.copy(
            warehouses = visibleWarehouses,
            // Keep the workspace catalogue shared; stock quantities and rows below remain warehouse-scoped.
            items = visibleItems,
            vouchers = visibleVouchers,
            warehouseSummaries = visibleSummaries,
            itemStockInfos = scopedItemStocks,
            warehouseItemStocks = visibleStocks,
            lowStockItems = scopedItemStocks.filter { it.isLowStock || it.isOutOfStock },
            totalInventoryValue = scopedItemStocks.sumOf { it.totalValue },
            totalInventoryQuantity = scopedItemStocks.sumOf { it.currentStock },
            stockMap = visibleStockMap
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    // Include zero-stock associations when authorizing catalogue-wide deletion.
    private val allWarehouseAssociations: StateFlow<List<WarehouseItemAssociation>> =
        repository.allAssociations.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // The item directory is a shared workspace-wide catalogue. Any linked user
    // who can view at least one warehouse sees the same catalogue; quantities,
    // associations, and transactions remain filtered by their granted warehouses
    // in stockSnapshot and the warehouse-specific flows.
    val items: StateFlow<List<Item>> = combine(
        repository.allItems,
        warehouses,
        devicePermissions
    ) { allItems, visibleWarehouses, perms ->
        if (perms.isMainDevice || visibleWarehouses.isNotEmpty()) allItems else emptyList()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val beneficiaries: StateFlow<List<Beneficiary>> = repository.allBeneficiaries
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val vouchers: StateFlow<List<VoucherWithItems>> = combine(repository.allVouchers, warehouses) { all, visible ->
        val ids = visible.map { it.id }.toSet()
        all.filter { v ->
            listOfNotNull(v.voucher.sourceWarehouseId, v.voucher.destinationWarehouseId)
                .any { it in ids }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val backups: StateFlow<List<BackupRecord>> = repository.allBackups
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val operationAuditLogs: StateFlow<List<OperationAuditLog>> = repository.operationAuditLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val suppliers: StateFlow<List<Supplier>> = repository.allSuppliers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val parties: StateFlow<List<WarehouseParty>> = repository.allParties
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val categories: StateFlow<List<ItemCategory>> = repository.allCategories
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val units: StateFlow<List<ItemUnit>> = repository.allUnits
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val smallerUnits: StateFlow<List<SmallerUnit>> = repository.allSmallerUnits
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val itemStatuses: StateFlow<List<ItemStatus>> = repository.allItemStatuses
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val serialSubUnits: StateFlow<List<SerialSubUnit>> = repository.allSerialSubUnits
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val serialRecords: StateFlow<List<ItemUnitSerialRecord>> = repository.allSerialRecords
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // The dashboard subscribes only to grouped count/fuel summaries, not full serial rows.
    val warehouseItemSerialSummaries: StateFlow<List<WarehouseItemSerialSummary>> =
        repository.observeWarehouseItemSerialSummaries()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun observeSerialRecordsForWarehouse(
        warehouseId: Long,
        itemIds: Collection<Long>,
        isExcluded: Boolean
    ): kotlinx.coroutines.flow.Flow<List<ItemUnitSerialRecord>> =
        repository.observeSerialRecordsForWarehouse(warehouseId, itemIds, isExcluded)

    fun observeSerialRecordsForWarehouses(warehouseIds: Collection<Long>): kotlinx.coroutines.flow.Flow<List<ItemUnitSerialRecord>> =
        repository.observeSerialRecordsForWarehouses(warehouseIds)

    fun observeAmmunitionSubUnitCounts(
        warehouseId: Long,
        itemIds: Collection<Long>
    ): kotlinx.coroutines.flow.Flow<List<AmmunitionSubUnitCount>> =
        repository.observeAmmunitionSubUnitCounts(warehouseId, itemIds)

    fun loadAmmunitionSubUnitRecords(
        warehouseId: Long,
        itemIds: Collection<Long>,
        subUnit: String,
        isExcluded: Boolean,
        onLoaded: (List<ItemUnitSerialRecord>) -> Unit
    ) {
        viewModelScope.launch {
            onLoaded(repository.getAmmunitionSerialsForSubUnit(warehouseId, itemIds, subUnit, isExcluded))
        }
    }

    fun loadExcludedAmmunitionSerials(
        warehouseId: Long,
        itemIds: Collection<Long>,
        onLoaded: (List<ItemUnitSerialRecord>) -> Unit
    ) {
        viewModelScope.launch {
            onLoaded(repository.getExcludedAmmunitionSerialsForItems(warehouseId, itemIds))
        }
    }

    val personnelRecords: StateFlow<List<PersonnelRecord>> = repository.allPersonnelRecords
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val personnelLookupOptions: StateFlow<List<PersonnelLookupOption>> = repository.allPersonnelLookupOptions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // UI Feedback Messages
    private val _userMessage = MutableSharedFlow<String>()
    val userMessage: SharedFlow<String> = _userMessage.asSharedFlow()

    private val _excelImportProgress = MutableStateFlow<Int?>(null)
    val excelImportProgress: StateFlow<Int?> = _excelImportProgress.asStateFlow()

    private var subSyncJob: Job? = null
    private var presenceHeartbeatJob: Job? = null
    private val queuedCloudSyncLock = Any()
    private var queuedCloudSyncJob: Job? = null
    private var queuedCloudSyncRequested = false
    private var deviceRevocationJob: Job? = null
    private var workspaceRealtimeJob: Job? = null
    private var managedWorkspacePermissionRefreshJob: Job? = null
    private var foregroundCollaborationSyncJob: Job? = null
    private val subSyncMutex = Mutex()
    private val mainFirebaseRefreshMutex = Mutex()
    private val cloudPermissionVerificationMutex = Mutex()
    private val cloudPermissionVerificationLock = Any()
    private val cloudPermissionVerifiedAt = mutableMapOf<String, Long>()
    private val linkedSubDevicePermissionMutex = Mutex()
    // Serialize refreshes so a slower, older permission-list response cannot
    // overwrite a newer one and make delegated user cards appear/disappear.
    private val managedWorkspaceMembersRefreshMutex = Mutex()
    private val personnelWarehouseMutex = Mutex()

    init {
        runCatching { connectivityManager?.registerDefaultNetworkCallback(connectivityCallback) }
        startMultiDeviceCoordinator()
        viewModelScope.launch {
            awaitLocalDatabaseStartupReadiness()
            delay(1_500L)
            runCatchingCancellable { repository.normalizeLegacySerialIdentifiers() }
                .onSuccess { (repaired, fractional) ->
                    if (repaired > 0) {
                        requestSerialCloudSync()
                        _userMessage.emit("تم تصحيح $repaired رقم مميز قديماً كان محفوظاً بصيغة عشرية.")
                    }
                    if (fractional > 0) {
                        _userMessage.emit("يوجد $fractional رقم مميز كسري قديم لم يتم تقريبه حتى لا تتغير هوية الوحدة؛ راجعه يدوياً.")
                    }
                }
                .onFailure { error ->
                    _lastSyncError.value = "تعذر فحص الأرقام المميزة القديمة: ${error.localizedMessage ?: error.javaClass.simpleName}"
                }
        }
    }

    private suspend fun awaitLocalDatabaseStartupReadiness() {
        // Room migrations, the one-time local cleanup, and lookup seeding must finish
        // before Auth initialization or any cloud coordinator can touch inventory state.
        while (!preferences.hasCompletedLocalDatabaseStartupPreparation()) {
            delay(1_000L)
        }
    }

    private fun startMultiDeviceCoordinator() {
        presenceHeartbeatJob?.cancel()
        presenceHeartbeatJob = viewModelScope.launch {
            awaitLocalDatabaseStartupReadiness()
            runCatchingCancellable { SupabaseAuthClient.awaitInitialization() }
            while (isActive) {
                if (!preferences.hasCompletedLocalDatabaseStartupPreparation()) {
                    delay(1_000L)
                    continue
                }
                if (!SupabaseAuthClient.currentUserIdOrNull().isNullOrBlank()) {
                    runCatching { app.supabaseSyncEngine.heartbeatNow("FOREGROUND") }
                        .onFailure { error ->
                            if (!isTransientCloudFailure(error)) {
                                _lastSyncError.value = error.localizedMessage
                            }
                        }
                }
                delay(30_000L)
            }
        }

        workspaceRealtimeJob?.cancel()
        workspaceRealtimeJob = viewModelScope.launch {
            awaitLocalDatabaseStartupReadiness()
            runCatchingCancellable { SupabaseAuthClient.awaitInitialization() }
            while (isActive) {
                if (!preferences.hasCompletedLocalDatabaseStartupPreparation() ||
                    SupabaseAuthClient.currentUserIdOrNull().isNullOrBlank() ||
                    preferences.getSupabaseWorkspaceId().isBlank() ||
                    preferences.getSupabaseDeviceId().isBlank()
                ) {
                    delay(3_000L)
                    continue
                }
                try {
                    app.supabaseSyncEngine.observeWorkspaceOperations { source ->
                        if (source == "warehouse-permissions-change" && isMainDevice.value) {
                            scheduleManagedWorkspacePermissionRefresh()
                        } else {
                            if (source == "realtime-connected" && isMainDevice.value) {
                                // Rebuild the owner-side grant cards after a reconnect as well;
                                // permission changes may have happened while this device was offline.
                                scheduleManagedWorkspacePermissionRefresh()
                            }
                            // Multiple row changes in one warehouse operation must collapse
                            // into one pull. The coalesced worker still drains every receipt
                            // idempotently and schedules a follow-up only if new events arrive.
                            scheduleQueuedCloudSync(coalesceDelayMs = 700L)
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    val message = error.localizedMessage.orEmpty()
                    if (message.isNotBlank() && !isTransientCloudFailure(error)) {
                        _lastSyncError.value = formatCloudSyncFailure(error)
                    }
                }
                // Back off whether the Realtime stream throws or ends normally. Otherwise
                // a clean socket close can create a tight reconnect loop on unstable Wi-Fi.
                delay(3_000L)
            }
        }

        deviceRevocationJob?.cancel()
        deviceRevocationJob = viewModelScope.launch {
            awaitLocalDatabaseStartupReadiness()
            runCatchingCancellable { SupabaseAuthClient.awaitInitialization() }
            while (isActive) {
                if (!preferences.hasCompletedLocalDatabaseStartupPreparation() ||
                    SupabaseAuthClient.currentUserIdOrNull().isNullOrBlank() ||
                    preferences.deviceRoleFlow.first() != DeviceRole.SUB
                ) {
                    delay(5_000L)
                    continue
                }

                try {
                    app.supabaseSyncEngine.observeDeviceRevocation {
                        handleSubDeviceKicked("DEVICE_REVOKED: ألغى المستخدم الرئيسي عضوية هذا الجهاز")
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    val message = error.localizedMessage.orEmpty()
                    if (message.contains("DEVICE_REVOKED")) {
                        handleSubDeviceKicked(message)
                    } else if (message.isNotBlank() && !isTransientCloudFailure(error)) {
                        _lastSyncError.value = message
                    }
                }

                if (preferences.devicePermissionsFlow.first().isKicked) break
                delay(15_000L)
            }
        }

        // Cloud sync is event-driven (validated network transition + Realtime wake-ups).
        // WorkManager is the periodic/offline fallback; don't re-download the entire
        // workspace every five seconds while the user is using the app.
        viewModelScope.launch {
            launch {
            var hasInitialAuditSnapshot = false
            var knownAuditKeys = emptySet<String>()
            repository.operationAuditLogs.collect { logs ->
                val currentKeys = logs.map { log ->
                    listOf(log.timestamp, log.actorName, log.deviceName, log.operationType, log.title, log.details)
                        .joinToString("|")
                }.toSet()
                if (hasInitialAuditSnapshot) {
                    val newlyAddedLogs = logs.filter { log ->
                        val key = listOf(
                            log.timestamp, log.actorName, log.deviceName,
                            log.operationType, log.title, log.details
                        ).joinToString("|")
                        key !in knownAuditKeys
                    }
                    if (newlyAddedLogs.isNotEmpty() &&
                        preferences.hasCompletedLocalDatabaseStartupPreparation() &&
                        !SupabaseAuthClient.currentUserIdOrNull().isNullOrBlank()
                    ) {
                        SupabaseSyncWorker.requestImmediate(getApplication())
                    }
                }
                knownAuditKeys = currentKeys
                hasInitialAuditSnapshot = true
            }
            }

        }
    }

    override fun onCleared() {
        workspaceRealtimeJob?.cancel()
        managedWorkspacePermissionRefreshJob?.cancel()
        foregroundCollaborationSyncJob?.cancel()
        connectivitySyncJob?.cancel()
        queuedCloudSyncJob?.cancel()
        super.onCleared()
        subSyncJob?.cancel()
        presenceHeartbeatJob?.cancel()
        deviceRevocationJob?.cancel()
        cloudSyncEngine.stopRealtimeListeners()
        runCatching { connectivityManager?.unregisterNetworkCallback(connectivityCallback) }
    }

    // Granular Multi-Device Permissions. Warehouse-scoped actions require grants for every target warehouse.
    fun checkPermission(
        action: DeviceAction,
        onDenied: () -> Unit,
        warehouseIds: Set<Long> = emptySet(),
        onAllowed: () -> Unit
    ) {
        val perms = devicePermissions.value
        val archiveActions = setOf(
            DeviceAction.RESTORE_EXCLUDED_ITEMS,
            DeviceAction.DELETE_EXCLUDED_ITEMS,
            DeviceAction.RESTORE_DELETED_ROWS,
            DeviceAction.DELETE_DELETED_ROWS,
            DeviceAction.RESTORE_DELETED_EXCLUDED_ROWS,
            DeviceAction.DELETE_DELETED_EXCLUDED_ROWS
        )
        val touchesPersonnelWarehouse = warehouseIds.any { warehouseId ->
            warehouses.value.any { warehouse ->
                warehouse.id == warehouseId &&
                    warehouse.name.trim().equals(PERSONNEL_WAREHOUSE_NAME, ignoreCase = true)
            }
        }
        if (!isMainDevice.value && !perms.isMainDevice &&
            action in archiveActions && touchesPersonnelWarehouse
        ) {
            onDenied()
            return
        }
        if (isMainDevice.value || perms.isMainDevice) {
            // The main user is the workspace owner and has unrestricted access
            // to every operation and every warehouse. Secondary-device grants
            // limit secondary users only; they never restrict the owner.
            onAllowed()
            return
        }
        if (perms.isKicked) {
            _kickedAlertMessage.value = "تم إيقاف وطرد هذا الجهاز من الجهاز الرئيسي."
            onDenied()
            return
        }

        // Evaluate internet at the point of mutation, not when the screen is rendered.
        // NET_CAPABILITY_VALIDATED avoids allowing a captive portal or a Wi-Fi link without internet.
        val internetRequiredActions = setOf(
            DeviceAction.ADD_OR_MANAGE_CATALOG, DeviceAction.INWARD,
            DeviceAction.DISBURSE_OR_TRANSFER, DeviceAction.DISBURSEMENT, DeviceAction.TRANSFER,
            DeviceAction.EDIT_OR_DELETE, DeviceAction.EDIT_GENERAL_PUBLIC_DATA, DeviceAction.EDIT_CATALOG_ITEMS,
            DeviceAction.MANAGE_UNITS_AND_CATEGORIES, DeviceAction.EDIT_INVENTORY,
            DeviceAction.EDIT_SERIALS, DeviceAction.EXCLUDE_SERIAL_UNITS,
            DeviceAction.RESTORE_EXCLUDED_ITEMS, DeviceAction.DELETE_EXCLUDED_ITEMS,
            DeviceAction.RESTORE_DELETED_ROWS, DeviceAction.DELETE_DELETED_ROWS,
            DeviceAction.RESTORE_DELETED_EXCLUDED_ROWS, DeviceAction.DELETE_DELETED_EXCLUDED_ROWS,
            DeviceAction.ADD_ITEM_TO_WAREHOUSE, DeviceAction.REMOVE_ITEM_FROM_WAREHOUSE,
            DeviceAction.DELETE_ITEM, DeviceAction.IMPORT_ITEM_UNITS, DeviceAction.EDIT_ISSUE_VOUCHER,
            DeviceAction.DELETE_ISSUE_VOUCHER, DeviceAction.EDIT_SUPPLY_VOUCHER,
            DeviceAction.DELETE_SUPPLY_VOUCHER, DeviceAction.ADJUST_STOCK,
            DeviceAction.DELETE_WAREHOUSE, DeviceAction.ADD_PERSONNEL,
            DeviceAction.EDIT_PERSONNEL, DeviceAction.DELETE_PERSONNEL,
            DeviceAction.EDIT_PERSONNEL_WITH_ARMING, DeviceAction.EDIT_PERSONNEL_ARMING_ONLY,
            DeviceAction.CORRECT_PERSONNEL_EXCEL, DeviceAction.CORRECT_PERSONNEL_ARMING_EXCEL,
            DeviceAction.CORRECT_PERSONNEL_EXCEL_WITH_ARMING
        )
        if (perms.requireInternetForModifications && action in internetRequiredActions &&
            !hasValidatedInternetConnection()
        ) {
            viewModelScope.launch {
                _userMessage.emit("اشترط المستخدم الرئيسي اتصال الإنترنت لهذا الجهاز. لا يمكن تنفيذ التعديلات أو عمليات الإضافة والحذف والتوريد والصرف والنقل دون اتصال فعّال بالإنترنت. اتصل بالإنترنت ثم أعد المحاولة.")
            }
            onDenied()
            return
        }

        // Backward compatibility applies only to older linked devices that have no explicit
        // warehouse grants. New devices receive warehouse edit permissions per warehouse.
        val legacyGlobalGrant = perms.canViewAllWarehouses && perms.warehousePermissions.isEmpty()
        val allowed = if (warehouseIds.isNotEmpty()) {
            warehouseIds.all { warehouseId ->
                val grant = perms.warehousePermissions.firstOrNull { it.warehouseId == warehouseId }
                if (grant == null) {
                    legacyGlobalGrant && when (action) {
                        DeviceAction.INWARD -> false
                        DeviceAction.DISBURSEMENT, DeviceAction.DISBURSE_OR_TRANSFER -> false
                        DeviceAction.TRANSFER, DeviceAction.EXCLUDE_SERIAL_UNITS,
                        DeviceAction.RESTORE_EXCLUDED_ITEMS, DeviceAction.DELETE_EXCLUDED_ITEMS,
                        DeviceAction.RESTORE_DELETED_ROWS, DeviceAction.DELETE_DELETED_ROWS,
                        DeviceAction.RESTORE_DELETED_EXCLUDED_ROWS, DeviceAction.DELETE_DELETED_EXCLUDED_ROWS -> false
                        DeviceAction.EDIT_OR_DELETE -> perms.canEditDelete
                        DeviceAction.EDIT_GENERAL_PUBLIC_DATA -> perms.canEditDelete
                        DeviceAction.ADJUST_STOCK, DeviceAction.EDIT_INVENTORY, DeviceAction.EDIT_SERIALS -> perms.canEditInventory
                        DeviceAction.ADD_ITEM_TO_WAREHOUSE -> perms.canAddItems
                        DeviceAction.REMOVE_ITEM_FROM_WAREHOUSE -> perms.canDeleteItem
                        DeviceAction.DELETE_WAREHOUSE -> false
                        DeviceAction.DELETE_ITEM -> perms.canDeleteItem
                        DeviceAction.EDIT_ISSUE_VOUCHER -> false
                        DeviceAction.DELETE_ISSUE_VOUCHER -> false
                        DeviceAction.EDIT_SUPPLY_VOUCHER -> false
                        DeviceAction.DELETE_SUPPLY_VOUCHER -> false
                        DeviceAction.VIEW_REPORTS -> false
                        DeviceAction.BACKUP_RESTORE -> perms.canBackup
                        DeviceAction.ADD_OR_MANAGE_CATALOG -> perms.canAddItems
                        DeviceAction.IMPORT_ITEM_UNITS -> perms.canImportItemUnits
                        DeviceAction.EDIT_CATALOG_ITEMS -> perms.canEditCatalogItems
                        DeviceAction.MANAGE_UNITS_AND_CATEGORIES -> perms.canManageUnitsAndCategories
                        DeviceAction.ADD_PERSONNEL, DeviceAction.EDIT_PERSONNEL, DeviceAction.DELETE_PERSONNEL -> false
                        DeviceAction.EDIT_PERSONNEL_WITH_ARMING -> false
                        DeviceAction.EDIT_PERSONNEL_ARMING_ONLY -> false
                        DeviceAction.CORRECT_PERSONNEL_EXCEL -> false
                        DeviceAction.CORRECT_PERSONNEL_ARMING_EXCEL -> false
                        DeviceAction.CORRECT_PERSONNEL_EXCEL_WITH_ARMING -> false
                        DeviceAction.SAVE_PERSONNEL_REPORT -> false
                        DeviceAction.SAVE_PERSONNEL_ARMING_REPORT -> false
                    }
                } else if (
                    action in setOf(
                        DeviceAction.RESTORE_EXCLUDED_ITEMS,
                        DeviceAction.DELETE_EXCLUDED_ITEMS,
                        DeviceAction.RESTORE_DELETED_ROWS,
                        DeviceAction.DELETE_DELETED_ROWS,
                        DeviceAction.RESTORE_DELETED_EXCLUDED_ROWS,
                        DeviceAction.DELETE_DELETED_EXCLUDED_ROWS
                    ) && warehouses.value.any { warehouse ->
                        warehouse.id == warehouseId &&
                            warehouse.name.trim().equals(PERSONNEL_WAREHOUSE_NAME, ignoreCase = true)
                    }
                ) {
                    // Humanity archive operations must remain disabled offline too;
                    // do not trust stale grants cached on a linked device.
                    false
                } else when (action) {
                    DeviceAction.ADD_OR_MANAGE_CATALOG -> perms.canAddItems && grant.canView
                    DeviceAction.IMPORT_ITEM_UNITS -> perms.canImportItemUnits && grant.canView
                    DeviceAction.EDIT_CATALOG_ITEMS -> perms.canEditCatalogItems && grant.canView
                    DeviceAction.MANAGE_UNITS_AND_CATEGORIES -> perms.canManageUnitsAndCategories && grant.canView
                    DeviceAction.INWARD -> grant.canView && grant.canInward
                    DeviceAction.DISBURSEMENT, DeviceAction.DISBURSE_OR_TRANSFER -> grant.canView && grant.canDisburse
                    DeviceAction.TRANSFER -> false
                    DeviceAction.EXCLUDE_SERIAL_UNITS -> grant.canView && grant.canExcludeSerialUnits
                    DeviceAction.RESTORE_EXCLUDED_ITEMS -> grant.canView && grant.canRestoreExcludedItems
                    DeviceAction.DELETE_EXCLUDED_ITEMS -> grant.canView && grant.canDeleteExcludedItems
                    DeviceAction.RESTORE_DELETED_ROWS -> grant.canView && grant.canRestoreDeletedItems
                    DeviceAction.DELETE_DELETED_ROWS -> grant.canView && grant.canDeleteDeletedItems
                    DeviceAction.RESTORE_DELETED_EXCLUDED_ROWS -> false
                    DeviceAction.DELETE_DELETED_EXCLUDED_ROWS -> false
                    DeviceAction.ADJUST_STOCK -> grant.canView && grant.canEditInventory
                    DeviceAction.EDIT_OR_DELETE -> grant.canView && grant.canEditInventory
                    DeviceAction.EDIT_GENERAL_PUBLIC_DATA -> grant.canView && grant.canEdit
                    DeviceAction.EDIT_INVENTORY, DeviceAction.EDIT_SERIALS -> grant.canView && grant.canEditInventory
                    DeviceAction.ADD_ITEM_TO_WAREHOUSE -> grant.canView && grant.canAddItem
                    DeviceAction.REMOVE_ITEM_FROM_WAREHOUSE -> grant.canView && grant.canDeleteItem
                    DeviceAction.DELETE_WAREHOUSE -> grant.canView && grant.canDeleteWarehouse
                    // Catalogue deletion is a separate global grant, not a warehouse delete grant.
                    DeviceAction.DELETE_ITEM -> perms.canDeleteItem && grant.canView
                    DeviceAction.EDIT_ISSUE_VOUCHER -> grant.canView && grant.canEditIssueVoucher
                    DeviceAction.DELETE_ISSUE_VOUCHER -> grant.canView && grant.canDeleteIssueVoucher
                    DeviceAction.EDIT_SUPPLY_VOUCHER -> grant.canView && grant.canEditSupplyVoucher
                    DeviceAction.DELETE_SUPPLY_VOUCHER -> grant.canView && grant.canDeleteSupplyVoucher
                    DeviceAction.VIEW_REPORTS -> grant.canView && grant.canReports
                    DeviceAction.BACKUP_RESTORE -> perms.canBackup
                    DeviceAction.ADD_PERSONNEL, DeviceAction.EDIT_PERSONNEL, DeviceAction.DELETE_PERSONNEL ->
                        grant.canView && grant.canAddPersonnel
                    DeviceAction.EDIT_PERSONNEL_WITH_ARMING ->
                        grant.canView && grant.canAddPersonnel && grant.canEditPersonnelArming
                    DeviceAction.EDIT_PERSONNEL_ARMING_ONLY ->
                        grant.canView && grant.canEditPersonnelArming
                    DeviceAction.CORRECT_PERSONNEL_EXCEL ->
                        grant.canView && grant.canCorrectPersonnelExcel
                    DeviceAction.CORRECT_PERSONNEL_ARMING_EXCEL ->
                        grant.canView && grant.canCorrectPersonnelArmingExcel
                    DeviceAction.CORRECT_PERSONNEL_EXCEL_WITH_ARMING ->
                        grant.canView && grant.canCorrectPersonnelExcel && grant.canCorrectPersonnelArmingExcel
                    DeviceAction.SAVE_PERSONNEL_REPORT ->
                        grant.canView && grant.canSavePersonnelReports
                    DeviceAction.SAVE_PERSONNEL_ARMING_REPORT ->
                        grant.canView && grant.canSavePersonnelArmingReports
                }
            }
        } else when (action) {
            DeviceAction.ADD_OR_MANAGE_CATALOG -> perms.canAddItems
            DeviceAction.IMPORT_ITEM_UNITS -> perms.canImportItemUnits
            DeviceAction.EDIT_CATALOG_ITEMS -> perms.canEditCatalogItems
            DeviceAction.MANAGE_UNITS_AND_CATEGORIES -> perms.canManageUnitsAndCategories
            DeviceAction.INWARD -> perms.warehousePermissions.any { it.canView && it.canInward }
            DeviceAction.DISBURSEMENT, DeviceAction.DISBURSE_OR_TRANSFER ->
                perms.warehousePermissions.any { it.canView && it.canDisburse }
            DeviceAction.TRANSFER, DeviceAction.EXCLUDE_SERIAL_UNITS,
            DeviceAction.RESTORE_EXCLUDED_ITEMS, DeviceAction.DELETE_EXCLUDED_ITEMS,
            DeviceAction.RESTORE_DELETED_ROWS, DeviceAction.DELETE_DELETED_ROWS,
            DeviceAction.RESTORE_DELETED_EXCLUDED_ROWS, DeviceAction.DELETE_DELETED_EXCLUDED_ROWS -> false
            DeviceAction.EDIT_OR_DELETE -> perms.canEditDelete
            DeviceAction.EDIT_GENERAL_PUBLIC_DATA -> perms.canEditDelete
            // Inventory and serial edits without an explicit warehouse are allowed only for
            // legacy configurations; current UI always supplies the affected warehouse IDs.
            DeviceAction.EDIT_INVENTORY, DeviceAction.EDIT_SERIALS, DeviceAction.ADJUST_STOCK -> legacyGlobalGrant && perms.canEditInventory
            DeviceAction.ADD_ITEM_TO_WAREHOUSE -> legacyGlobalGrant && perms.canAddItems
            DeviceAction.REMOVE_ITEM_FROM_WAREHOUSE -> legacyGlobalGrant && perms.canDeleteItem
            DeviceAction.DELETE_WAREHOUSE -> false
            DeviceAction.DELETE_ITEM -> perms.canDeleteItem
            // Voucher history permissions are granted per warehouse; never from global flags.
            DeviceAction.EDIT_ISSUE_VOUCHER,
            DeviceAction.DELETE_ISSUE_VOUCHER,
            DeviceAction.EDIT_SUPPLY_VOUCHER,
            DeviceAction.DELETE_SUPPLY_VOUCHER -> false
            DeviceAction.VIEW_REPORTS -> perms.warehousePermissions.any { it.canView && it.canReports }
            DeviceAction.BACKUP_RESTORE -> perms.canBackup
            DeviceAction.ADD_PERSONNEL, DeviceAction.EDIT_PERSONNEL, DeviceAction.DELETE_PERSONNEL -> false
            DeviceAction.EDIT_PERSONNEL_WITH_ARMING -> false
            DeviceAction.EDIT_PERSONNEL_ARMING_ONLY -> false
            DeviceAction.CORRECT_PERSONNEL_EXCEL -> false
            DeviceAction.CORRECT_PERSONNEL_ARMING_EXCEL -> false
            DeviceAction.CORRECT_PERSONNEL_EXCEL_WITH_ARMING -> false
            DeviceAction.SAVE_PERSONNEL_REPORT -> false
            DeviceAction.SAVE_PERSONNEL_ARMING_REPORT -> false
        }
        if (allowed) onAllowed() else onDenied()
    }

    fun checkCanEdit(onSubDeviceWarning: () -> Unit, onAllowed: () -> Unit) {
        checkPermission(DeviceAction.EDIT_OR_DELETE, onSubDeviceWarning, onAllowed = onAllowed)
    }

    private suspend fun verifySupabaseWarehousePermission(
        action: DeviceAction,
        warehouseIds: Set<Long>
    ) {
        if (warehouseIds.isEmpty()) return
        SupabaseAuthClient.awaitInitialization()
        check(!SupabaseAuthClient.currentUserIdOrNull().isNullOrBlank()) {
            "جلسة الخدمة السحابية غير موجودة. سجّل الدخول بحساب Google."
        }
        var workspaceId = preferences.getSupabaseWorkspaceId()
        var deviceId = preferences.getSupabaseDeviceId()
        if (preferences.deviceRoleFlow.first() == DeviceRole.MAIN && (workspaceId.isBlank() || deviceId.isBlank())) {
            val identity = cloudOperationRepository.ensureMainDeviceIdentity(
                preferences, preferences.orgNameFlow.first(), deviceName.value.ifBlank { "الجهاز الرئيسي" }
            )
            workspaceId = identity.workspaceId
            deviceId = identity.deviceId
        }
        check(workspaceId.isNotBlank() && deviceId.isNotBlank()) {
            "هوية الجهاز السحابية غير مكتملة. أعد اعتماد ربط الجهاز."
        }
        val remoteMap = cloudOperationRepository.getMyWorkspaceWarehouseMap(workspaceId).associateBy { it.localId }
        val remoteIds = linkedSetOf<String>()
        val main = preferences.deviceRoleFlow.first() == DeviceRole.MAIN
        for (localId in warehouseIds) {
            val remoteId = remoteMap[localId]?.warehouseId ?: if (main) {
                val warehouse = warehouses.value.firstOrNull { it.id == localId }
                    ?: throw IllegalStateException("المخزن المحدد غير موجود")
                cloudOperationRepository.ensureCloudWarehouse(workspaceId, localId, warehouse.name)
            } else {
                throw IllegalStateException("لا توجد صلاحية سحابية لهذا المخزن. اطلب من المالك إعادة منحها.")
            }
            remoteIds += remoteId
        }
        cloudOperationRepository.checkCloudWarehouseAccess(
            workspaceId, deviceId, action.name, remoteIds
        )
    }

    private suspend fun verifySupabaseWarehousePermissionCached(
        action: DeviceAction,
        warehouseIds: Set<Long>
    ) {
        if (warehouseIds.isEmpty()) return
        val cacheKey = listOf(
            SupabaseAuthClient.currentUserIdOrNull().orEmpty(),
            preferences.getSupabaseWorkspaceId(),
            preferences.getSupabaseDeviceId(),
            action.name,
            warehouseIds.sorted().joinToString(",")
        ).joinToString("|")

        fun hasFreshVerification(): Boolean = synchronized(cloudPermissionVerificationLock) {
            val verifiedAt = cloudPermissionVerifiedAt[cacheKey] ?: return@synchronized false
            val age = System.currentTimeMillis() - verifiedAt
            if (age in 0L..30_000L) {
                true
            } else {
                cloudPermissionVerifiedAt.remove(cacheKey)
                false
            }
        }

        if (hasFreshVerification()) return
        cloudPermissionVerificationMutex.withLock {
            if (hasFreshVerification()) return@withLock
            verifySupabaseWarehousePermission(action, warehouseIds)
            synchronized(cloudPermissionVerificationLock) {
                val cutoff = System.currentTimeMillis() - 120_000L
                cloudPermissionVerifiedAt.entries.removeAll { it.value < cutoff }
                if (cloudPermissionVerifiedAt.size >= 256) cloudPermissionVerifiedAt.clear()
                cloudPermissionVerifiedAt[cacheKey] = System.currentTimeMillis()
            }
        }
    }

    private fun hasValidatedInternetConnection(): Boolean {
        val activeNetwork = connectivityManager?.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun isTransientCloudFailure(error: Throwable): Boolean {
        val causes = generateSequence(error) { it.cause }.toList()
        if (causes.any { it is java.io.IOException }) return true
        val message = causes.joinToString(" ") { it.message.orEmpty() }.lowercase()
        return listOf(
            "timeout", "timed out", "network", "offline", "connection", "unreachable",
            "unknownhost", "unknown host", "unable to resolve host", "socket",
            "failed to connect", "no address associated", "connection refused",
            "network is unreachable", "could not connect"
        ).any { token -> message.contains(token) }
    }

    private fun formatCloudSyncFailure(error: Throwable): String {
        val details = generateSequence(error) { it.cause }
            .mapNotNull { it.message }
            .joinToString(" | ")
        val normalized = details.lowercase()
        val uniqueViolation = normalized.contains("23505") ||
            normalized.contains("duplicate key") ||
            normalized.contains("unique constraint")
        if (!uniqueViolation) {
            return ArabicErrorFormatter.translate(error.localizedMessage ?: error.javaClass.simpleName)
        }

        val serialConflict = normalized.contains("serial") ||
            normalized.contains("serial_number") ||
            normalized.contains("الرقم المميز") ||
            normalized.contains("active unit")
        val conflictingNumber = Regex("""الرقم المميز\s*\(([^)]+)\)""")
            .find(details)?.groupValues?.getOrNull(1)
        return if (serialConflict) {
            val numberLabel = conflictingNumber?.let { " ($it)" }.orEmpty()
            "تعارض في الرقم المميز$numberLabel: الرقم مستخدم بالفعل لوحدة نشطة أخرى للصنف نفسه. " +
                "افتح فحص الأرقام المميزة وراجع المخازن والوحدات المعنية، ثم غيّر الرقم في إحدى الوحدتين. " +
                "حُفظ التعديل محلياً وبقي في طابور المزامنة؛ لن تُدمج نسخة سحابية أقدم فوق بياناتك."
        } else {
            "رفضت قاعدة البيانات المزامنة لوجود قيمة مكررة في حقل يجب أن يكون فريداً " +
                "(SQLSTATE 23505). راجع رقم الفرد أو الرقم المميز والسجل المقابل ثم أعد المحاولة. " +
                "التعديلات المحلية محفوظة."
        }
    }

    private fun runAuthorizedAction(
        action: DeviceAction,
        warehouseIds: Set<Long> = emptySet(),
        deniedMessage: String = "لا تملك صلاحية تنفيذ هذه العملية",
        onDenied: () -> Unit = {},
        operation: suspend () -> Unit
    ) {
        checkPermission(
            action = action,
            warehouseIds = warehouseIds,
            onDenied = {
                viewModelScope.launch {
                    _userMessage.emit(deniedMessage)
                    onDenied()
                }
            }
        ) {
            val busyToken = beginBusyOperation(
                "استغرقت العملية أكثر من 10 ثوانٍ؛ أخفينا مؤشر الانتظار حتى لا يبقى عالقاً. تحقق من شاشة العمليات قبل تكرار الطلب لتجنب تنفيذ العملية مرتين."
            )
            viewModelScope.launch {
                try {
                    if (!hasValidatedInternetConnection()) {
                        // A serial-unit stock increase is a local Room transaction followed by
                        // durable outbox events. Do not make its success depend on a cloud preflight.
                        _lastSyncError.value = "لا يوجد اتصال بالإنترنت؛ تم السماح بالعملية وفق الصلاحية المحلية وستتم المزامنة عند عودة الاتصال."
                    } else if (!isMainDevice.value && !devicePermissions.value.isMainDevice) {
                        // The main account owns every warehouse. Avoid a redundant RPC that used
                        // to call ensure_cloud_warehouse on every local adjustment and time out.
                        // Linked devices still verify the exact server-side grant before mutation.
                        try {
                            val cloudVerified = withTimeoutOrNull(2_500L) {
                                verifySupabaseWarehousePermissionCached(action, warehouseIds)
                                true
                            }
                            if (cloudVerified == null) {
                                _lastSyncError.value = "الاتصال بطيء؛ تم اعتماد الصلاحية المحلية مؤقتاً وحفظ العملية للمزامنة عند عودة الاتصال."
                            }
                        } catch (cloudError: Exception) {
                            // Transient cloud failures must not block an operation that passed
                            // the local permission check; its durable event is revalidated on sync.
                            if (!isTransientCloudFailure(cloudError)) throw cloudError
                            _lastSyncError.value = "لا يوجد اتصال سحابي حالياً؛ ستبقى العملية محلية حتى عودة الإنترنت."
                        }
                    }
                    operation()
                } catch (error: Exception) {
                    _userMessage.emit(ArabicErrorFormatter.translate(error.localizedMessage ?: deniedMessage))
                } finally {
                    endBusyOperation(busyToken)
                }
            }
        }
    }

    // Multi-Device Setup & Controls
    fun switchToMainDeviceMode() {
        viewModelScope.launch {
            _pairingError.value = null
            _lastSyncError.value = null
            try {
                // Verify the immutable cloud owner before changing local role or
                // clearing any paired data. A linked account can never promote itself.
                cloudSyncEngine.ensureMainWorkspace()
            } catch (error: Exception) {
                val detail = error.localizedMessage ?: "الحساب الحالي ليس مالك المساحة السحابية"
                _pairingError.value = detail
                _userMessage.emit("لا يمكن تحويل هذا الحساب إلى رئيسي: $detail")
                return@launch
            }

            subSyncJob?.cancel()
            subSyncJob = null
            val hasActivePairing = preferences.subSessionTokenFlow.first().isNotBlank()
            if (hasActivePairing) {
                repository.clearAllUserData(preserveAuditLogs = false)
            }
            preferences.clearSubPairingAndSwitchToMain()
            _userMessage.emit(
                if (hasActivePairing) "تم فك ارتباط الجهاز بعد التحقق من ملكية المساحة"
                else "تم التحقق من هوية المالك الرئيسي"
            )
        }
    }

    fun switchToSubDeviceDraftMode() {
        viewModelScope.launch {
            // A main device with any registered device history must remain a main device.
            if (preferences.getLinkedSubDevicesSnapshot().isNotEmpty()) {
                _userMessage.emit("لا يمكن تحويل الجهاز الرئيسي إلى جهاز فرعي ما دامت لديه أجهزة فرعية مسجلة")
                return@launch
            }
            _pairingError.value = null
            _lastSyncError.value = null
            preferences.setDeviceRole(DeviceRole.SUB)
        }
    }

    fun refreshMainServerInfo() {
        app.applicationScope.launch(Dispatchers.IO) {
            if (!mainFirebaseRefreshMutex.tryLock()) return@launch
            _isCloudConnected.value = false
            try {
                check(isMainDevice.value) { "هذا الفحص مخصص للجهاز الرئيسي" }
                val identity = cloudOperationRepository.ensureMainDeviceIdentity(
                    preferences = preferences,
                    workspaceName = "مخزني الذكي",
                    deviceName = "الجهاز الرئيسي"
                )
                preferences.setCanonicalWorkspaceCode(identity.workspaceId)
                val rows = cloudOperationRepository.listPendingDeviceJoinRequests(identity.workspaceId)
                _pendingAccountJoinRequests.value = rows.map { row ->
                    CloudJoinRequest(
                        uid = row.requesterUserId,
                        email = row.requesterEmail,
                        displayName = row.requesterDisplayName,
                        deviceName = row.deviceName,
                        installationId = row.deviceFingerprint,
                        createdAtMillis = 0L,
                        requestId = row.id
                    )
                }
                _lastSyncError.value = null
                _isCloudConnected.value = true
                _userMessage.emit("اتصال الخدمة السحابية يعمل. تم تحديث طلبات انضمام الأجهزة.")
            } catch (cancelled: CancellationException) {
                _isCloudConnected.value = false
                _lastSyncError.value = "تم إيقاف تحديث طلبات الانضمام. حاول مرة أخرى."
            } catch (error: Exception) {
                _isCloudConnected.value = false
                _lastSyncError.value = "فشل تحديث طلبات الخدمة السحابية: ${error.localizedMessage ?: error.javaClass.simpleName}"
                _userMessage.emit(_lastSyncError.value ?: "تعذر تحديث طلبات الانضمام")
            } finally {
                mainFirebaseRefreshMutex.unlock()
            }
        }
    }

    fun submitAccountJoinRequest(ownerEmail: String, requestedDeviceName: String) {
        app.applicationScope.launch(Dispatchers.IO) {
            _isPairingInProgress.value = true
            _pairingError.value = null
            _accountJoinStatus.value = null
            try {
                val cleanDeviceName = requestedDeviceName.trim()
                require(cleanDeviceName.isNotBlank()) { "أدخل اسماً واضحاً لهذا الجهاز قبل طلب الربط" }
                // Keep the approved display name locally so every later voucher and
                // audit event is saved under the name shown on the owner's device list.
                preferences.setDeviceName(cleanDeviceName)
                val result = cloudOperationRepository.submitDeviceJoinRequest(
                    preferences = preferences,
                    ownerEmail = ownerEmail,
                    deviceName = cleanDeviceName
                )
                val workspaceId = result["workspace_id"]?.toString()?.trim('"').orEmpty()
                val owner = result["owner_email"]?.toString()?.trim('"').orEmpty()
                _joinRequestWorkspaceId.value = workspaceId
                _accountJoinStatus.value = "PENDING"
                _userMessage.emit("تم إرسال طلب الانضمام إلى $owner. انتظر موافقة المستخدم الرئيسي.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _pairingError.value = error.localizedMessage ?: "تعذر إرسال طلب الانضمام"
                _accountJoinStatus.value = "ERROR"
                _userMessage.emit(_pairingError.value ?: "تعذر إرسال الطلب")
            } finally {
                _isPairingInProgress.value = false
            }
        }
    }

    fun checkAccountJoinApproval() {
        app.applicationScope.launch(Dispatchers.IO) {
            _isPairingInProgress.value = true
            try {
                val status = cloudOperationRepository.getMyDeviceJoinRequestStatus()
                if (status == null) {
                    _accountJoinStatus.value = "ERROR"
                    _pairingError.value = "لم يتم العثور على طلب انضمام. أعد إرسال الطلب."
                    return@launch
                }
                _joinRequestWorkspaceId.value = status.workspaceId
                when (status.status) {
                    "PENDING" -> {
                        _accountJoinStatus.value = "PENDING"
                        _userMessage.emit("لا يزال طلبك بانتظار موافقة المستخدم الرئيسي")
                    }
                    "APPROVED" -> {
                        val userId = SupabaseAuthClient.currentUserIdOrNull()
                            ?: throw IllegalStateException("انتهت جلسة الخدمة السحابية. سجّل الدخول مجدداً.")
                        val deviceId = status.deviceId
                            ?: throw IllegalStateException("تمت الموافقة لكن هوية الجهاز لم تُنشأ")
                        preferences.saveSupabaseIdentity(userId, status.workspaceId, deviceId)
                        preferences.setCanonicalWorkspaceCode(status.workspaceId)
                        val remoteGrants = cloudOperationRepository.getMyWarehousePermissions(status.workspaceId)
                        val warehouseGrants = remoteGrants.map { row ->
                            val p = row.permissions
                            fun flag(key: String, default: Boolean = false) =
                                p[key]?.let { runCatching { it.toString().toBooleanStrict() }.getOrNull() } ?: default
                            fun stringList(key: String): List<String> =
                                p[key]?.let { value ->
                                    runCatching {
                                        kotlinx.serialization.json.Json.decodeFromString<List<String>>(value.toString())
                                    }.getOrDefault(emptyList())
                                }.orEmpty().filter { it.isNotBlank() }
                            WarehousePermission(
                                warehouseId = row.localId,
                                canView = flag("canView", true) || listOf(
                                    "canInward", "canDisburse", "canExcludeSerialUnits",
                                    "canRestoreExcludedItems", "canDeleteExcludedItems",
                                    "canRestoreDeletedItems", "canDeleteDeletedItems",
                                    "canRestoreDeletedExcludedItems", "canDeleteDeletedExcludedItems",
                                    "canAdjust", "canReports", "canEdit", "canEditInventory",
                                    "canDeleteItem", "canAddItem", "canEditIssueVoucher",
                                    "canDeleteIssueVoucher", "canEditSupplyVoucher",
                                    "canDeleteSupplyVoucher", "canDeleteWarehouse",
                                    "canAddPersonnel", "canEditPersonnelArming",
                                    "canCorrectPersonnelExcel", "canCorrectPersonnelArmingExcel",
                                    "canSavePersonnelReports", "canSavePersonnelArmingReports",
                                    "canViewPrivateReportTemplates", "canViewPersonnelDetailedModel",
                                    "canTransferMainOwnership"
                                ).any { flag(it) },
                                canInward = flag("canInward"),
                                canDisburse = flag("canDisburse"),
                                canTransfer = false,
                                canExcludeSerialUnits = flag("canExcludeSerialUnits"),
                                canRestoreExcludedItems = flag("canRestoreExcludedItems"),
                                canDeleteExcludedItems = flag("canDeleteExcludedItems"),
                                canRestoreDeletedItems = flag("canRestoreDeletedItems"),
                                canDeleteDeletedItems = flag("canDeleteDeletedItems"),
                                canRestoreDeletedExcludedItems = flag("canRestoreDeletedExcludedItems"),
                                canDeleteDeletedExcludedItems = flag("canDeleteDeletedExcludedItems"),
                                canAdjust = flag("canAdjust"),
                                canReports = flag("canReports"),
                                canEdit = flag("canEdit"),
                                canEditInventory = flag("canEditInventory"),
                                canDeleteItem = flag("canDeleteItem"),
                                canEditIssueVoucher = flag("canEditIssueVoucher"),
                                canDeleteIssueVoucher = flag("canDeleteIssueVoucher"),
                                canEditSupplyVoucher = flag("canEditSupplyVoucher"),
                                canDeleteSupplyVoucher = flag("canDeleteSupplyVoucher"),
                                canAddItem = flag("canAddItem"),
                                canDeleteWarehouse = flag("canDeleteWarehouse"),
                                canAddPersonnel = flag("canAddPersonnel"),
                                canEditPersonnelArming = flag("canEditPersonnelArming"),
                                canCorrectPersonnelExcel = flag("canCorrectPersonnelExcel"),
                                canCorrectPersonnelArmingExcel = flag("canCorrectPersonnelArmingExcel"),
                                canSavePersonnelReports = flag("canSavePersonnelReports"),
                                canSavePersonnelArmingReports = flag("canSavePersonnelArmingReports"),
                                restrictItemCategories = flag("restrictItemCategories"),
                                visibleItemCategories = stringList("visibleItemCategories"),
                                manageableItemCategories = stringList("manageableItemCategories"),
                                manageableSubUserIds = stringList("manageableSubUserIds"),
                                canManageSubDevicePermissions = flag("canManageSubDevicePermissions"),
                                restrictPersonnelMainUnits = flag("restrictPersonnelMainUnits"),
                                visiblePersonnelMainUnits = stringList("visiblePersonnelMainUnits"),
                                canViewPrivateReportTemplates = flag("canViewPrivateReportTemplates"),
                                canViewPersonnelDetailedModel = flag("canViewPersonnelDetailedModel"),
                                canTransferMainOwnership = flag("canTransferMainOwnership"),
                                showPersonnelStatusInCards = flag("showPersonnelStatusInCards", true),
                                showPersonnelNotesInCards = flag("showPersonnelNotesInCards", true),
                                showPersonnelStatusInReports = flag("showPersonnelStatusInReports", true),
                                showPersonnelNotesInReports = flag("showPersonnelNotesInReports", true),
                                showPersonnelArmedStatusInCards = flag("showPersonnelArmedStatusInCards", true),
                                showPersonnelWeaponNumberInCards = flag("showPersonnelWeaponNumberInCards", true),
                                showPersonnelWeaponNoteInCards = flag("showPersonnelWeaponNoteInCards", true),
                                showPersonnelArmedStatusInEditor = flag("showPersonnelArmedStatusInEditor", true),
                                showPersonnelWeaponNumberInEditor = flag("showPersonnelWeaponNumberInEditor", true),
                                showPersonnelWeaponNoteInEditor = flag("showPersonnelWeaponNoteInEditor", true),
                                showPersonnelArmedStatusInReports = flag("showPersonnelArmedStatusInReports", true),
                                showPersonnelWeaponNumberInReports = flag("showPersonnelWeaponNumberInReports", true),
                                showPersonnelOutsideRateOnDashboard = flag("showPersonnelOutsideRateOnDashboard", true),
                                showPersonnelHomeOnlyToggle = flag("showPersonnelHomeOnlyToggle", true)
                            )
                        }
                        val restoredPermissions = DevicePermissions(
                            isMainDevice = false,
                            canAddItems = remoteGrants.any { row ->
                                val permissions = row.permissions
                                val key = if (permissions.containsKey("canAddCatalogItem")) "canAddCatalogItem" else "canAddItems"
                                permissions[key]?.toString()?.toBoolean() == true
                            },
                            canImportItemUnits = remoteGrants.any { it.permissions["canImportItemUnits"]?.toString()?.toBoolean() == true },
                            canInward = warehouseGrants.any { it.canInward },
                            canDisburse = warehouseGrants.any { it.canDisburse },
                            canEditDelete = warehouseGrants.any { it.canEdit },
                            canEditInventory = warehouseGrants.any { it.canEditInventory },
                            canDeleteItem = remoteGrants.any { row ->
                                val permissions = row.permissions
                                val key = if (permissions.containsKey("canDeleteCatalogItem")) "canDeleteCatalogItem" else "canDeleteItem"
                                permissions[key]?.toString()?.toBoolean() == true
                            },
                            canEditIssueVoucher = false,
                            canDeleteIssueVoucher = false,
                            canEditSupplyVoucher = false,
                            canDeleteSupplyVoucher = false,
                            canEditCatalogItems = remoteGrants.any { it.permissions["canEditCatalogItems"]?.toString()?.toBoolean() == true },
                            canBackup = remoteGrants.any { it.permissions["canBackup"]?.toString()?.toBoolean() == true },
                            canViewAllWarehouses = false,
                            warehousePermissions = warehouseGrants
                        )
                        preferences.savePairedSubDevice(
                            hostUrl = "cloud://${status.workspaceId}",
                            workspaceCode = status.workspaceId,
                            deviceSlotId = status.requestId,
                            deviceName = preferences.deviceNameFlow.first().ifBlank { "جهاز فرعي" },
                            sessionToken = "SUPABASE_ACCOUNT",
                            permissions = restoredPermissions,
                            appliedRevision = 1L
                        )
                        // Set the one-time restore request only after Supabase confirms
                        // this device is approved and its exact warehouse grants are saved.
                        if (!preferences.isWorkspaceRestorePending() &&
                            !preferences.hasImportedWorkspaceHistory(deviceId)
                        ) {
                            preferences.markWorkspaceRestorePending()
                        }
                        SupabaseSyncWorker.requestImmediate(getApplication())
                        _accountJoinStatus.value = "APPROVED"
                        _isCloudConnected.value = true
                        _pairingError.value = null
                        _userMessage.emit("وافق المستخدم الرئيسي. تم ربط الجهاز بهوية مساحة العمل السحابية.")
                    }
                    "REJECTED" -> {
                        _accountJoinStatus.value = "REJECTED"
                        _pairingError.value = "رفض المستخدم الرئيسي طلب الانضمام"
                    }
                    else -> {
                        _accountJoinStatus.value = "ERROR"
                        _pairingError.value = "حالة طلب الانضمام غير معروفة. أعد إرسال الطلب."
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _pairingError.value = error.localizedMessage ?: "تعذر التحقق من حالة الطلب"
            } finally {
                _isPairingInProgress.value = false
            }
        }
    }

    fun approveAccountJoinRequest(
        request: CloudJoinRequest,
        canAddItems: Boolean,
        canInward: Boolean,
        canDisburse: Boolean,
        canEditDelete: Boolean,
        canBackup: Boolean,
        canViewAllWarehouses: Boolean,
        warehousePermissions: List<WarehousePermission>,
        canDeleteItem: Boolean,
        canEditIssueVoucher: Boolean,
        canDeleteIssueVoucher: Boolean,
        canEditSupplyVoucher: Boolean,
        canDeleteSupplyVoucher: Boolean,
        canEditCatalogItems: Boolean,
        canManageUnitsAndCategories: Boolean = false,
        canImportItemUnits: Boolean = false
    ) {
        // Prevent rapid repeated taps from submitting duplicate approvals.
        if (_isApprovingAccountJoinRequest.value) return
        _isApprovingAccountJoinRequest.value = true
        _lastSyncError.value = null

        app.applicationScope.launch(Dispatchers.IO) {
            try {
                check(preferences.deviceRoleFlow.first() == DeviceRole.MAIN) {
                    "اعتماد المستخدمين الفرعيين متاح من الجهاز الرئيسي فقط"
                }
                // Flush owner edits/deletes and publish the current full snapshot
                // before Supabase makes this approval visible to the secondary account.
                app.supabaseSyncEngine.syncOnce()

                val current = preferences.getLinkedSubDevicesSnapshot().toMutableList()
                val existingIndex = current.indexOfFirst { it.id == request.uid }
                val previousSlot = current.getOrNull(existingIndex)

                // Preserve a previous permission profile only when it was actually complete.
                // A previously-approved account can exist locally even though its cloud
                // permission save failed; in that case the owner has just selected new
                // grants in the dialog, and those new choices must take precedence.
                val previousPermissionProfile = previousSlot?.takeIf { slot ->
                    slot.canViewAllWarehouses || slot.warehousePermissions.any { it.canView }
                }
                val restoredCanAddItems = previousPermissionProfile?.canAddItems ?: canAddItems
                val restoredCanImportItemUnits = previousPermissionProfile?.canImportItemUnits ?: canImportItemUnits
                val restoredCanInward = previousPermissionProfile?.canInward ?: canInward
                val restoredCanDisburse = previousPermissionProfile?.canDisburse ?: canDisburse
                val restoredCanEditDelete = previousPermissionProfile?.canEditDelete ?: canEditDelete
                val restoredCanEditInventory = previousPermissionProfile?.canEditInventory ?: false
                val restoredCanDeleteItem = previousPermissionProfile?.canDeleteItem ?: canDeleteItem
                val restoredCanEditIssue = previousPermissionProfile?.canEditIssueVoucher ?: canEditIssueVoucher
                val restoredCanDeleteIssue = previousPermissionProfile?.canDeleteIssueVoucher ?: canDeleteIssueVoucher
                val restoredCanEditSupply = previousPermissionProfile?.canEditSupplyVoucher ?: canEditSupplyVoucher
                val restoredCanDeleteSupply = previousPermissionProfile?.canDeleteSupplyVoucher ?: canDeleteSupplyVoucher
                val restoredCanEditCatalog = previousPermissionProfile?.canEditCatalogItems ?: canEditCatalogItems
                val restoredCanManageUnitsAndCategories =
                    previousPermissionProfile?.canManageUnitsAndCategories ?: canManageUnitsAndCategories
                val restoredCanBackup = previousPermissionProfile?.canBackup ?: canBackup
                val restoredCanViewAll = previousPermissionProfile?.canViewAllWarehouses ?: canViewAllWarehouses
                val restoredWarehousePermissions =
                    previousPermissionProfile?.warehousePermissions ?: warehousePermissions

                // Resolve every local warehouse to its stable cloud UUID before approving.
                // This means a mapping failure leaves the request PENDING, not half-approved.
                val workspaceId = preferences.getSupabaseWorkspaceId()
                check(workspaceId.isNotBlank()) { "هوية مساحة العمل السحابية غير موجودة على الجهاز الرئيسي" }

                val preservedDeviceName = previousSlot?.deviceName
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?: request.deviceName.ifBlank { request.displayName.ifBlank { request.email } }
                val slot = LinkedSubDevice(
                    id = request.uid,
                    deviceName = preservedDeviceName,
                    passwordSalt = previousSlot?.passwordSalt.orEmpty(),
                    passwordHash = previousSlot?.passwordHash.orEmpty(),
                    sessionToken = "SUPABASE_ACCOUNT",
                    boundInstallationId = request.installationId,
                    isClaimed = true,
                    isKicked = false,
                    wasUnlinked = false,
                    canAddItems = restoredCanAddItems,
                    canImportItemUnits = restoredCanImportItemUnits,
                    canInward = restoredCanInward,
                    canDisburse = restoredCanDisburse,
                    canEditDelete = restoredCanEditDelete,
                    canEditInventory = restoredCanEditInventory,
                    canDeleteItem = restoredCanDeleteItem,
                    canEditIssueVoucher = false,
                    canDeleteIssueVoucher = false,
                    canEditSupplyVoucher = false,
                    canDeleteSupplyVoucher = false,
                    canEditCatalogItems = restoredCanEditCatalog,
                    canManageUnitsAndCategories = restoredCanManageUnitsAndCategories,
                    canBackup = restoredCanBackup,
                    canViewAllWarehouses = restoredCanViewAll,
                    warehousePermissions = restoredWarehousePermissions,
                    createdAt = previousSlot?.createdAt ?: System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis()
                )

                val allWarehouses = repository.allWarehouses.first()
                val selectedGrants = (if (restoredCanViewAll) {
                    allWarehouses.map { warehouse ->
                        val configured = restoredWarehousePermissions.firstOrNull { it.warehouseId == warehouse.id }
                        WarehousePermission(
                            warehouseId = warehouse.id,
                            canView = true,
                            canInward = configured?.canInward ?: false,
                            canDisburse = configured?.canDisburse ?: false,
                            canTransfer = false,
                            canExcludeSerialUnits = configured?.canExcludeSerialUnits ?: false,
                            canRestoreExcludedItems = configured?.canRestoreExcludedItems ?: false,
                            canDeleteExcludedItems = configured?.canDeleteExcludedItems ?: false,
                            canRestoreDeletedItems = configured?.canRestoreDeletedItems ?: false,
                            canDeleteDeletedItems = configured?.canDeleteDeletedItems ?: false,
                            canRestoreDeletedExcludedItems = configured?.canRestoreDeletedExcludedItems ?: false,
                            canDeleteDeletedExcludedItems = configured?.canDeleteDeletedExcludedItems ?: false,
                            canAdjust = configured?.canAdjust ?: false,
                            canReports = configured?.canReports ?: false,
                            canEdit = configured?.canEdit ?: false,
                            canEditInventory = configured?.canEditInventory ?: false,
                            canDeleteItem = configured?.canDeleteItem ?: false,
                            canEditIssueVoucher = configured?.canEditIssueVoucher ?: false,
                            canDeleteIssueVoucher = configured?.canDeleteIssueVoucher ?: false,
                            canEditSupplyVoucher = configured?.canEditSupplyVoucher ?: false,
                            canDeleteSupplyVoucher = configured?.canDeleteSupplyVoucher ?: false,
                            canAddItem = configured?.canAddItem ?: false,
                            canDeleteWarehouse = configured?.canDeleteWarehouse ?: false,
                            canAddPersonnel = configured?.canAddPersonnel ?: false,
                            canEditPersonnelArming = configured?.canEditPersonnelArming ?: false,
                            canCorrectPersonnelExcel = configured?.canCorrectPersonnelExcel ?: false,
                            canCorrectPersonnelArmingExcel = configured?.canCorrectPersonnelArmingExcel ?: false,
                            canSavePersonnelReports = configured?.canSavePersonnelReports ?: false,
                            canSavePersonnelArmingReports = configured?.canSavePersonnelArmingReports ?: false,
                            restrictItemCategories = configured?.restrictItemCategories ?: false,
                            visibleItemCategories = configured?.visibleItemCategories.orEmpty(),
                             manageableItemCategories = configured?.manageableItemCategories.orEmpty(),
                             manageableSubUserIds = configured?.manageableSubUserIds.orEmpty(),
                            restrictPersonnelMainUnits = configured?.restrictPersonnelMainUnits ?: false,
                            visiblePersonnelMainUnits = configured?.visiblePersonnelMainUnits.orEmpty(),
                            showPersonnelStatusInCards = configured?.showPersonnelStatusInCards ?: true,
                            showPersonnelNotesInCards = configured?.showPersonnelNotesInCards ?: true,
                            showPersonnelStatusInReports = configured?.showPersonnelStatusInReports ?: true,
                            showPersonnelNotesInReports = configured?.showPersonnelNotesInReports ?: true,
                            showPersonnelArmedStatusInCards = configured?.showPersonnelArmedStatusInCards ?: true,
                            showPersonnelWeaponNumberInCards = configured?.showPersonnelWeaponNumberInCards ?: true,
                            showPersonnelWeaponNoteInCards = configured?.showPersonnelWeaponNoteInCards ?: true,
                            showPersonnelArmedStatusInEditor = configured?.showPersonnelArmedStatusInEditor ?: true,
                            showPersonnelWeaponNumberInEditor = configured?.showPersonnelWeaponNumberInEditor ?: true,
                            showPersonnelWeaponNoteInEditor = configured?.showPersonnelWeaponNoteInEditor ?: true,
                            showPersonnelArmedStatusInReports = configured?.showPersonnelArmedStatusInReports ?: true,
                            showPersonnelWeaponNumberInReports = configured?.showPersonnelWeaponNumberInReports ?: true,
                            showPersonnelOutsideRateOnDashboard = configured?.showPersonnelOutsideRateOnDashboard ?: true,
                            showPersonnelHomeOnlyToggle = configured?.showPersonnelHomeOnlyToggle ?: true,
                            canViewPrivateReportTemplates = configured?.canViewPrivateReportTemplates ?: false,
                            canViewPersonnelDetailedModel = configured?.canViewPersonnelDetailedModel ?: false,
                            canTransferMainOwnership = configured?.canTransferMainOwnership ?: false,
                            canManageSubDevicePermissions = configured?.canManageSubDevicePermissions ?: false
                        )
                    }
                } else restoredWarehousePermissions.filter { grant ->
                    allWarehouses.any { it.id == grant.warehouseId }
                }).map { grant ->
                    val isPersonnelWarehouse = allWarehouses.firstOrNull { it.id == grant.warehouseId }
                        ?.name?.trim()?.equals(PERSONNEL_WAREHOUSE_NAME, ignoreCase = true) == true
                    if (!isPersonnelWarehouse) grant else grant.copy(
                        canRestoreExcludedItems = false,
                        canDeleteExcludedItems = false,
                        canRestoreDeletedItems = false,
                        canDeleteDeletedItems = false,
                        canRestoreDeletedExcludedItems = false,
                        canDeleteDeletedExcludedItems = false
                    )
                }

                val cloudGrants = linkedMapOf<String, kotlinx.serialization.json.JsonObject>()
                selectedGrants.forEach { grant ->
                    val warehouse = allWarehouses.firstOrNull { it.id == grant.warehouseId }
                        ?: throw IllegalStateException("المخزن المحدد للصلاحيات غير موجود محلياً")
                    val cloudWarehouseId = cloudOperationRepository.ensureCloudWarehouse(
                        workspaceId, warehouse.id, warehouse.name
                    )
                    cloudGrants[cloudWarehouseId] = kotlinx.serialization.json.buildJsonObject {
                        put("canView", kotlinx.serialization.json.JsonPrimitive(grant.canView))
                        put("canInward", kotlinx.serialization.json.JsonPrimitive(grant.canInward))
                        put("canDisburse", kotlinx.serialization.json.JsonPrimitive(grant.canDisburse))
                        put("canTransfer", kotlinx.serialization.json.JsonPrimitive(false))
                        put("canExcludeSerialUnits", kotlinx.serialization.json.JsonPrimitive(grant.canExcludeSerialUnits))
                        put("canRestoreExcludedItems", kotlinx.serialization.json.JsonPrimitive(grant.canRestoreExcludedItems))
                        put("canDeleteExcludedItems", kotlinx.serialization.json.JsonPrimitive(grant.canDeleteExcludedItems))
                        put("canRestoreDeletedItems", kotlinx.serialization.json.JsonPrimitive(grant.canRestoreDeletedItems))
                        put("canDeleteDeletedItems", kotlinx.serialization.json.JsonPrimitive(grant.canDeleteDeletedItems))
                        put("canRestoreDeletedExcludedItems", kotlinx.serialization.json.JsonPrimitive(grant.canRestoreDeletedExcludedItems))
                        put("canDeleteDeletedExcludedItems", kotlinx.serialization.json.JsonPrimitive(grant.canDeleteDeletedExcludedItems))
                        put("canAdjust", kotlinx.serialization.json.JsonPrimitive(grant.canAdjust))
                        put("canReports", kotlinx.serialization.json.JsonPrimitive(grant.canReports))
                        put("canEdit", kotlinx.serialization.json.JsonPrimitive(grant.canEdit))
                        put("canEditInventory", kotlinx.serialization.json.JsonPrimitive(grant.canEditInventory))
                        put("canDeleteItem", kotlinx.serialization.json.JsonPrimitive(grant.canDeleteItem))
                        put("canEditIssueVoucher", kotlinx.serialization.json.JsonPrimitive(grant.canEditIssueVoucher))
                        put("canDeleteIssueVoucher", kotlinx.serialization.json.JsonPrimitive(grant.canDeleteIssueVoucher))
                        put("canEditSupplyVoucher", kotlinx.serialization.json.JsonPrimitive(grant.canEditSupplyVoucher))
                        put("canDeleteSupplyVoucher", kotlinx.serialization.json.JsonPrimitive(grant.canDeleteSupplyVoucher))
                        put("canAddItem", kotlinx.serialization.json.JsonPrimitive(grant.canAddItem))
                        put("canDeleteWarehouse", kotlinx.serialization.json.JsonPrimitive(grant.canDeleteWarehouse))
                        put("restrictItemCategories", kotlinx.serialization.json.JsonPrimitive(grant.restrictItemCategories))
                        put("visibleItemCategories", kotlinx.serialization.json.JsonArray(grant.visibleItemCategories.map { kotlinx.serialization.json.JsonPrimitive(it) }))
                        put("restrictPersonnelMainUnits", kotlinx.serialization.json.JsonPrimitive(grant.restrictPersonnelMainUnits))
                        put("visiblePersonnelMainUnits", kotlinx.serialization.json.JsonArray(grant.visiblePersonnelMainUnits.map { kotlinx.serialization.json.JsonPrimitive(it) }))
                        put("showPersonnelStatusInCards", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelStatusInCards))
                        put("showPersonnelNotesInCards", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelNotesInCards))
                        put("showPersonnelStatusInReports", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelStatusInReports))
                        put("showPersonnelNotesInReports", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelNotesInReports))
                        put("showPersonnelArmedStatusInCards", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelArmedStatusInCards))
                        put("showPersonnelWeaponNumberInCards", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelWeaponNumberInCards))
                        put("showPersonnelWeaponNoteInCards", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelWeaponNoteInCards))
                        put("showPersonnelArmedStatusInEditor", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelArmedStatusInEditor))
                        put("showPersonnelWeaponNumberInEditor", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelWeaponNumberInEditor))
                        put("showPersonnelWeaponNoteInEditor", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelWeaponNoteInEditor))
                        put("showPersonnelArmedStatusInReports", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelArmedStatusInReports))
                        put("showPersonnelWeaponNumberInReports", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelWeaponNumberInReports))
                        put("showPersonnelOutsideRateOnDashboard", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelOutsideRateOnDashboard))
                        put("showPersonnelHomeOnlyToggle", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelHomeOnlyToggle))
                        put("canViewPrivateReportTemplates", kotlinx.serialization.json.JsonPrimitive(grant.canViewPrivateReportTemplates))
                        put("canViewPersonnelDetailedModel", kotlinx.serialization.json.JsonPrimitive(grant.canViewPersonnelDetailedModel))
                        put("canTransferMainOwnership", kotlinx.serialization.json.JsonPrimitive(grant.canTransferMainOwnership))
                        put("canManageSubDevicePermissions", kotlinx.serialization.json.JsonPrimitive(grant.canManageSubDevicePermissions))
                        put("canDeleteCatalogItem", kotlinx.serialization.json.JsonPrimitive(restoredCanDeleteItem))
                        put("canAddCatalogItem", kotlinx.serialization.json.JsonPrimitive(restoredCanAddItems))
                        put("canImportItemUnits", kotlinx.serialization.json.JsonPrimitive(restoredCanImportItemUnits))
                        put("canEditIssueVoucher", kotlinx.serialization.json.JsonPrimitive(restoredCanEditIssue))
                        put("canDeleteIssueVoucher", kotlinx.serialization.json.JsonPrimitive(restoredCanDeleteIssue))
                        put("canEditSupplyVoucher", kotlinx.serialization.json.JsonPrimitive(restoredCanEditSupply))
                        put("canDeleteSupplyVoucher", kotlinx.serialization.json.JsonPrimitive(restoredCanDeleteSupply))
                        put("canEditCatalogItems", kotlinx.serialization.json.JsonPrimitive(restoredCanEditCatalog))
                        put("canBackup", kotlinx.serialization.json.JsonPrimitive(restoredCanBackup))
                    }
                }

                // Approval and grant persistence now commit or roll back together.
                val approval = cloudOperationRepository.approveDeviceJoinRequestWithPermissions(
                    request.requestId,
                    cloudGrants
                )
                val approvedDeviceId = approval["device_id"]?.toString()?.trim('"').orEmpty()
                val approvedWorkspaceId = approval["workspace_id"]?.toString()?.trim('"').orEmpty()
                check(approvedDeviceId.isNotBlank()) { "لم تُرجع الخدمة السحابية هوية الجهاز بعد الموافقة" }
                check(approvedWorkspaceId == workspaceId) {
                    "تمت الموافقة في مساحة عمل مختلفة عن المساحة الحالية"
                }

                val storedSlot = slot.copy(warehousePermissions = selectedGrants)
                if (existingIndex >= 0) current[existingIndex] = storedSlot else current.add(0, storedSlot)
                preferences.saveLinkedSubDevices(current)
                _pendingAccountJoinRequests.value =
                    _pendingAccountJoinRequests.value.filterNot { it.uid == request.uid }
                _lastSyncError.value = null
                SupabaseSyncWorker.requestImmediate(getApplication())
                _userMessage.emit(
                    if (previousSlot != null) {
                        "تم إعادة ربط حساب ${request.email} واستعادة سجل جهازه وصلاحياته"
                    } else {
                        "تم اعتماد حساب ${request.email} وحفظ صلاحياته بنجاح"
                    }
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val details = error.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: error.javaClass.simpleName
                _lastSyncError.value = "تعذر اعتماد ${request.email}: $details"
                _userMessage.emit(_lastSyncError.value ?: "تعذر اعتماد الحساب")
            } finally {
                _isApprovingAccountJoinRequest.value = false
            }
        }
    }

    fun rejectAccountJoinRequest(request: CloudJoinRequest) {
        if (_isApprovingAccountJoinRequest.value) return
        _isApprovingAccountJoinRequest.value = true
        _lastSyncError.value = null

        app.applicationScope.launch(Dispatchers.IO) {
            try {
                check(preferences.deviceRoleFlow.first() == DeviceRole.MAIN) {
                    "رفض طلبات الانضمام متاح من الجهاز الرئيسي فقط"
                }
                val workspaceId = preferences.getSupabaseWorkspaceId()
                val rejectionMessage = try {
                    cloudOperationRepository.rejectDeviceJoinRequest(request.requestId)
                    "تم رفض طلب انضمام ${request.email} بنجاح"
                } catch (rejectError: Exception) {
                    val reason = rejectError.localizedMessage.orEmpty()
                    val alreadyReviewed = reason.contains("JOIN_REQUEST_ALREADY_REVIEWED", ignoreCase = true) ||
                        reason.contains("already reviewed", ignoreCase = true)
                    if (!alreadyReviewed) throw rejectError

                    check(workspaceId.isNotBlank()) {
                        "هوية مساحة العمل السحابية غير موجودة لإلغاء الاعتماد السابق"
                    }
                    // The request list also returns APPROVED accounts whose permission
                    // save was interrupted. For those, cancel the existing approval rather
                    // than trying to reject an already-reviewed request.
                    cloudOperationRepository.revokeWorkspaceMember(workspaceId, request.uid)
                    val current = preferences.getLinkedSubDevicesSnapshot().toMutableList()
                    val slotIndex = current.indexOfFirst { it.id == request.uid }
                    if (slotIndex >= 0) {
                        current[slotIndex] = current[slotIndex].copy(
                            isKicked = true,
                            sessionToken = UUID.randomUUID().toString(),
                            updatedAt = System.currentTimeMillis()
                        )
                        preferences.saveLinkedSubDevices(current)
                        preferences.incrementSyncRevision()
                    }
                    "تم إلغاء الموافقة السابقة على حساب ${request.email} وإيقاف عضويته"
                }
                _pendingAccountJoinRequests.value =
                    _pendingAccountJoinRequests.value.filterNot { it.requestId == request.requestId }
                _lastSyncError.value = null
                _userMessage.emit(rejectionMessage)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val details = error.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: error.javaClass.simpleName
                _lastSyncError.value = "تعذر رفض طلب ${request.email}: $details"
                _userMessage.emit(_lastSyncError.value ?: "تعذر رفض طلب الانضمام")
            } finally {
                _isApprovingAccountJoinRequest.value = false
            }
        }
    }

    fun regenerateWorkspaceCode() {
        viewModelScope.launch {
            val existingDevices = preferences.getLinkedSubDevicesSnapshot()
            if (existingDevices.isNotEmpty()) {
                _userMessage.emit("لا يمكن تغيير رمز مساحة العمل بعد تسجيل الأجهزة؛ أنشئ دعوة جديدة لكل جهاز عند الحاجة.")
                return@launch
            }
            val current = preferences.workspaceCodeFlow.first()
            if (current.isNotBlank()) {
                _userMessage.emit("رمز مساحة العمل ثابت للحفاظ على ارتباط البيانات السحابية: $current")
            } else {
                val created = preferences.ensureWorkspaceCode()
                runCatchingCancellable { cloudSyncEngine.ensureMainWorkspace() }
                _userMessage.emit("تم إنشاء مساحة العمل السحابية: $created")
            }
        }
    }

    fun createSubDeviceSlot(
        deviceName: String,
        canAddItems: Boolean,
        canInward: Boolean,
        canDisburse: Boolean,
        canEditDelete: Boolean,
        canBackup: Boolean = false,
        canViewAllWarehouses: Boolean = false,
        warehousePermissions: List<WarehousePermission> = emptyList(),
        canEditInventory: Boolean = canEditDelete,
        canDeleteItem: Boolean = canEditDelete,
        canEditIssueVoucher: Boolean = canEditDelete,
        canDeleteIssueVoucher: Boolean = canEditDelete,
        canEditSupplyVoucher: Boolean = canEditDelete,
        canDeleteSupplyVoucher: Boolean = canEditDelete,
        canEditCatalogItems: Boolean = false,
        canManageUnitsAndCategories: Boolean = false,
        canImportItemUnits: Boolean = false
    ) {
        // Pairing is a user-requested cloud transaction. Run it in the Application scope
        // so a transient screen/ViewModel lifecycle cancellation cannot cancel Firebase Task.await().
        app.applicationScope.launch(Dispatchers.IO) {
            val cleanName = deviceName.trim().ifBlank { "جهاز فرعي #${linkedSubDevices.value.size + 1}" }
            val current = preferences.getLinkedSubDevicesSnapshot().toMutableList()
            if (current.any { it.deviceName.trim().equals(cleanName, ignoreCase = true) }) {
                _userMessage.emit("اسم الجهاز ($cleanName) مستخدم بالفعل. اختر اسماً مختلفاً.")
                return@launch
            }

            val plainPassword = SecurityUtils.generateUniqueDevicePassword(10)
            val salt = SecurityUtils.generateSalt()
            val passwordHash = SecurityUtils.hashPassword(plainPassword, salt)
            val newSlot = LinkedSubDevice(
                id = UUID.randomUUID().toString(),
                deviceName = cleanName,
                passwordSalt = salt,
                passwordHash = passwordHash,
                sessionToken = UUID.randomUUID().toString(),
                boundInstallationId = "",
                isClaimed = false,
                isKicked = false,
                canAddItems = canAddItems,
                canImportItemUnits = canImportItemUnits,
                canInward = canInward,
                canDisburse = canDisburse,
                canEditDelete = canEditDelete,
                canEditInventory = canEditInventory,
                canDeleteItem = canDeleteItem,
                canEditIssueVoucher = canEditIssueVoucher,
                canDeleteIssueVoucher = canDeleteIssueVoucher,
                canEditSupplyVoucher = canEditSupplyVoucher,
                canDeleteSupplyVoucher = canDeleteSupplyVoucher,
                canEditCatalogItems = canEditCatalogItems,
                canManageUnitsAndCategories = canManageUnitsAndCategories,
                canBackup = canBackup,
                canViewAllWarehouses = canViewAllWarehouses,
                warehousePermissions = warehousePermissions,
                createdAt = System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis()
            )

            _isCloudConnected.value = false
            try {
                cloudSyncEngine.createPairingInvite(newSlot, plainPassword)
                _lastSyncError.value = null
                _isCloudConnected.value = true
                current.add(0, newSlot)
                preferences.saveLinkedSubDevices(current)
                val code = preferences.ensureWorkspaceCode()
                val creds = CreatedDeviceCredentials(
                    deviceSlotId = newSlot.id,
                    deviceName = newSlot.deviceName,
                    workspaceCode = code,
                    hostAddress = "CLOUD",
                    plainPassword = plainPassword
                )
                _sessionPairingCredentials.value = _sessionPairingCredentials.value + (newSlot.id to creds)
                _createdDeviceCredentials.value = creds
                _userMessage.emit("تم إنشاء دعوة ربط سحابية صالحة لمدة 30 دقيقة للجهاز ($cleanName)")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _isCloudConnected.value = false
                val detail = error.localizedMessage ?: error.javaClass.simpleName
                _pairingError.value = "فشل إنشاء دعوة Firebase: $detail"
                _lastSyncError.value = _pairingError.value
                _userMessage.emit(_pairingError.value ?: "تعذر إنشاء دعوة الربط")
            }
        }
    }

    fun showSessionCredentialsQr(slotId: String) {
        val cached = _sessionPairingCredentials.value[slotId]
        if (cached != null) {
            _createdDeviceCredentials.value = cached
        }
    }

    fun dismissCreatedDeviceCredentials() {
        _createdDeviceCredentials.value = null
    }

    private suspend fun persistSubDeviceWarehousePermissions(
        userId: String,
        permissions: DevicePermissions,
        delegatedManager: Boolean = false
    ): Int {
        val workspaceId = preferences.getSupabaseWorkspaceId()
        check(workspaceId.isNotBlank()) { "لا توجد مساحة عمل سحابية لهذا الجهاز" }
        val allWarehouses = repository.allWarehouses.first()
        val selected = (if (permissions.canViewAllWarehouses) {
            allWarehouses.map { warehouse ->
                val configured = permissions.warehousePermissions.firstOrNull { it.warehouseId == warehouse.id }
                WarehousePermission(
                    warehouseId = warehouse.id, canView = true,
                    canInward = configured?.canInward ?: false,
                    canDisburse = configured?.canDisburse ?: false,
                    canTransfer = false,
                    canExcludeSerialUnits = configured?.canExcludeSerialUnits ?: false,
                            canRestoreExcludedItems = configured?.canRestoreExcludedItems ?: false,
                            canDeleteExcludedItems = configured?.canDeleteExcludedItems ?: false,
                    canRestoreDeletedItems = configured?.canRestoreDeletedItems ?: false,
                    canDeleteDeletedItems = configured?.canDeleteDeletedItems ?: false,
                    canRestoreDeletedExcludedItems = configured?.canRestoreDeletedExcludedItems ?: false,
                    canDeleteDeletedExcludedItems = configured?.canDeleteDeletedExcludedItems ?: false,
                    canAdjust = configured?.canAdjust ?: false,
                    canReports = configured?.canReports ?: false,
                    canEdit = configured?.canEdit ?: false,
                    canEditInventory = configured?.canEditInventory ?: false,
                    canDeleteItem = configured?.canDeleteItem ?: false,
                    canEditIssueVoucher = configured?.canEditIssueVoucher ?: false,
                    canDeleteIssueVoucher = configured?.canDeleteIssueVoucher ?: false,
                    canEditSupplyVoucher = configured?.canEditSupplyVoucher ?: false,
                    canDeleteSupplyVoucher = configured?.canDeleteSupplyVoucher ?: false,
                    canAddItem = configured?.canAddItem ?: false,
                    canDeleteWarehouse = configured?.canDeleteWarehouse ?: false,
                    canAddPersonnel = configured?.canAddPersonnel ?: false,
                    canEditPersonnelArming = configured?.canEditPersonnelArming ?: false,
                    canCorrectPersonnelExcel = configured?.canCorrectPersonnelExcel ?: false,
                    canCorrectPersonnelArmingExcel = configured?.canCorrectPersonnelArmingExcel ?: false,
                    canSavePersonnelReports = configured?.canSavePersonnelReports ?: false,
                    canSavePersonnelArmingReports = configured?.canSavePersonnelArmingReports ?: false,
                    restrictItemCategories = configured?.restrictItemCategories ?: false,
                    visibleItemCategories = configured?.visibleItemCategories.orEmpty(),
                             manageableItemCategories = configured?.manageableItemCategories.orEmpty(),
                             manageableSubUserIds = configured?.manageableSubUserIds.orEmpty(),
                    restrictPersonnelMainUnits = configured?.restrictPersonnelMainUnits ?: false,
                    visiblePersonnelMainUnits = configured?.visiblePersonnelMainUnits.orEmpty(),
                    showPersonnelStatusInCards = configured?.showPersonnelStatusInCards ?: true,
                    showPersonnelNotesInCards = configured?.showPersonnelNotesInCards ?: true,
                    showPersonnelStatusInReports = configured?.showPersonnelStatusInReports ?: true,
                    showPersonnelNotesInReports = configured?.showPersonnelNotesInReports ?: true,
                    showPersonnelArmedStatusInCards = configured?.showPersonnelArmedStatusInCards ?: true,
                    showPersonnelWeaponNumberInCards = configured?.showPersonnelWeaponNumberInCards ?: true,
                    showPersonnelWeaponNoteInCards = configured?.showPersonnelWeaponNoteInCards ?: true,
                    showPersonnelArmedStatusInEditor = configured?.showPersonnelArmedStatusInEditor ?: true,
                    showPersonnelWeaponNumberInEditor = configured?.showPersonnelWeaponNumberInEditor ?: true,
                    showPersonnelWeaponNoteInEditor = configured?.showPersonnelWeaponNoteInEditor ?: true,
                    showPersonnelArmedStatusInReports = configured?.showPersonnelArmedStatusInReports ?: true,
                    showPersonnelWeaponNumberInReports = configured?.showPersonnelWeaponNumberInReports ?: true,
                    showPersonnelOutsideRateOnDashboard = configured?.showPersonnelOutsideRateOnDashboard ?: true,
                    canViewPrivateReportTemplates = configured?.canViewPrivateReportTemplates ?: false,
                    canViewPersonnelDetailedModel = configured?.canViewPersonnelDetailedModel ?: false,
                    canTransferMainOwnership = configured?.canTransferMainOwnership ?: false,
                    canManageSubDevicePermissions = configured?.canManageSubDevicePermissions ?: false
                )
            }
        } else permissions.warehousePermissions.filter { grant ->
            allWarehouses.any { it.id == grant.warehouseId }
        }).map { grant ->
            val isPersonnelWarehouse = allWarehouses.firstOrNull { it.id == grant.warehouseId }
                ?.name?.trim()?.equals(PERSONNEL_WAREHOUSE_NAME, ignoreCase = true) == true
            if (!isPersonnelWarehouse) grant else grant.copy(
                canRestoreExcludedItems = false,
                canDeleteExcludedItems = false,
                canRestoreDeletedItems = false,
                canDeleteDeletedItems = false,
                canRestoreDeletedExcludedItems = false,
                canDeleteDeletedExcludedItems = false
            )
        }
        val cloudWarehouseByLocalId = cloudOperationRepository.getMyWorkspaceWarehouseMap(workspaceId)
            .associateBy { it.localId }
        val grants = linkedMapOf<String, kotlinx.serialization.json.JsonObject>()
        selected.forEach { grant ->
            val warehouse = allWarehouses.firstOrNull { it.id == grant.warehouseId }
                ?: throw IllegalStateException("المخزن المحدد للصلاحيات غير موجود")
            val cloudId = cloudWarehouseByLocalId[warehouse.id]?.warehouseId
                ?: if (isMainDevice.value) {
                    cloudOperationRepository.ensureCloudWarehouse(workspaceId, warehouse.id, warehouse.name)
                } else {
                    throw IllegalStateException("تعذر العثور على ربط المخزن السحابي ضمن صلاحياتك")
                }
            grants[cloudId] = kotlinx.serialization.json.buildJsonObject {
                put("canView", kotlinx.serialization.json.JsonPrimitive(grant.canView))
                put("canInward", kotlinx.serialization.json.JsonPrimitive(grant.canInward))
                put("canDisburse", kotlinx.serialization.json.JsonPrimitive(grant.canDisburse))
                put("canTransfer", kotlinx.serialization.json.JsonPrimitive(false))
                put("canExcludeSerialUnits", kotlinx.serialization.json.JsonPrimitive(grant.canExcludeSerialUnits))
                        put("canRestoreExcludedItems", kotlinx.serialization.json.JsonPrimitive(grant.canRestoreExcludedItems))
                        put("canDeleteExcludedItems", kotlinx.serialization.json.JsonPrimitive(grant.canDeleteExcludedItems))
                put("canRestoreDeletedItems", kotlinx.serialization.json.JsonPrimitive(grant.canRestoreDeletedItems))
                put("canDeleteDeletedItems", kotlinx.serialization.json.JsonPrimitive(grant.canDeleteDeletedItems))
                put("canRestoreDeletedExcludedItems", kotlinx.serialization.json.JsonPrimitive(grant.canRestoreDeletedExcludedItems))
                put("canDeleteDeletedExcludedItems", kotlinx.serialization.json.JsonPrimitive(grant.canDeleteDeletedExcludedItems))
                put("canAdjust", kotlinx.serialization.json.JsonPrimitive(grant.canAdjust))
                put("canReports", kotlinx.serialization.json.JsonPrimitive(grant.canReports))
                put("canEdit", kotlinx.serialization.json.JsonPrimitive(grant.canEdit))
                put("canEditInventory", kotlinx.serialization.json.JsonPrimitive(grant.canEditInventory))
                put("canDeleteItem", kotlinx.serialization.json.JsonPrimitive(grant.canDeleteItem))
                put("canEditIssueVoucher", kotlinx.serialization.json.JsonPrimitive(grant.canEditIssueVoucher))
                put("canDeleteIssueVoucher", kotlinx.serialization.json.JsonPrimitive(grant.canDeleteIssueVoucher))
                put("canEditSupplyVoucher", kotlinx.serialization.json.JsonPrimitive(grant.canEditSupplyVoucher))
                put("canDeleteSupplyVoucher", kotlinx.serialization.json.JsonPrimitive(grant.canDeleteSupplyVoucher))
                put("canAddItem", kotlinx.serialization.json.JsonPrimitive(grant.canAddItem))
                put("canDeleteWarehouse", kotlinx.serialization.json.JsonPrimitive(grant.canDeleteWarehouse))
                put("canAddPersonnel", kotlinx.serialization.json.JsonPrimitive(grant.canAddPersonnel))
                put("canEditPersonnelArming", kotlinx.serialization.json.JsonPrimitive(grant.canEditPersonnelArming))
                put("canCorrectPersonnelExcel", kotlinx.serialization.json.JsonPrimitive(grant.canCorrectPersonnelExcel))
                put("canCorrectPersonnelArmingExcel", kotlinx.serialization.json.JsonPrimitive(grant.canCorrectPersonnelArmingExcel))
                put("canSavePersonnelReports", kotlinx.serialization.json.JsonPrimitive(grant.canSavePersonnelReports))
                put("canSavePersonnelArmingReports", kotlinx.serialization.json.JsonPrimitive(grant.canSavePersonnelArmingReports))
                put("restrictItemCategories", kotlinx.serialization.json.JsonPrimitive(grant.restrictItemCategories))
                put("visibleItemCategories", kotlinx.serialization.json.JsonArray(grant.visibleItemCategories.map { kotlinx.serialization.json.JsonPrimitive(it) }))
                put("restrictPersonnelMainUnits", kotlinx.serialization.json.JsonPrimitive(grant.restrictPersonnelMainUnits))
                put("visiblePersonnelMainUnits", kotlinx.serialization.json.JsonArray(grant.visiblePersonnelMainUnits.map { kotlinx.serialization.json.JsonPrimitive(it) }))
                put("showPersonnelStatusInCards", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelStatusInCards))
                put("showPersonnelNotesInCards", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelNotesInCards))
                put("showPersonnelStatusInReports", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelStatusInReports))
                put("showPersonnelNotesInReports", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelNotesInReports))
                put("showPersonnelArmedStatusInCards", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelArmedStatusInCards))
                put("showPersonnelWeaponNumberInCards", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelWeaponNumberInCards))
                put("showPersonnelWeaponNoteInCards", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelWeaponNoteInCards))
                put("showPersonnelArmedStatusInEditor", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelArmedStatusInEditor))
                put("showPersonnelWeaponNumberInEditor", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelWeaponNumberInEditor))
                put("showPersonnelWeaponNoteInEditor", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelWeaponNoteInEditor))
                put("showPersonnelArmedStatusInReports", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelArmedStatusInReports))
                put("showPersonnelWeaponNumberInReports", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelWeaponNumberInReports))
                put("showPersonnelWeaponNoteInReports", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelWeaponNoteInReports))
                put("showPersonnelOutsideRateOnDashboard", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelOutsideRateOnDashboard))
                put("showPersonnelHomeOnlyToggle", kotlinx.serialization.json.JsonPrimitive(grant.showPersonnelHomeOnlyToggle))
                put("canViewPrivateReportTemplates", kotlinx.serialization.json.JsonPrimitive(grant.canViewPrivateReportTemplates))
                put("canViewPersonnelDetailedModel", kotlinx.serialization.json.JsonPrimitive(grant.canViewPersonnelDetailedModel))
                put("canTransferMainOwnership", kotlinx.serialization.json.JsonPrimitive(grant.canTransferMainOwnership))
                // Voucher-history permissions are warehouse-scoped and were already written above.
                // Do not overwrite them with legacy global flags, which are intentionally disabled.
                put("canDeleteCatalogItem", kotlinx.serialization.json.JsonPrimitive(permissions.canDeleteItem))
                put("canAddCatalogItem", kotlinx.serialization.json.JsonPrimitive(permissions.canAddItems))
                put("canImportItemUnits", kotlinx.serialization.json.JsonPrimitive(permissions.canImportItemUnits))
                put("canEditCatalogItems", kotlinx.serialization.json.JsonPrimitive(permissions.canEditCatalogItems))
                put("canManageUnitsAndCategories", kotlinx.serialization.json.JsonPrimitive(permissions.canManageUnitsAndCategories))
                put("canManageSubDevicePermissions", kotlinx.serialization.json.JsonPrimitive(grant.canManageSubDevicePermissions))
                put("requireInternetForModifications", kotlinx.serialization.json.JsonPrimitive(grant.requireInternetForModifications))
                put("manageableItemCategories", kotlinx.serialization.json.JsonArray(grant.manageableItemCategories.map { kotlinx.serialization.json.JsonPrimitive(it) }))
                put("manageableSubUserIds", kotlinx.serialization.json.JsonArray(grant.manageableSubUserIds.map { kotlinx.serialization.json.JsonPrimitive(it) }))
                put("canBackup", kotlinx.serialization.json.JsonPrimitive(permissions.canBackup))
            }
        }
        return cloudOperationRepository.saveWarehousePermissions(
            workspaceId = workspaceId,
            userId = userId,
            grants = grants,
            delegatedManager = delegatedManager
        )
    }

    private suspend fun syncManagedMembersIntoOwnerSlots(members: List<ManagedSubDeviceMember>) {
        val current = preferences.getLinkedSubDevicesSnapshot().toMutableList()
        var changed = false
        members.forEach { member ->
            val index = current.indexOfFirst { it.id == member.userId }
            if (index >= 0) {
                val updated = current[index].copy(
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
                if (updated != current[index]) {
                    current[index] = updated
                    changed = true
                }
            }
        }
        if (changed) preferences.saveLinkedSubDevices(current)
    }

    fun refreshManagedWorkspaceMembers() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                awaitLocalDatabaseStartupReadiness()
                val workspaceId = preferences.getSupabaseWorkspaceId()
                check(workspaceId.isNotBlank()) { "لا توجد مساحة عمل سحابية لهذا الجهاز" }
                val perms = devicePermissions.value
                val ownerDevice = isMainDevice.value || perms.isMainDevice
                val canManage = perms.warehousePermissions.any {
                    it.canView && it.canManageSubDevicePermissions
                }
                if (!ownerDevice && !canManage) {
                    _managedWorkspaceMembers.value = emptyList()
                    return@launch
                }
                managedWorkspaceMembersRefreshMutex.withLock {
                    val remote = cloudOperationRepository.listManageableWorkspaceMembers(workspaceId)
                    _managedWorkspaceMembers.value = remote
                    if (ownerDevice) syncManagedMembersIntoOwnerSlots(remote)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _userMessage.emit(error.localizedMessage ?: "تعذر تحميل صلاحيات المستخدمين الفرعيين")
            }
        }
    }

    fun saveManagedWorkspaceMemberPermissions(
        memberUserId: String,
        warehousePermissions: List<WarehousePermission>,
        canAddItems: Boolean = false,
        canEditDelete: Boolean = false,
        canDeleteItem: Boolean = false,
        canEditCatalogItems: Boolean = false,
        canManageUnitsAndCategories: Boolean = false,
        canImportItemUnits: Boolean = false,
        canBackup: Boolean = false,
        requireInternetForModifications: Boolean = false
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            if (!_isCloudConnected.value) {
                _userMessage.emit("لا يمكن تعديل صلاحيات المستخدمين دون اتصال بالإنترنت. اتصل بالإنترنت ثم حاول مجدداً.")
                return@launch
            }
            try {
                val perms = devicePermissions.value
                val ownerDevice = isMainDevice.value || perms.isMainDevice
                check(ownerDevice || perms.warehousePermissions.any {
                    it.canView && it.canManageSubDevicePermissions
                }) { "لا تملك صلاحية إدارة صلاحيات المستخدمين الفرعيين" }
                check(memberUserId.isNotBlank()) {
                    "معرّف المستخدم المستهدف غير صالح"
                }
                val manageableWarehouseIds = if (ownerDevice) null else perms.warehousePermissions
                    .filter { it.canView && it.canManageSubDevicePermissions }
                    .map { it.warehouseId }.toSet()
                val safeGrants = warehousePermissions
                    .filter { grant ->
                        manageableWarehouseIds == null || grant.warehouseId in manageableWarehouseIds
                    }
                    .map { grant ->
                        grant.copy(
                            canEdit = canEditDelete,
                            requireInternetForModifications = requireInternetForModifications,
                            canManageSubDevicePermissions = ownerDevice && grant.canManageSubDevicePermissions,
                            manageableSubUserIds = if (ownerDevice && grant.canManageSubDevicePermissions) grant.manageableSubUserIds.distinct() else emptyList(),
                            canTransferMainOwnership = ownerDevice && grant.canTransferMainOwnership
                        )
                    }
                managedWorkspaceMembersRefreshMutex.withLock {
                    linkedSubDevicePermissionMutex.withLock {
                        val savedGrantCount = persistSubDeviceWarehousePermissions(
                            userId = memberUserId,
                            permissions = DevicePermissions(
                                isMainDevice = false,
                                canAddItems = canAddItems,
                                canImportItemUnits = canImportItemUnits && (ownerDevice || perms.canImportItemUnits),
                                canEditDelete = canEditDelete,
                                canDeleteItem = canDeleteItem,
                                canEditCatalogItems = canEditCatalogItems,
                                canManageUnitsAndCategories = canManageUnitsAndCategories,
                                canBackup = canBackup,
                                requireInternetForModifications = requireInternetForModifications,
                                warehousePermissions = safeGrants
                            ),
                            delegatedManager = !ownerDevice
                        )
                        check(savedGrantCount == safeGrants.size) {
                            "لم يؤكد الخادم حفظ جميع صلاحيات المخازن المحددة"
                        }
                    }
                    if (!ownerDevice && memberUserId == SupabaseAuthClient.currentUserIdOrNull()) {
                        // Apply the current device's newly saved grants immediately.
                        runCatchingCancellable { app.supabaseSyncEngine.syncOnce() }
                    }
                    // Refresh inside the same lock so an older polling response cannot
                    // replace the just-saved grants in the delegated manager screen.
                    val refreshedMembers = cloudOperationRepository.listManageableWorkspaceMembers(
                        preferences.getSupabaseWorkspaceId()
                    )
                    _managedWorkspaceMembers.value = refreshedMembers
                    if (ownerDevice) syncManagedMembersIntoOwnerSlots(refreshedMembers)
                }
                _userMessage.emit("تم حفظ صلاحيات المستخدم الفرعي بنجاح")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val message = formatCloudSyncFailure(error)
                _lastSyncError.value = message
                _userMessage.emit("تعذر حفظ صلاحيات المستخدم الفرعي: $message")
            }
        }
    }

    fun updateSubDevicePermissions(
        slotId: String,
        canAddItems: Boolean,
        canInward: Boolean,
        canDisburse: Boolean,
        canEditDelete: Boolean,
        canBackup: Boolean = false,
        canViewAllWarehouses: Boolean = false,
        warehousePermissions: List<WarehousePermission> = emptyList(),
        canEditInventory: Boolean = canEditDelete,
        canDeleteItem: Boolean = canEditDelete,
        canEditIssueVoucher: Boolean = canEditDelete,
        canDeleteIssueVoucher: Boolean = canEditDelete,
        canEditSupplyVoucher: Boolean = canEditDelete,
        canDeleteSupplyVoucher: Boolean = canEditDelete,
        canEditCatalogItems: Boolean = false,
        canManageUnitsAndCategories: Boolean = false,
        canImportItemUnits: Boolean = false,
        requireInternetForModifications: Boolean = false
    ) {
        viewModelScope.launch {
            if (!_isCloudConnected.value) {
                _userMessage.emit("لا يمكن تعديل صلاحيات الجهاز الفرعي دون اتصال بالإنترنت. اتصل بالإنترنت ثم حاول مجدداً.")
                return@launch
            }
            linkedSubDevicePermissionMutex.withLock {
            val current = preferences.getLinkedSubDevicesSnapshot().toMutableList()
            val knownWarehouses = repository.allWarehouses.first()
            val currentPermissions = devicePermissions.value
            val canGrantItemImport = isMainDevice.value || currentPermissions.isMainDevice ||
                currentPermissions.canImportItemUnits
            val safeWarehousePermissions = warehousePermissions.map { grant ->
                val isPersonnelWarehouse = knownWarehouses.firstOrNull { it.id == grant.warehouseId }
                    ?.name?.trim()?.equals(PERSONNEL_WAREHOUSE_NAME, ignoreCase = true) == true
                grant.copy(
                    canTransfer = false,
                    canEdit = canEditDelete,
                    requireInternetForModifications = requireInternetForModifications,
                    canRestoreExcludedItems = grant.canRestoreExcludedItems && !isPersonnelWarehouse,
                    canDeleteExcludedItems = grant.canDeleteExcludedItems && !isPersonnelWarehouse,
                    canRestoreDeletedItems = grant.canRestoreDeletedItems && !isPersonnelWarehouse,
                    canDeleteDeletedItems = grant.canDeleteDeletedItems && !isPersonnelWarehouse,
                    canRestoreDeletedExcludedItems = grant.canRestoreDeletedExcludedItems && !isPersonnelWarehouse,
                    canDeleteDeletedExcludedItems = grant.canDeleteDeletedExcludedItems && !isPersonnelWarehouse
                )
            }
            val idx = current.indexOfFirst { it.id == slotId }
            if (idx >= 0) {
                val updated = current[idx].copy(
                    canAddItems = canAddItems,
                    canImportItemUnits = canImportItemUnits && canGrantItemImport,
                    // Supply and disbursement are granted per warehouse only.
                    canInward = false,
                    canDisburse = false,
                    canEditDelete = canEditDelete,
                    canEditInventory = canEditInventory,
                    canDeleteItem = canDeleteItem,
                    // Legacy global voucher flags remain disabled; per-warehouse grants are authoritative.
                    canEditIssueVoucher = false,
                    canDeleteIssueVoucher = false,
                    canEditSupplyVoucher = false,
                    canDeleteSupplyVoucher = false,
                    canEditCatalogItems = canEditCatalogItems,
                    canManageUnitsAndCategories = canManageUnitsAndCategories,
                    canBackup = canBackup,
                    canViewAllWarehouses = canViewAllWarehouses,
                    requireInternetForModifications = requireInternetForModifications,
                    warehousePermissions = safeWarehousePermissions,
                    updatedAt = System.currentTimeMillis()
                )
                try {
                    if (slotId.matches(Regex("^[0-9a-fA-F-]{36}$"))) {
                        persistSubDeviceWarehousePermissions(slotId, updated.toPermissions())
                    } else {
                        cloudSyncEngine.updatePermissions(slotId, updated.toPermissions())
                    }
                } catch (error: Exception) {
                    val message = formatCloudSyncFailure(error)
                    _lastSyncError.value = message
                    _userMessage.emit("تعذر حفظ صلاحيات ${updated.deviceName} سحابياً؛ لم يتم اعتماد التغيير: $message")
                    return@withLock
                }
                current[idx] = updated
                preferences.saveLinkedSubDevices(current)
                preferences.incrementSyncRevision()
                _lastSyncError.value = null
                _userMessage.emit("تم تحديث صلاحيات ${updated.deviceName} ومزامنتها سحابياً")
                refreshManagedWorkspaceMembers()
            }
            }
        }
    }

    fun kickSubDevice(slotId: String) {
        viewModelScope.launch {
            val current = preferences.getLinkedSubDevicesSnapshot().toMutableList()
            val idx = current.indexOfFirst { it.id == slotId }
            if (idx < 0) return@launch

            val target = current[idx]
            val workspaceId = preferences.getSupabaseWorkspaceId()
            if (workspaceId.isBlank()) {
                _lastSyncError.value = "هوية مساحة العمل السحابية غير موجودة"
                _userMessage.emit("لم يتم إلغاء موافقة ${target.deviceName}: ${_lastSyncError.value}")
                return@launch
            }

            // Revoke the member and all installations atomically on Supabase.
            // Do not mark the local card as kicked until the owner-only RPC succeeds.
            try {
                cloudOperationRepository.revokeWorkspaceMember(workspaceId, slotId)
            } catch (error: Exception) {
                _lastSyncError.value = error.localizedMessage ?: "تعذر إلغاء عضوية الجهاز في الخدمة السحابية"
                _userMessage.emit("لم يتم تأكيد إلغاء الموافقة على (${target.deviceName}): ${_lastSyncError.value}")
                return@launch
            }

            current[idx] = target.copy(
                isKicked = true,
                sessionToken = UUID.randomUUID().toString(),
                updatedAt = System.currentTimeMillis()
            )
            preferences.saveLinkedSubDevices(current)
            preferences.incrementSyncRevision()
            repository.recordOperation(OperationAuditLog(
                actorName = userName.value.ifBlank { "المسؤول" },
                deviceName = "الجهاز الرئيسي",
                operationType = "KICK_DEVICE",
                title = "إلغاء موافقة جهاز فرعي",
                details = "تم إلغاء اعتماد ${target.deviceName} وإبطال جميع أجهزته في الخدمة السحابية مع الاحتفاظ بسجلاته لإعادة الربط"
            ))
            notificationManager.notifyOperation(
                "إلغاء موافقة جهاز فرعي",
                "تم إلغاء اعتماد ${target.deviceName} وإبطال أجهزته",
                false
            )
            _lastSyncError.value = null
            _userMessage.emit(
                "تم إلغاء اعتماد ${target.deviceName} سحابياً. عند اتصاله سيُوقف وصوله وتُمسح بيانات مساحة العمل من جهازه، مع الاحتفاظ بسجلاته وصلاحياته السابقة لدى الجهاز الرئيسي. لا يعود إلا بطلب انضمام جديد وموافقتك."
            )
        }
    }

    fun reactivateSubDevice(slotId: String) {
        viewModelScope.launch {
            val target = preferences.getLinkedSubDevicesSnapshot().firstOrNull { it.id == slotId }
                ?: return@launch
            // Never bypass owner approval by toggling a local/Firebase flag. The
            // kicked account must submit a new Supabase join request for approval.
            refreshMainServerInfo()
            _userMessage.emit(
                "لإعادة ربط ${target.deviceName}، افتح التطبيق على الجهاز الفرعي وسجّل الدخول بالحساب نفسه ثم أرسل طلب انضمام جديد. سيظهر الطلب هنا للموافقة، وستُستعاد صلاحياته السابقة."
            )
        }
    }

    fun removeSubDeviceSlot(slotId: String) {
        viewModelScope.launch {
            val current = preferences.getLinkedSubDevicesSnapshot().toMutableList()
            val removed = current.firstOrNull { it.id == slotId }
            if (removed != null) {
                runCatchingCancellable { cloudSyncEngine.removeDeviceSlot(slotId) }
                    .onFailure { _lastSyncError.value = it.localizedMessage ?: "تعذر إلغاء العضوية السحابية" }
                current.removeAll { it.id == slotId }
                preferences.saveLinkedSubDevices(current)
                preferences.incrementSyncRevision()
                _userMessage.emit("تم إلغاء ارتباط الجهاز (${removed.deviceName}) في السحابة")
            }
        }
    }

    /**
     * Removes a linked-device card only after server-side access has been revoked.
     * The revoked server record is retained to prevent an old installation from
     * regaining access when its local device card is deleted.
     */
    fun deleteSubDeviceSlot(slotId: String) {
        if (!isMainDevice.value) {
            viewModelScope.launch { _userMessage.emit("حذف الأجهزة المرتبطة متاح للمستخدم الرئيسي فقط") }
            return
        }
        viewModelScope.launch {
            val current = preferences.getLinkedSubDevicesSnapshot().toMutableList()
            val target = current.firstOrNull { it.id == slotId } ?: return@launch

            if (!target.isKicked) {
                val workspaceId = preferences.getSupabaseWorkspaceId()
                if (workspaceId.isBlank()) {
                    _lastSyncError.value = "هوية مساحة العمل السحابية غير موجودة"
                    _userMessage.emit("تعذر حذف ${target.deviceName}: ${_lastSyncError.value}")
                    return@launch
                }
                try {
                    cloudOperationRepository.revokeWorkspaceMember(workspaceId, slotId)
                } catch (error: Exception) {
                    _lastSyncError.value = error.localizedMessage ?: "تعذر إيقاف الجهاز في الخدمة السحابية"
                    _userMessage.emit("لم يتم حذف ${target.deviceName}: ${_lastSyncError.value}")
                    return@launch
                }
            }

            current.removeAll { it.id == slotId }
            preferences.saveLinkedSubDevices(current)
            preferences.incrementSyncRevision()
            repository.recordOperation(OperationAuditLog(
                actorName = userName.value.ifBlank { "المسؤول" },
                deviceName = "الجهاز الرئيسي",
                operationType = "DELETE_DEVICE",
                title = "حذف جهاز مرتبط",
                details = "تمت إزالة بطاقة الجهاز ${target.deviceName} من قائمة الأجهزة بعد ضمان إيقاف عضويته السحابية"
            ))
            notificationManager.notifyOperation(
                "حذف جهاز مرتبط",
                "تم حذف ${target.deviceName} من قائمة الأجهزة",
                false
            )
            _lastSyncError.value = null
            _userMessage.emit("تم حذف ${target.deviceName} من قائمة الأجهزة وإيقاف وصوله السحابي")
        }
    }

    fun pairWithMainDevice(
        hostAddress: String,
        workspaceCodeInput: String,
        passwordInput: String
    ) {
        viewModelScope.launch {
            val lockedUntil = preferences.pairingLockedUntilFlow.first()
            val now = System.currentTimeMillis()
            if (lockedUntil > now) {
                val secs = ((lockedUntil - now) / 1000L).coerceAtLeast(1L)
                _pairingError.value = "تم قفل المحاولات مؤقتاً لمدة $secs ثانية بسبب تكرار المحاولات الخاطئة"
                return@launch
            }

            val cleanCode = workspaceCodeInput.trim().uppercase()
            val cleanPwd = passwordInput.trim()
            if (cleanCode.isBlank() || cleanPwd.isBlank()) {
                _pairingError.value = "أدخل رمز مساحة العمل وكلمة المرور الممنوحة من الجهاز الرئيسي"
                return@launch
            }

            _isPairingInProgress.value = true
            _pairingError.value = null
            try {
                val installId = preferences.getOrCreateInstallationId()
                val paired = cloudSyncEngine.joinWithInvite(cleanCode, cleanPwd, installId)
                preferences.resetPairingFailures()
                preferences.savePairedSubDevice(
                    hostUrl = "cloud://${paired.workspaceId}",
                    workspaceCode = paired.workspaceId,
                    deviceSlotId = paired.deviceSlotId,
                    deviceName = paired.deviceName,
                    sessionToken = "FIRESTORE",
                    permissions = paired.permissions,
                    appliedRevision = 1L
                )
                cloudSyncEngine.initializeNewSubDevice(paired.workspaceId)
                SupabaseSyncWorker.requestImmediate(getApplication())
                _lastSyncError.value = null
                _isCloudConnected.value = true
                _userMessage.emit("تم ربط الجهاز الفرعي (${paired.deviceName}) عبر الإنترنت ومزامنة بياناته")
            } catch (error: Exception) {
                _isCloudConnected.value = false
                val (attempts, lockTime) = preferences.recordPairingFailure()
                _pairingError.value = if (lockTime > 0L) {
                    "تم تجاوز 5 محاولات خاطئة. تم إيقاف المحاولات لمدة 60 ثانية."
                } else {
                    (error.localizedMessage ?: "تعذر إتمام الربط السحابي") + " (محاولة $attempts من 5)"
                }
                runCatching { preferences.markSubDeviceUnlinked() }
            } finally {
                _isPairingInProgress.value = false
            }
        }
    }

    fun deleteOperationLogs(
        ids: List<Long>,
        requiredAction: DeviceAction? = null,
        warehouseIds: Set<Long> = emptySet(),
        cloudOperationType: String? = null
    ) {
        if (ids.isEmpty()) return
        if (requiredAction != null) {
            runAuthorizedAction(
                action = requiredAction,
                warehouseIds = warehouseIds,
                deniedMessage = "لا تملك صلاحية حذف سجلات هذا التبويب في المخزن المحدد"
            ) {
                deleteOperationLogs(
                    ids = ids,
                    warehouseIds = warehouseIds,
                    cloudOperationType = requiredAction.name
                )
            }
            return
        }
        viewModelScope.launch {
            val selectedLogs = operationAuditLogs.value.filter { it.id in ids }.distinctBy { it.id }
            val actor = userName.value.ifBlank { if (isMainDevice.value) "المستخدم الرئيسي" else "مستخدم فرعي" }
            val actorDevice = if (isMainDevice.value) "الجهاز الرئيسي" else deviceName.value.ifBlank { "جهاز مرتبط" }
            val isOwnerDevice = isMainDevice.value || devicePermissions.value.isMainDevice
            val visibleWarehouseIds = if (isOwnerDevice) {
                warehouses.value.map { it.id }.toSet()
            } else {
                devicePermissions.value.warehousePermissions.filter { it.canView }.map { it.warehouseId }.toSet()
            }
            val matchingWarehouseIds = warehouses.value.filter { warehouse ->
                selectedLogs.any { log ->
                    log.details.contains(warehouse.name, ignoreCase = true) ||
                        log.title.contains(warehouse.name, ignoreCase = true)
                }
            }.map { it.id }.toSet()
            val grantEligibleWarehouseIds = if (isOwnerDevice) {
                visibleWarehouseIds
            } else {
                devicePermissions.value.warehousePermissions.filter { grant ->
                    grant.canView && when (cloudOperationType) {
                        "DELETE_DELETED_ROWS" -> grant.canDeleteDeletedItems
                        "DELETE_DELETED_EXCLUDED_ROWS" -> false
                        "DELETE_EXCLUDED_ITEMS" -> grant.canDeleteExcludedItems
                        else -> true
                    }
                }.map { it.warehouseId }.toSet()
            }
            val requestedScopes = (warehouseIds + matchingWarehouseIds).intersect(grantEligibleWarehouseIds)
            val eventWarehouseIds = requestedScopes.ifEmpty { grantEligibleWarehouseIds }

            var deletionQueued = false
            if (selectedLogs.isNotEmpty() && eventWarehouseIds.isNotEmpty()) {
                runCatchingCancellable {
                    app.supabaseSyncEngine.enqueueAuditLogDeletion(
                        operationType = cloudOperationType ?: "DELETE_OPERATION_LOGS",
                        warehouseIds = eventWarehouseIds,
                        logs = selectedLogs,
                        title = "حذف سجلات العمليات",
                        details = "تم حذف ${selectedLogs.size} سجل من سجل العمليات، ومزامنة الحذف مع الأجهزة المرتبطة",
                        actorName = actor,
                        deviceName = actorDevice
                    )
                }.onSuccess {
                    deletionQueued = true
                }.onFailure { error ->
                    _lastSyncError.value =
                        "حُذفت السجلات محلياً، لكن تعذر وضع حذفها المشترك في طابور المزامنة: ${formatCloudSyncFailure(error)}"
                }
            } else if (selectedLogs.isNotEmpty()) {
                _lastSyncError.value = "لم يمكن تحديد مخزن مصرح به لمزامنة حذف السجلات؛ بقي الحذف محلياً فقط."
            }

            repository.deleteOperationLogs(ids)
            if (deletionQueued) {
                repository.recordOperation(
                    OperationAuditLog(
                        actorName = actor,
                        deviceName = actorDevice,
                        operationType = cloudOperationType ?: "DELETE_OPERATION_LOGS",
                        title = "حذف سجلات العمليات",
                        details = "تم حذف ${selectedLogs.size} سجل من سجل العمليات ومزامنة الحذف مع الأجهزة المرتبطة"
                    )
                )
                SupabaseSyncWorker.requestImmediate(getApplication())
                viewModelScope.launch {
                    runCatchingCancellable { app.supabaseSyncEngine.syncOnce() }
                        .onSuccess { _lastSyncError.value = null }
                        .onFailure { error ->
                            _lastSyncError.value =
                                "حُفظ حذف السجلات في طابور المزامنة وسيصل إلى الأجهزة عند عودة الاتصال: ${formatCloudSyncFailure(error)}"
                        }
                }
            }

            _userMessage.emit(
                if (deletionQueued) "تم حذف ${ids.size} سجل ومزامنة الحذف مع الجهاز الرئيسي والأجهزة المرتبطة"
                else "تم حذف ${ids.size} سجل محلياً"
            )
        }
    }

    fun syncNow() {
        val indicatorToken = beginSyncIndicator(
            "استغرقت المزامنة أكثر من 10 ثوانٍ؛ أخفينا مؤشر التحميل. تحقق من اتصال الإنترنت وDNS ثم أعد المحاولة عند الحاجة."
        )
        viewModelScope.launch {
            try {
                val result = app.supabaseSyncEngine.syncOnce()
                _lastSyncError.value = null
                _isCloudConnected.value = true
                preferences.updateLastSync(preferences.lastAppliedRevisionFlow.first() + 1L)
                _userMessage.emit("اكتملت مزامنة العمليات عبر الخدمة السحابية: رفع ${result.uploaded} واستلام ${result.downloaded} عملية")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _isCloudConnected.value = verifyCloudReachability()
                _lastSyncError.value = formatCloudSyncFailure(error)
                _userMessage.emit(_lastSyncError.value ?: "تعذرت المزامنة")
            } finally {
                endSyncIndicator(indicatorToken)
            }
        }
    }

    /**
     * Request ownership transfer for this authenticated sub-user. Server-side checks
     * remain authoritative; local permissions are checked only to provide early UX feedback.
     */
    fun transferMainOwnership() {
        if (_isOwnershipTransferBusy.value) return
        _isOwnershipTransferBusy.value = true
        _lastSyncError.value = null
        viewModelScope.launch(Dispatchers.IO) {
            var ownershipTransferred = false
            try {
                SupabaseAuthClient.awaitInitialization()
                val userId = SupabaseAuthClient.currentUserIdOrNull()
                    ?: throw IllegalStateException("سجّل الدخول بحساب Google أولاً")
                val workspaceId = preferences.getSupabaseWorkspaceId()
                val deviceId = preferences.getSupabaseDeviceId()
                check(workspaceId.isNotBlank() && deviceId.isNotBlank()) {
                    "هوية مساحة العمل أو الجهاز غير مكتملة"
                }
                check(preferences.deviceRoleFlow.first() == DeviceRole.SUB) {
                    "نقل الملكية متاح للمستخدم الفرعي المصرح له فقط"
                }
                check(devicePermissions.value.warehousePermissions.any {
                    it.canView && it.canTransferMainOwnership
                }) {
                    "لم يمنحك المستخدم الرئيسي صلاحية نقل ملكية الحساب الرئيسي"
                }

                val result = cloudOperationRepository.transferWorkspaceOwnership(workspaceId, deviceId)
                val newOwnerId = result["new_owner_user_id"]?.toString()?.trim('"').orEmpty()
                check(newOwnerId == userId) {
                    "لم يؤكد الخادم انتقال ملكية مساحة العمل إلى هذا الحساب"
                }
                ownershipTransferred = true

                // Preserve the Supabase workspace and exact registered device identity.
                // Only the local role/session marker changes to the main-device role.
                preferences.clearSubPairingAndSwitchToMain()
                val syncResult = runCatchingCancellable { cloudSyncEngine.syncOnce() }
                syncResult.onFailure { error ->
                    _lastSyncError.value = "تم نقل الملكية بنجاح، لكن تعذرت مزامنة بيانات الجهاز الآن: ${formatCloudSyncFailure(error)}"
                }
                SupabaseSyncWorker.requestImmediate(getApplication())
                _isCloudConnected.value = syncResult.isSuccess
                _userMessage.emit(
                    if (syncResult.isSuccess) {
                        "تم نقل ملكية الحساب الرئيسي إليك بنجاح. أصبح هذا الجهاز رئيسياً والجهاز السابق فرعياً."
                    } else {
                        "تم نقل ملكية الحساب الرئيسي إليك بنجاح. ستُستكمل المزامنة عند عودة الاتصال."
                    }
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val message = error.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: error.javaClass.simpleName
                _lastSyncError.value = if (ownershipTransferred) {
                    "تم نقل الملكية، لكن لم يكتمل إعداد الجهاز الرئيسي: $message"
                } else {
                    "تعذر نقل ملكية الحساب الرئيسي: $message"
                }
                _userMessage.emit(_lastSyncError.value ?: "تعذر نقل الملكية")
            } finally {
                _isOwnershipTransferBusy.value = false
            }
        }
    }

    /**
     * Foreground reconciliation complements Realtime. It stops when the app leaves
     * the foreground and reuses the authenticated, idempotent outbox/receipt sync.
     */
    private suspend fun verifyCloudReachability(): Boolean {
        if (!hasValidatedInternetConnection()) {
            synchronized(connectivitySyncLock) {
                lastCloudReachabilityProbeAt = System.currentTimeMillis()
                lastCloudReachabilityProbeResult = false
            }
            return false
        }
        val now = System.currentTimeMillis()
        val cached: Boolean? = synchronized(connectivitySyncLock) {
            if (lastCloudReachabilityProbeAt > 0L && now - lastCloudReachabilityProbeAt < 10_000L) lastCloudReachabilityProbeResult
            else { lastCloudReachabilityProbeAt = now; null }
        }
        if (cached != null) return cached
        val reachable = try {
            SupabaseAuthClient.awaitInitialization()
            if (SupabaseAuthClient.currentUserIdOrNull().isNullOrBlank() ||
                preferences.getSupabaseWorkspaceId().isBlank() ||
                preferences.getSupabaseDeviceId().isBlank()
            ) false else {
                app.supabaseSyncEngine.heartbeatNow("FOREGROUND")
                true
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        synchronized(connectivitySyncLock) { lastCloudReachabilityProbeResult = reachable }
        return reachable
    }

    fun setForegroundCollaborationSyncEnabled(enabled: Boolean) {
        if (!enabled) {
            foregroundCollaborationSyncJob?.cancel()
            foregroundCollaborationSyncJob = null
            return
        }
        if (foregroundCollaborationSyncJob?.isActive == true) return

        foregroundCollaborationSyncJob = viewModelScope.launch(Dispatchers.IO) {
            awaitLocalDatabaseStartupReadiness()
            runCatchingCancellable { SupabaseAuthClient.awaitInitialization() }
            var nextSyncAt = System.currentTimeMillis()
            while (isActive) {
                val waitUntilNextSync = (nextSyncAt - System.currentTimeMillis()).coerceAtLeast(0L)
                if (waitUntilNextSync > 0L) delay(waitUntilNextSync)
                // Keep a three-second start-to-start cadence without overlapping sync batches.
                nextSyncAt = System.currentTimeMillis() + 3_000L
                val userId = SupabaseAuthClient.currentUserIdOrNull()
                val workspaceId = preferences.getSupabaseWorkspaceId()
                val deviceId = preferences.getSupabaseDeviceId()
                if (
                    preferences.hasCompletedLocalDatabaseStartupPreparation() &&
                    !userId.isNullOrBlank() &&
                    workspaceId.isNotBlank() &&
                    deviceId.isNotBlank()
                ) {
                    try {
                        app.supabaseSyncEngine.syncOnce()
                        _lastSyncError.value = null
                        _isCloudConnected.value = true
                        preferences.updateLastSync(preferences.lastAppliedRevisionFlow.first() + 1L)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        _isCloudConnected.value = verifyCloudReachability()
                        if (!isTransientCloudFailure(error)) {
                            _lastSyncError.value = formatCloudSyncFailure(error)
                        }
                    }
                }
            }
        }
    }

    /** Refresh remote records and permissions when the user navigates between screens. */
    fun syncOnNavigation() {
        viewModelScope.launch {
            awaitLocalDatabaseStartupReadiness()
            runCatchingCancellable { SupabaseAuthClient.awaitInitialization() }
            if (SupabaseAuthClient.currentUserIdOrNull().isNullOrBlank()) return@launch
            pullFromMainOnce(silent = true)
        }
    }

    

    private suspend fun pullFromMainOnce(silent: Boolean) = subSyncMutex.withLock {
        if (!preferences.hasCompletedLocalDatabaseStartupPreparation()) return@withLock
        val indicatorToken = if (!silent) beginSyncIndicator(
            "استغرقت المزامنة أكثر من 10 ثوانٍ؛ أخفينا مؤشر التحميل. تحقق من الإنترنت وDNS ثم أعد المحاولة."
        ) else null
        try {
            app.supabaseSyncEngine.syncOnce()
            _lastSyncError.value = null
            _isCloudConnected.value = true
            preferences.updateLastSync(preferences.lastAppliedRevisionFlow.first() + 1L)
            if (!silent) _userMessage.emit("تمت مزامنة العمليات والصلاحيات عبر الخدمة السحابية")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            _isCloudConnected.value = verifyCloudReachability()
            val message = error.localizedMessage ?: "تعذر الوصول إلى الخدمة السحابية"
            if (message.contains("DEVICE_REVOKED") || message.contains("إيقاف ارتباط") || message.contains("غير معتمد")) {
                handleSubDeviceKicked(message)
            } else {
                val arabicMessage = formatCloudSyncFailure(error)
                _lastSyncError.value = arabicMessage
                if (!silent) _userMessage.emit("تعذرت المزامنة السحابية: $arabicMessage")
            }
        } finally {
            indicatorToken?.let(::endSyncIndicator)
        }
    }

    private suspend fun handleSubDeviceKicked(reason: String) {
        // Keep the cloud coordinator and member listener alive while access is revoked.
        // The owner may reactivate this same UID; the next server-confirmed ACTIVE state
        // restores the session marker and permissions without asking the user to pair again.
        // Clear the previous workspace data immediately, but do not stop the retry loop.
        repository.clearAllUserData(preserveAuditLogs = false)
        preferences.markSubDeviceKicked()
        val arabicReason = when {
            reason.contains("DEVICE_REVOKED", ignoreCase = true) ->
                "ألغى المستخدم الرئيسي ارتباط هذا الجهاز."
            reason.contains("إيقاف ارتباط", ignoreCase = true) ->
                "أوقف المستخدم الرئيسي ارتباط هذا الجهاز."
            reason.contains("غير معتمد", ignoreCase = true) ->
                "لم يعد هذا الجهاز معتمداً من المستخدم الرئيسي."
            else -> "تم إيقاف ارتباط هذا الجهاز من قبل المستخدم الرئيسي."
        }
        _kickedAlertMessage.value = "${arabicReason}\nتم مسح البيانات المتزامنة من هذا الجهاز."
    }

    fun unlinkSubDevice() {
        viewModelScope.launch {
            val name = deviceName.value.ifBlank { "الجهاز الفرعي" }
            val unlinkLog = OperationAuditLog(
                actorName = userName.value.ifBlank { name },
                deviceName = name,
                operationType = "UNLINK",
                title = "فك ارتباط الجهاز الفرعي",
                details = "طلب المستخدم فك ارتباط هذا الجهاز من مساحة العمل السحابية"
            )
            runCatchingCancellable {
                repository.recordOperation(unlinkLog)
                cloudSyncEngine.syncOnce()
                cloudSyncEngine.unlinkCurrentDevice()
            }.onFailure { error ->
                _lastSyncError.value = error.localizedMessage
                    ?: "تعذر رفع البيانات أو تسجيل فك الارتباط. لم تُمسح البيانات المحلية."
                _userMessage.emit(_lastSyncError.value ?: "تعذر فك الارتباط")
                return@launch
            }
            subSyncJob?.cancel()
            subSyncJob = null
            cloudSyncEngine.stopRealtimeListeners()
            repository.clearAllUserData(preserveAuditLogs = false)
            preferences.markSubDeviceUnlinked()
            _lastSyncError.value = null
            _userMessage.emit("تم رفع التغييرات وتسجيل فك الارتباط، وبقي الحساب فرعياً لإعادة طلب الانضمام عند الحاجة")
        }
    }
    fun dismissKickedAlert() {
        // Dismissing the warning must not erase the retained SUB role/workspace identity.
        // Keeping them allows automatic recovery when the owner changes the same member
        // back to ACTIVE in Firestore.
        _kickedAlertMessage.value = null
    }

    private suspend fun queueGeneratedStockVoucher(
        voucherId: Long?,
        operationType: String,
        title: String,
        details: String,
        notifyOnRemote: Boolean = true
    ): Boolean {
        if (voucherId == null) return false
        return try {
            app.supabaseSyncEngine.enqueueVoucherUpsert(
                voucherId = voucherId,
                operationType = operationType,
                title = title,
                details = details,
                actorName = userName.value.ifBlank { "مستخدم التطبيق" },
                deviceName = if (isMainDevice.value) "الجهاز الرئيسي" else deviceName.value.ifBlank { "الجهاز الفرعي" },
                notifyOnRemote = notifyOnRemote
            )
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            _lastSyncError.value = "تم حفظ التعديل محلياً، لكن تعذر إرسال سند تعديل الرصيد للطرف الآخر: ${error.localizedMessage ?: error.javaClass.simpleName}"
            false
        }
    }

    /**
     * Single-flight foreground synchronization for local mutations.
     * Rapid edits are collected into one run; edits queued while a run is active
     * request one follow-up run instead of spawning an unbounded set of sync jobs.
     */
    private fun scheduleManagedWorkspacePermissionRefresh() {
        managedWorkspacePermissionRefreshJob?.cancel()
        managedWorkspacePermissionRefreshJob = viewModelScope.launch(Dispatchers.IO) {
            // Coalesce the DELETE + INSERT burst from one permissions save into one
            // owner-side refresh of all linked sub-user grant cards.
            delay(700L)
            if (isMainDevice.value) refreshManagedWorkspaceMembers()
        }
    }

    private fun scheduleQueuedCloudSync(coalesceDelayMs: Long = 400L) {
        SupabaseSyncWorker.requestImmediate(getApplication())
        synchronized(queuedCloudSyncLock) {
            queuedCloudSyncRequested = true
            if (queuedCloudSyncJob?.isActive == true) return
            queuedCloudSyncJob = viewModelScope.launch(Dispatchers.IO) {
                while (true) {
                    delay(coalesceDelayMs)
                    synchronized(queuedCloudSyncLock) {
                        // Every request up to this point has already persisted its outbox event.
                        // The sync about to start will read all of them in one batch.
                        queuedCloudSyncRequested = false
                    }
                    runCatchingCancellable { app.supabaseSyncEngine.syncOnce() }
                        .onSuccess {
                            _lastSyncError.value = null
                            _isCloudConnected.value = true
                        }
                        .onFailure { error ->
                            if (!isTransientCloudFailure(error)) {
                                _lastSyncError.value =
                                    "تم حفظ التغييرات محلياً ووضعها في طابور المزامنة: ${formatCloudSyncFailure(error)}"
                            }
                        }
                    val runAgain = synchronized(queuedCloudSyncLock) {
                        if (queuedCloudSyncRequested) {
                            true
                        } else {
                            queuedCloudSyncJob = null
                            false
                        }
                    }
                    if (!runAgain) break
                }
            }
        }
    }

    private fun notifyAndPropagate(
        action: DeviceAction? = null,
        notificationTitle: String,
        notificationDetails: String,
        warehouseIds: Set<Long> = emptySet(),
        targetItemIds: Set<Long> = emptySet(),
        targetVoucherIds: Set<Long> = emptySet(),
        supabaseOnly: Boolean = false,
        cloudAuditViaVoucherEvent: Boolean = false,
        includeSerialSubUnits: Boolean = false,
        deletedSerialSubUnitIds: Set<Long> = emptySet(),
        deletedSerialRecords: List<ItemUnitSerialRecord> = emptyList(),
        deletedPersonnelIds: Set<Long> = emptySet(),
        deletedPersonnelMainUnits: Map<Long, String> = emptyMap(),
        scopePersonnelMainUnits: Set<String> = emptySet(),
        deletedPersonnelOptionIds: Set<Long> = emptySet(),
        deletedBeneficiaryIds: Set<Long> = emptySet(),
        deletedSupplierIds: Set<Long> = emptySet(),
        deletedPartyIds: Set<Long> = emptySet(),
        deletedItemStatusIds: Set<Long> = emptySet(),
        deletedCategoryIds: Set<Long> = emptySet(),
        deletedUnitIds: Set<Long> = emptySet(),
        deletedSmallerUnitIds: Set<Long> = emptySet(),
        deletedWarehouseIds: Set<Long> = emptySet(),
        deletedWarehouseNames: Map<Long, String> = emptyMap(),
        deletedAdjustmentIds: Set<Long> = emptySet(),
        persistLocalAuditLog: Boolean = true,
        auditOperationTypeOverride: String? = null,
        auditDetailsOverride: String? = null,
        includeTargetItemNames: Boolean = true
    ) {
        val actorName = userName.value.ifBlank { "مستخدم التطبيق" }
        val actorDevice = if (isMainDevice.value) "الجهاز الرئيسي" else deviceName.value.ifBlank { "الجهاز الفرعي" }
        val itemNames = if (includeTargetItemNames) {
            targetItemIds.mapNotNull { itemId ->
                items.value.firstOrNull { it.id == itemId }?.name?.trim()?.takeIf { it.isNotBlank() }
            }.distinct()
        } else emptyList()
        val itemNamesText = itemNames.joinToString("، ")
        val resolvedNotificationTitle = if (itemNamesText.isNotBlank() && itemNames.none { notificationTitle.contains(it, ignoreCase = true) }) {
            "$notificationTitle: $itemNamesText"
        } else notificationTitle
        val resolvedNotificationDetails = if (itemNamesText.isNotBlank() && itemNames.none { notificationDetails.contains(it, ignoreCase = true) }) {
            "$notificationDetails • الأصناف: $itemNamesText"
        } else notificationDetails
        val propagationOperationType = if (deletedWarehouseIds.isNotEmpty()) "DELETE_WAREHOUSE"
        else action?.name ?: "GENERAL"
        notificationManager.notifyOperation(
            title = resolvedNotificationTitle,
            details = resolvedNotificationDetails,
            isRemoteSubDeviceAlert = false
        )
        // Global catalogue/unit/category changes are stored as shared entities. For a
        // secondary account, attach one viewable warehouse so the server can enforce
        // canManageUnitsAndCategories on the matching warehouse membership.
        val scopedWarehouses = when {
            isMainDevice.value -> warehouseIds.ifEmpty { warehouses.value.map { it.id }.toSet() }
            action in setOf(DeviceAction.ADD_OR_MANAGE_CATALOG, DeviceAction.EDIT_CATALOG_ITEMS, DeviceAction.EDIT_GENERAL_PUBLIC_DATA, DeviceAction.MANAGE_UNITS_AND_CATEGORIES, DeviceAction.DELETE_ITEM) ->
                devicePermissions.value.warehousePermissions.firstOrNull { it.canView }?.warehouseId?.let(::setOf).orEmpty()
            warehouseIds.isNotEmpty() -> warehouseIds
            else -> devicePermissions.value.warehousePermissions.firstOrNull { it.canView }?.warehouseId?.let(::setOf).orEmpty()
        }
        val eventWarehouseIds = warehouseIds.ifEmpty { scopedWarehouses }

        // Keep the whole local audit + cloud propagation flow busy so a repeated tap
        // cannot submit the same mutation while the durable event is being queued.
        val busyToken = beginBusyOperation(
            "استغرقت مزامنة التغيير أكثر من 10 ثوانٍ؛ أخفينا مؤشر الانتظار، وستستمر المزامنة عند توفر الاتصال. لا تكرر العملية قبل التحقق من سجل العمليات."
        )
        // Persist the local audit record first, then queue a durable cloud event.
        viewModelScope.launch {
            try {
            if (persistLocalAuditLog) {
                repository.recordOperation(
                    OperationAuditLog(
                        actorName = actorName,
                        deviceName = actorDevice,
                        operationType = auditOperationTypeOverride ?: action?.name ?: "GENERAL",
                        title = resolvedNotificationTitle,
                        details = resolvedNotificationDetails
                    )
                )
            }
            // Voucher data already travels in its own VOUCHER_UPSERT / VOUCHER_DELETE event.
            // All other mutations queue a scoped entity delta plus a shared audit event.
            if (!supabaseOnly) {
                runCatchingCancellable {
                    app.supabaseSyncEngine.enqueueEntitySnapshot(
                        operationType = propagationOperationType,
                        warehouseIds = eventWarehouseIds,
                        targetItemIds = targetItemIds,
                        targetVoucherIds = targetVoucherIds,
                        includeSerialSubUnits = includeSerialSubUnits,
                        deletedSerialSubUnitIds = deletedSerialSubUnitIds,
                        deletedSerialRecords = deletedSerialRecords,
                        deletedPersonnelIds = deletedPersonnelIds,
                        deletedPersonnelMainUnits = deletedPersonnelMainUnits,
                        deletedPersonnelOptionIds = deletedPersonnelOptionIds,
                        deletedBeneficiaryIds = deletedBeneficiaryIds,
                        deletedSupplierIds = deletedSupplierIds,
                        deletedPartyIds = deletedPartyIds,
                        deletedItemStatusIds = deletedItemStatusIds,
                        deletedCategoryIds = deletedCategoryIds,
                        deletedUnitIds = deletedUnitIds,
                        deletedSmallerUnitIds = deletedSmallerUnitIds,
                        deletedWarehouseIds = deletedWarehouseIds,
                        deletedWarehouseNames = deletedWarehouseNames,
                        deletedAdjustmentIds = deletedAdjustmentIds,
                        title = resolvedNotificationTitle,
                        details = resolvedNotificationDetails,
                        actorName = actorName,
                        deviceName = actorDevice
                    )
                }.onFailure { error ->
                    _lastSyncError.value = "تم حفظ التغيير محلياً، وتعذر إدراجه في مزامنة بيانات المخزون: ${error.localizedMessage}"
                }
                if (scopedWarehouses.isNotEmpty() && deletedWarehouseIds.isEmpty() && !cloudAuditViaVoucherEvent) {
                    runCatchingCancellable {
                        app.supabaseSyncEngine.enqueueAuditOperation(
                            operationType = auditOperationTypeOverride ?: propagationOperationType,
                            warehouseIds = scopedWarehouses,
                            title = resolvedNotificationTitle,
                            details = auditDetailsOverride ?: resolvedNotificationDetails,
                            actorName = actorName,
                            deviceName = actorDevice,
                            scopeItemIds = targetItemIds,
                             scopePersonnelMainUnits = scopePersonnelMainUnits
                        )
                    }.onFailure { error ->
                        _lastSyncError.value = "تم حفظ سجل العملية محلياً، وتعذر وضع إشعارها في طابور المزامنة السحابية: ${error.localizedMessage}"
                    }
                }
            }
            } finally {
                endBusyOperation(busyToken)
            }

            // Coalesce bursts of row edits into one foreground sync. The durable outbox
            // already contains the local changes and WorkManager covers offline/retry cases.
            scheduleQueuedCloudSync()
        }
    }

    private fun propagateDataChange(
        action: DeviceAction? = null,
        operationTitle: String = "",
        operationDetails: String = "",
        warehouseIds: Set<Long> = emptySet(),
        targetItemIds: Set<Long> = emptySet(),
        targetVoucherIds: Set<Long> = emptySet()
    ) {
        // Room remains the local source of truth; Supabase carries collaboration sync.
        scheduleQueuedCloudSync()
    }

    // The personnel warehouse is a reserved workspace module, created only by the owner.
    fun ensurePersonnelWarehouse() {
        if (!isMainDevice.value) return
        viewModelScope.launch {
            awaitLocalDatabaseStartupReadiness()
            personnelWarehouseMutex.withLock {
                try {
                    if (!isMainDevice.value) return@withLock
                    val alreadyExists = repository.allWarehouses.first().any {
                        it.name.trim().equals(PERSONNEL_WAREHOUSE_NAME, ignoreCase = true)
                    }
                    val warehouseId = repository.ensurePersonnelWarehouse()
                    // Older workspaces may already have the local personnel warehouse while
                    // its cloud warehouse mapping was never published. In that case a newly
                    // granted sub-device can never resolve the warehouse ID and the card stays
                    // hidden even though its permission row exists. Repair only the missing map.
                    val workspaceId = preferences.getSupabaseWorkspaceId()
                    val hasCloudMapping = if (workspaceId.isBlank()) null else runCatching {
                        cloudOperationRepository.getMyWorkspaceWarehouseMap(workspaceId)
                            .any { it.localId == warehouseId }
                    }.getOrNull()
                    if (!alreadyExists || hasCloudMapping == false) {
                        notifyAndPropagate(
                            action = DeviceAction.ADD_OR_MANAGE_CATALOG,
                            notificationTitle = if (alreadyExists) "استكمال ربط مخزن البشرية" else "إنشاء مخزن البشرية",
                            notificationDetails = if (alreadyExists) {
                                "تم استكمال ربط مخزن البشرية بمساحة العمل السحابية ليظهر للأجهزة المصرح لها"
                            } else {
                                "تم إنشاء مخزن البشرية المخصص لإدارة سجلات الأفراد"
                            },
                            warehouseIds = setOf(warehouseId)
                        )
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    _userMessage.emit(error.localizedMessage ?: "تعذر إنشاء مخزن البشرية")
                }
            }
        }
    }

    // 1. Warehouse Operations
    fun saveWarehouse(warehouse: Warehouse, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            if (warehouse.name.trim().equals(PERSONNEL_WAREHOUSE_NAME, ignoreCase = true)) {
                _userMessage.emit("اسم «$PERSONNEL_WAREHOUSE_NAME» محجوز للمخزن التلقائي ولا يمكن إنشاءه أو تعديله يدوياً")
                return@launch
            }
            if (warehouse.id == 0L) {
                val newWarehouseId = repository.insertWarehouse(warehouse)
                _userMessage.emit("تمت إضافة المخزن بنجاح")
                notifyAndPropagate(
                    action = DeviceAction.ADD_OR_MANAGE_CATALOG,
                    notificationTitle = "إضافة مخزن جديد",
                    notificationDetails = "تم إضافة المخزن (${warehouse.name}) — أمين المخزن: ${warehouse.managerName}",
                    warehouseIds = setOf(newWarehouseId)
                )
            } else {
                runAuthorizedAction(
                    action = DeviceAction.EDIT_OR_DELETE,
                    warehouseIds = setOf(warehouse.id),
                    deniedMessage = "لا تملك صلاحية تعديل هذا المخزن"
                ) {
                    repository.updateWarehouse(warehouse)
                    _userMessage.emit("تم تحديث بيانات المخزن بنجاح")
                    notifyAndPropagate(
                        action = DeviceAction.EDIT_OR_DELETE,
                        notificationTitle = "تعديل بيانات مخزن",
                        notificationDetails = "تم تحديث بيانات المخزن (${warehouse.name})",
                        warehouseIds = setOf(warehouse.id)
                    )
                    onDone()
                }
                return@launch
            }
            onDone()
        }
    }

    suspend fun checkWarehouseHasStock(warehouseId: Long): Boolean {
        return repository.warehouseHasStock(warehouseId)
    }

    fun deleteWarehouse(warehouse: Warehouse) {
        if (warehouse.name.trim().equals(PERSONNEL_WAREHOUSE_NAME, ignoreCase = true)) {
            viewModelScope.launch { _userMessage.emit("لا يمكن حذف مخزن البشرية؛ فهو جزء أساسي من مساحة العمل") }
            return
        }
        runAuthorizedAction(
            action = DeviceAction.DELETE_WAREHOUSE,
            warehouseIds = setOf(warehouse.id),
            deniedMessage = "لا تملك صلاحية حذف هذا المخزن"
        ) {
            repository.deleteWarehouse(warehouse)
            if (isMainDevice.value) {
                val deletedAt = System.currentTimeMillis()
                val slots = preferences.getLinkedSubDevicesSnapshot()
                preferences.saveLinkedSubDevices(
                    slots.map { slot ->
                        slot.copy(
                            warehousePermissions = slot.warehousePermissions
                                .filterNot { it.warehouseId == warehouse.id },
                            updatedAt = deletedAt
                        )
                    }
                )
            }
            _userMessage.emit("تم حذف المخزن محلياً، وسيُحذف نهائياً من الخدمة السحابية وتُزال صلاحياته عند اكتمال المزامنة")
            notifyAndPropagate(
                action = DeviceAction.DELETE_WAREHOUSE,
                notificationTitle = "حذف مخزن",
                notificationDetails = "تم حذف المخزن (${warehouse.name}) نهائياً من مساحة العمل",
                warehouseIds = setOf(warehouse.id),
                deletedWarehouseIds = setOf(warehouse.id),
                deletedWarehouseNames = mapOf(warehouse.id to warehouse.name)
            )
        }
    }

    fun addItemDirectlyToWarehouse(
        warehouseId: Long,
        itemId: Long,
        quantity: Double,
        minStockAlert: Double,
        onDone: () -> Unit
    ) {
        runAuthorizedAction(
            action = DeviceAction.ADD_ITEM_TO_WAREHOUSE,
            warehouseIds = setOf(warehouseId),
            deniedMessage = "لا تملك صلاحية إضافة أصناف إلى هذا المخزن"
        ) {
            val warehouseName = warehouses.value.find { it.id == warehouseId }?.name ?: "مخزن"
            val itemName = items.value.find { it.id == itemId }?.name ?: "صنف رقم $itemId"
            val restoredStock = repository.restoreRemovedWarehouseItem(warehouseId, itemId)
            val actor = userName.value.ifBlank { "مستخدم التطبيق" }
            val actorDevice = if (isMainDevice.value) "الجهاز الرئيسي" else deviceName.value.ifBlank { "الجهاز الفرعي" }
            val restoredWithoutStock = restoredStock != null && restoredStock <= 0.0001
            val initialStockVoucherId = when {
                restoredStock == null -> repository.addItemDirectlyToWarehouse(
                    warehouseId = warehouseId,
                    itemId = itemId,
                    quantity = quantity,
                    customMinStock = minStockAlert,
                    actorName = actor,
                    actorDeviceName = actorDevice
                )
                restoredWithoutStock && quantity > 0.0001 -> repository.adjustWarehouseStock(
                    warehouseId = warehouseId,
                    itemId = itemId,
                    newQuantity = quantity,
                    reasonNote = "توريد صنف أُعيد إلى المخزن بعد الحذف",
                    actorName = actor,
                    actorDeviceName = actorDevice,
                    voucherSupplierName = "توريد إلى المخزن"
                )
                restoredStock != null -> repository.adjustWarehouseStock(
                    warehouseId = warehouseId,
                    itemId = itemId,
                    newQuantity = restoredStock,
                    reasonNote = "إعادة إظهار صف الصنف في المخزن",
                    actorName = actor,
                    actorDeviceName = actorDevice,
                    voucherSupplierName = "توريد إلى المخزن"
                )
                else -> null
            }
            // Keep serial rows in sync for both first-time additions and repeat additions.
            // Missing units are created with empty notes and fresh identities; existing
            // unit identities and their metadata remain untouched.
            val addedItem = items.value.firstOrNull { it.id == itemId }
            if (addedItem != null && !addedItem.category.contains("ذخائر")) {
                val currentStock = repository.getWarehouseItemStockQty(warehouseId, itemId)
                ensureSerialUnitsForStock(
                    warehouseId = warehouseId,
                    itemId = itemId,
                    expectedCount = currentStock.toInt().coerceAtLeast(1)
                )
            }
            val wasRestored = restoredStock != null
            val eventDetails = when {
                restoredWithoutStock && quantity > 0.0001 ->
                    "تمت إعادة إضافة ($itemName) إلى ($warehouseName) برصيد جديد قدره ${quantity.toInt()} دون استعادة بيانات الوحدات المحذوفة"
                wasRestored ->
                    "تمت إعادة إظهار ($itemName) في ($warehouseName) مع الاحتفاظ بالرصيد السابق (${restoredStock!!.toInt()}) وبياناته المحفوظة"
                else ->
                    "تم إضافة ($itemName) إلى ($warehouseName) بكمية ${quantity.toInt()}"
            }
            val voucherEventQueued = queueGeneratedStockVoucher(
                voucherId = initialStockVoucherId,
                operationType = "ADD_ITEM_TO_WAREHOUSE",
                title = if (wasRestored) "استعادة صنف إلى مخزن: $itemName" else "إضافة صنف لمخزن: $itemName",
                details = eventDetails
            )
            _userMessage.emit(
                if (wasRestored) "تمت إعادة الصنف إلى جدول المخزن مع رصيده وبياناته السابقة"
                else "تمت إضافة الصنف داخل المخزن بنجاح"
            )
            notifyAndPropagate(
                action = DeviceAction.ADD_ITEM_TO_WAREHOUSE,
                cloudAuditViaVoucherEvent = voucherEventQueued,
                notificationTitle = if (wasRestored) "استعادة الصنف: $itemName إلى المخزن" else "إضافة الصنف: $itemName إلى مخزن",
                notificationDetails = eventDetails,
                warehouseIds = setOf(warehouseId),
                targetItemIds = setOf(itemId)
            )
            onDone()
        }
    }

    fun removeItemFromWarehouse(
        warehouseId: Long,
        itemId: Long,
        onDone: () -> Unit = {}
    ) {
        runAuthorizedAction(
            action = DeviceAction.REMOVE_ITEM_FROM_WAREHOUSE,
            warehouseIds = setOf(warehouseId),
            deniedMessage = "لا تملك صلاحية حذف الأصناف من هذا المخزن"
        ) {
            val warehouseName = warehouses.value.find { it.id == warehouseId }?.name ?: "مخزن"
            val itemName = items.value.find { it.id == itemId }?.name ?: "صنف رقم $itemId"
            repository.removeItemFromWarehouse(
                warehouseId = warehouseId,
                itemId = itemId,
                actorName = userName.value.ifBlank { "مستخدم التطبيق" },
                actorDeviceName = if (isMainDevice.value) "الجهاز الرئيسي" else deviceName.value.ifBlank { "الجهاز الفرعي" }
            )
            val details = "تم حذف صف ($itemName) من جدول ($warehouseName) مع الاحتفاظ بالرصيد والوحدات التسلسلية وجميع البيانات؛ الاستعادة ستعيد إظهار الصف دون تغيير الرصيد."
            val archiveDetails = buildDeletedSerialArchiveDetails(
                archiveType = "DELETED_WAREHOUSE_ITEM_ROW",
                targetSection = "ACTIVE",
                restoreQuantity = 0.0,
                message = details,
                records = emptyList(),
                warehouseIdOverride = warehouseId,
                itemIdOverride = itemId
            )
            repository.recordOperation(
                OperationAuditLog(
                    actorName = userName.value.ifBlank { "مستخدم التطبيق" },
                    deviceName = if (isMainDevice.value) "الجهاز الرئيسي" else deviceName.value.ifBlank { "الجهاز الفرعي" },
                    operationType = "DELETED_WAREHOUSE_ITEM_ROW",
                    title = "حذف صف من جدول المخزن: $itemName",
                    details = archiveDetails
                )
            )
            _userMessage.emit("تم حذف الصف من جدول هذا المخزن مع الاحتفاظ بالرصيد والبيانات")
            notifyAndPropagate(
                action = DeviceAction.REMOVE_ITEM_FROM_WAREHOUSE,
                cloudAuditViaVoucherEvent = false,
                notificationTitle = "حذف صف من جدول المخزن: $itemName",
                notificationDetails = details,
                warehouseIds = setOf(warehouseId),
                targetItemIds = setOf(itemId),
                persistLocalAuditLog = false,
                auditOperationTypeOverride = "DELETED_WAREHOUSE_ITEM_ROW",
                auditDetailsOverride = archiveDetails
            )
            onDone()
        }
    }

    fun permanentlyDeleteItemFromWarehouse(
        warehouseId: Long,
        itemId: Long,
        onDone: () -> Unit = {},
        relatedDeletedItemNames: List<String> = emptyList(),
        operationContext: String = ""
    ) {
        runAuthorizedAction(
            action = DeviceAction.REMOVE_ITEM_FROM_WAREHOUSE,
            warehouseIds = setOf(warehouseId),
            deniedMessage = "لا تملك صلاحية الحذف النهائي للأصناف من هذا المخزن"
        ) {
            val actor = userName.value.ifBlank { "مستخدم التطبيق" }
            val actorDevice = if (isMainDevice.value) "الجهاز الرئيسي" else deviceName.value.ifBlank { "جهاز فرعي" }
            val item = items.value.firstOrNull { it.id == itemId }
            val itemName = item?.name?.takeIf { it.isNotBlank() } ?: "صنف"
            val itemNames = (relatedDeletedItemNames + itemName)
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
            val warehouseName = warehouses.value.firstOrNull { it.id == warehouseId }?.name ?: "المخزن"
            val result = app.supabaseSyncEngine.withLocalSerialMutation {
                repository.permanentlyDeleteItemFromWarehouse(
                    warehouseId = warehouseId,
                    itemId = itemId,
                    actorName = actor,
                    actorDeviceName = actorDevice,
                    relatedDeletedItemNames = itemNames,
                    deletionBatchId = operationContext
                )
            }
            val namesSummary = itemNames.joinToString("، ")
            val details = "تم حذف $itemName نهائياً من ($warehouseName). " +
                "الكمية المحذوفة: ${result.deletedQuantity.toInt()} ${item?.unit ?: "حبة"}، " +
                "والكمية المتبقية بعد الحذف: ${result.remainingQuantity.toInt()}. " +
                if (itemNames.size > 1) "الأصناف المحددة في عملية الحذف: $namesSummary." else ""
            if (result.adjustmentVoucherId != null) {
                queueGeneratedStockVoucher(
                    voucherId = result.adjustmentVoucherId,
                    operationType = "REMOVE_ITEM_FROM_WAREHOUSE",
                    title = "حذف صنف من المخزن: $namesSummary",
                    details = details,
                    notifyOnRemote = false
                )
            }
            // Keep only the item names and balance movement in the audit record.
            // Serial numbers, statuses, notes and receiver metadata are not archived.
            val auditDetails = JSONObject()
                .put("kind", "WAREHOUSE_ITEM_DELETION")
                .put("warehouseId", warehouseId)
                .put("warehouseName", warehouseName)
                .put("itemId", itemId)
                .put("itemName", itemName)
                .put("category", item?.category.orEmpty())
                .put("deletedQuantity", result.deletedQuantity)
                .put("remainingQuantity", result.remainingQuantity)
                .put("itemNames", JSONArray().apply { itemNames.forEach(::put) })
                .put("deletionBatchId", operationContext)
                .toString()
            repository.recordOperation(
                OperationAuditLog(
                    actorName = actor,
                    deviceName = actorDevice,
                    operationType = "DELETED_WAREHOUSE_ITEM_ROW",
                    title = if (itemNames.size > 1) "حذف أصناف من جدول المخزن: $namesSummary"
                        else "حذف صنف من جدول المخزن: $itemName",
                    details = auditDetails
                )
            )
            _userMessage.emit("تم حذف $itemName نهائياً من المخزن؛ المحذوف ${result.deletedQuantity.toInt()} والمتبقي ${result.remainingQuantity.toInt()}")
            notifyAndPropagate(
                action = DeviceAction.REMOVE_ITEM_FROM_WAREHOUSE,
                cloudAuditViaVoucherEvent = true,
                notificationTitle = "حذف صنف من المخزن: $namesSummary",
                notificationDetails = details,
                warehouseIds = setOf(warehouseId),
                targetItemIds = setOf(itemId),
                deletedSerialRecords = result.deletedSerialRecords,
                persistLocalAuditLog = false,
                includeTargetItemNames = false
            )
            onDone()
        }
    }

    fun deleteExcludedSerialUnitsForItem(
        warehouseId: Long,
        itemId: Long,
        onDone: () -> Unit = {},
        serialRecordIds: Set<Long>? = null,
        operationContext: String = ""
    ) {
        runAuthorizedAction(
            action = DeviceAction.DELETE_EXCLUDED_ITEMS,
            warehouseIds = setOf(warehouseId),
            deniedMessage = "لا تملك صلاحية حذف الوحدات نهائياً من قائمة المستبعدات"
        ) {
            val itemName = items.value.find { it.id == itemId }?.name ?: "الصنف"
            val warehouseName = warehouses.value.find { it.id == warehouseId }?.name ?: "المخزن"
            val deleted = repository.deleteExcludedSerialUnitsForItem(warehouseId, itemId, serialRecordIds)
            if (deleted.isEmpty()) {
                _userMessage.emit("لا توجد وحدات مستبعدة لحذفها لهذا الصنف")
                onDone()
                return@runAuthorizedAction
            }

            // Remove the display voucher for every exclusion batch fully deleted.
            // The stock-adjustment baseline remains in Room, so the actual balance is unchanged.
            val stillExcluded = repository.getExcludedSerialsList(warehouseId, itemId)
            val deletedBatches = deleted.groupBy {
                Triple(it.updatedAt, it.exclusionDate.trim(), it.exclusionReason.trim())
            }
            val allExclusionsRemoved = stillExcluded.isEmpty()
            val exclusionVoucherCandidates = repository.allVouchers.first().filter { row ->
                row.voucher.isStockAdjustment &&
                    row.voucher.supplierName.trim() == "استبعاد إلى المستبعدات" &&
                    row.voucher.destinationWarehouseId == warehouseId &&
                    row.items.any { it.itemId == itemId }
            }
            val vouchersToRemove = if (allExclusionsRemoved) {
                // Old imported rows may not retain a reliable batch timestamp.
                exclusionVoucherCandidates
            } else {
                deletedBatches.flatMap { (batchKey, batchRows) ->
                    val (updatedAt, exclusionDate, reason) = batchKey
                    val batchStillHasRows = stillExcluded.any { row ->
                        row.updatedAt == updatedAt &&
                            row.exclusionDate.trim() == exclusionDate &&
                            row.exclusionReason.trim() == reason
                    }
                    if (batchStillHasRows) emptyList()
                    else {
                        val batchQuantity = batchRows.sumOf { it.quantity.coerceAtLeast(0) }
                        val expectedNote = "استبعاد $batchQuantity وحدة إلى المستبعدات: $reason"
                        exclusionVoucherCandidates.filter { row ->
                            kotlin.math.abs(row.voucher.createdAt - updatedAt) <= 120_000L &&
                                row.voucher.notes.contains(expectedNote, ignoreCase = true)
                        }
                    }
                }.distinctBy { it.voucher.id }
            }
            vouchersToRemove.forEach { row ->
                val voucher = row.voucher
                repository.deleteVoucherPreservingStock(voucher.id)
                runCatchingCancellable {
                    app.supabaseSyncEngine.enqueueVoucherDelete(
                        voucherId = voucher.id,
                        warehouseIds = setOf(warehouseId),
                        operationType = DeviceAction.DELETE_EXCLUDED_ITEMS.name,
                        title = "حذف بطاقة الاستبعاد: $itemName",
                        details = "تم حذف بطاقة حركة الاستبعاد من شاشة العمليات دون تغيير الرصيد الفعلي للصنف ($itemName) في ($warehouseName)",
                        actorName = userName.value.ifBlank { "مستخدم التطبيق" },
                        deviceName = if (isMainDevice.value) "الجهاز الرئيسي" else deviceName.value.ifBlank { "جهاز فرعي" },
                        preserveStock = true
                    )
                }.onFailure { error ->
                    _lastSyncError.value = "حُذفت بطاقة الاستبعاد محلياً وتعذرت مزامنة حذفها: ${formatCloudSyncFailure(error)}"
                }
            }

            val deletedQuantity = deleted.sumOf { it.quantity.coerceAtLeast(0) }
            val details = "تم حذف $deletedQuantity وحدة مستبعدة للصنف ($itemName) من ($warehouseName) فقط، دون تغيير رصيد الصنف الفعلي أو حذفه من المخزن" +
                operationContext.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
            val archiveDetails = buildDeletedSerialArchiveDetails(
                archiveType = "DELETED_EXCLUDED_SERIAL_ROWS",
                targetSection = "EXCLUDED",
                restoreQuantity = 0.0,
                message = details,
                records = deleted
            )
            repository.recordOperation(
                OperationAuditLog(
                    actorName = userName.value.ifBlank { "مستخدم التطبيق" },
                    deviceName = if (isMainDevice.value) "الجهاز الرئيسي" else deviceName.value.ifBlank { "الجهاز الفرعي" },
                    operationType = "DELETED_EXCLUDED_SERIAL_ROWS",
                    title = "حذف صفوف مستبعدة: $itemName",
                    details = archiveDetails
                )
            )
            notifyAndPropagate(
                action = DeviceAction.DELETE_EXCLUDED_ITEMS,
                notificationTitle = "حذف الصنف من المستبعدات: $itemName",
                notificationDetails = details,
                warehouseIds = setOf(warehouseId),
                targetItemIds = setOf(itemId),
                deletedSerialRecords = deleted,
                persistLocalAuditLog = false,
                auditOperationTypeOverride = "DELETED_EXCLUDED_SERIAL_ROWS",
                auditDetailsOverride = archiveDetails
            )
            _userMessage.emit("تم حذف الوحدات المستبعدة فقط، وبقي الصنف ورصيده الفعلي دون تغيير")
            onDone()
        }
    }

    fun updateWarehouseItemMinStock(
        warehouseId: Long,
        itemId: Long,
        customMinStock: Double,
        onDone: () -> Unit = {}
    ) {
        runAuthorizedAction(
            action = DeviceAction.ADJUST_STOCK,
            warehouseIds = setOf(warehouseId),
            deniedMessage = "لا تملك صلاحية تعديل حدود المخزون في هذا المخزن"
        ) {
            val itemName = items.value.find { it.id == itemId }?.name ?: "صنف رقم $itemId"
            repository.updateWarehouseItemMinStock(warehouseId, itemId, customMinStock)
            _userMessage.emit("تم تحديث حد إعادة الطلب الخاص بالمخزن")
            notifyAndPropagate(
                action = DeviceAction.ADJUST_STOCK,
                notificationTitle = "تحديث حد إعادة الطلب للصنف: $itemName",
                notificationDetails = "تم تعديل حد الطلب للصنف ($itemName) إلى ${customMinStock.toInt()}",
                warehouseIds = setOf(warehouseId),
                targetItemIds = setOf(itemId)
            )
            onDone()
        }
    }

    // 2. Item Operations
    fun saveItem(item: Item, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            if (item.id == 0L) {
                val newItemId = repository.insertItem(item)
                _userMessage.emit("تمت إضافة الصنف بنجاح")
                notifyAndPropagate(
                    action = DeviceAction.ADD_OR_MANAGE_CATALOG,
                    notificationTitle = "إضافة الصنف: ${item.name}",
                    notificationDetails = "تم إضافة الصنف (${item.name}) بالوحدة (${item.unit})",
                    targetItemIds = setOf(newItemId)
                )
            } else {
                checkPermission(
                    action = DeviceAction.EDIT_CATALOG_ITEMS,
                    onDenied = { viewModelScope.launch { _userMessage.emit("لا تملك صلاحية تعديل بيانات الصنف داخل الدليل") } }
                ) {
                    viewModelScope.launch {
                        repository.updateItem(item)
                        _userMessage.emit("تم تحديث بيانات الصنف بنجاح")
                        notifyAndPropagate(
                            action = DeviceAction.EDIT_CATALOG_ITEMS,
                            notificationTitle = "تعديل الصنف: ${item.name}",
                            notificationDetails = "تم تحديث بيانات الصنف (${item.name})",
                            targetItemIds = setOf(item.id)
                        )
                        onDone()
                    }
                }
                return@launch
            }
            onDone()
        }
    }

    suspend fun checkItemHasTransactions(itemId: Long): Boolean {
        return repository.itemHasTransactions(itemId)
    }

    fun deleteItem(item: Item) {
        // Catalogue deletion is global. The owner does not need a warehouse anchor:
        // Supabase routes DELETE_ITEM to every device with a visible warehouse grant.
        // Sub-devices still prove their separate global catalogue permission against
        // one warehouse they are allowed to view.
        val authorizationWarehouses = if (isMainDevice.value) {
            emptySet()
        } else {
            devicePermissions.value.warehousePermissions.firstOrNull { it.canView }
                ?.warehouseId?.let(::setOf).orEmpty()
        }
        if (!isMainDevice.value && authorizationWarehouses.isEmpty()) {
            viewModelScope.launch { _userMessage.emit("لا يوجد مخزن مرئي يمكن التحقق من صلاحية حذف الصنف منه") }
            return
        }
        runAuthorizedAction(
            DeviceAction.DELETE_ITEM,
            warehouseIds = authorizationWarehouses,
            deniedMessage = "لا تملك صلاحية حذف هذا الصنف من دليل الأصناف"
        ) {
            repository.deleteItem(item)
            _userMessage.emit("تم حذف الصنف نهائياً من دليل الأصناف")
            notifyAndPropagate(
                action = DeviceAction.DELETE_ITEM,
                notificationTitle = "حذف الصنف: ${item.name}",
                notificationDetails = "تم حذف الصنف (${item.name}) من الدليل",
                warehouseIds = authorizationWarehouses,
                targetItemIds = setOf(item.id)
            )
        }
    }

    /**
     * Save an ammunition sub-unit count as one local mutation. Stock and unit rows are
     * committed together, then the durable cloud outbox is updated before the dialog closes.
     */
    /**
     * Ammunition count edits are local-first: update only the requested sub-unit,
     * queue only the changed rows, then coalesce cloud work outside the save callback.
     */
    fun updateAmmunitionSubUnitCount(
        warehouseId: Long,
        itemId: Long,
        subUnit: String,
        newCount: Int,
        onComplete: (Boolean) -> Unit = {}
    ) {
        runAuthorizedAction(
            action = DeviceAction.ADJUST_STOCK,
            warehouseIds = setOf(warehouseId),
            deniedMessage = "لا تملك صلاحية تعديل رصيد الذخائر في هذا المخزن",
            onDenied = { onComplete(false) }
        ) {
            try {
                require(newCount >= 0) { "عدد الذخائر لا يمكن أن يكون سالباً" }
                val itemName = items.value.firstOrNull { it.id == itemId }?.name ?: "الصنف"
                val warehouseName = warehouses.value.firstOrNull { it.id == warehouseId }?.name ?: "المخزن"
                val normalizedSubUnit = subUnit.trim().takeUnless { it.isBlank() || it == "بدون وحدة" }.orEmpty()
                val actorName = userName.value.ifBlank { "مستخدم التطبيق" }
                val actorDevice = if (isMainDevice.value) "الجهاز الرئيسي" else deviceName.value.ifBlank { "الجهاز الفرعي" }

                val details = app.supabaseSyncEngine.withLocalSerialMutation {
                    val previousCount = repository.getAmmunitionSubUnitCount(
                        warehouseId = warehouseId,
                        itemId = itemId,
                        subUnit = normalizedSubUnit
                    )
                    val difference = newCount - previousCount
                    if (difference == 0) {
                        null
                    } else {
                        val title = "تعديل عدد الذخائر: $itemName"
                        var deletedRecords: List<ItemUnitSerialRecord> = emptyList()
                        var changedSerialRecords: List<ItemUnitSerialRecord> = emptyList()
                        var archiveRecords: List<ItemUnitSerialRecord> = emptyList()
                        var adjustmentVoucherId: Long? = null
                        val operationDetails: String
                        val auditDetails: String

                        if (difference > 0) {
                            val increase = repository.increaseAmmunitionSubUnitCount(
                                warehouseId = warehouseId,
                                itemId = itemId,
                                subUnit = normalizedSubUnit,
                                additionalUnits = difference,
                                reasonNote = "زيادة عدد الذخائر للوحدة الفرعية (${subUnit.ifBlank { "بدون وحدة" }})",
                                actorName = actorName,
                                actorDeviceName = actorDevice
                            )
                            adjustmentVoucherId = increase.first
                            changedSerialRecords = increase.second
                            operationDetails = "تم تعديل ذخائر الصنف ($itemName) في ($warehouseName) للوحدة الفرعية (${subUnit.ifBlank { "بدون وحدة" }}) من $previousCount إلى $newCount."
                            auditDetails = operationDetails
                        } else {
                            val deletion = repository.deleteAmmunitionSubUnitUnitsAndReduceStock(
                                warehouseId = warehouseId,
                                itemId = itemId,
                                subUnit = normalizedSubUnit,
                                unitsToRemove = -difference,
                                reasonNote = "تخفيض عدد الذخائر للوحدة الفرعية (${subUnit.ifBlank { "بدون وحدة" }})",
                                actorName = actorName,
                                actorDeviceName = actorDevice
                            )
                            deletedRecords = deletion.deletedRecords
                            changedSerialRecords = deletion.changedRecords
                            archiveRecords = deletion.archiveRecords
                            adjustmentVoucherId = deletion.adjustmentVoucherId
                            val balanceText = deletion.balanceReduced.toString().removeSuffix(".0")
                            operationDetails = "تم تعديل كمية ذخائر الصنف ($itemName) في ($warehouseName) للوحدة الفرعية (${subUnit.ifBlank { "بدون وحدة" }}) من $previousCount إلى $newCount. تم تخفيض الرصيد بمقدار $balanceText."
                            auditDetails = if (archiveRecords.isNotEmpty()) {
                                buildDeletedSerialArchiveDetails(
                                    archiveType = "DELETED_WAREHOUSE_SERIAL_ROWS",
                                    targetSection = "ACTIVE",
                                    restoreQuantity = deletion.balanceReduced,
                                    message = operationDetails,
                                    records = archiveRecords,
                                    warehouseIdOverride = warehouseId,
                                    itemIdOverride = itemId
                                )
                            } else {
                                operationDetails
                            }
                        }

                        val voucherQueued = queueGeneratedStockVoucher(
                            voucherId = adjustmentVoucherId,
                            operationType = "ADJUST_STOCK",
                            title = title,
                            details = operationDetails
                        )
                        repository.recordOperation(
                            OperationAuditLog(
                                actorName = actorName,
                                deviceName = actorDevice,
                                operationType = if (archiveRecords.isEmpty()) "ADJUST_STOCK" else "DELETED_WAREHOUSE_SERIAL_ROWS",
                                title = title,
                                details = auditDetails
                            )
                        )
                        app.supabaseSyncEngine.enqueueEntitySnapshot(
                            operationType = DeviceAction.ADJUST_STOCK.name,
                            warehouseIds = setOf(warehouseId),
                            targetItemIds = setOf(itemId),
                            targetVoucherIds = emptySet(),
                            deletedSerialRecords = deletedRecords,
                            serialRecordsOverride = changedSerialRecords,
                            targetAdjustmentIdsOverride = adjustmentVoucherId?.let(::setOf) ?: emptySet(),
                            title = title,
                            details = operationDetails,
                            actorName = actorName,
                            deviceName = actorDevice
                        )
                        if (difference < 0 || !voucherQueued) {
                            app.supabaseSyncEngine.enqueueAuditOperation(
                                operationType = if (archiveRecords.isEmpty()) DeviceAction.ADJUST_STOCK.name else "DELETED_WAREHOUSE_SERIAL_ROWS",
                                warehouseIds = setOf(warehouseId),
                                title = title,
                                details = auditDetails,
                                actorName = actorName,
                                deviceName = actorDevice
                            )
                        }
                        notificationManager.notifyOperation(
                            title = title,
                            details = operationDetails,
                            isRemoteSubDeviceAlert = false
                        )
                        operationDetails
                    }
                }

                if (details == null) {
                    _userMessage.emit("العدد المحدد مطابق للعدد الحالي؛ لا توجد تغييرات للحفظ")
                } else {
                    scheduleAmmunitionCloudSync()
                    _userMessage.emit("تم حفظ تعديل الذخائر محلياً بنجاح، وستتم مزامنته بالخلفية")
                }
                onComplete(true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _userMessage.emit(
                    ArabicErrorFormatter.translate(error.localizedMessage ?: "تعذر حفظ تعديل الذخائر")
                )
                onComplete(false)
            }
        }
    }

    private fun scheduleAmmunitionCloudSync() {
        scheduleQueuedCloudSync(coalesceDelayMs = 900L)
    }

    // 3. Stock Adjustment inside Warehouse
    fun adjustWarehouseStock(
        warehouseId: Long,
        itemId: Long,
        newQuantity: Double,
        reasonNote: String,
        onDone: () -> Unit
    ) {
        runAuthorizedAction(
            action = DeviceAction.ADJUST_STOCK,
            warehouseIds = setOf(warehouseId),
            deniedMessage = "لا تملك صلاحية تسوية المخزون في هذا المخزن"
        ) {
            val warehouseName = warehouses.value.find { it.id == warehouseId }?.name ?: "مخزن"
            val item = items.value.find { it.id == itemId }
            val itemName = item?.name ?: "صنف رقم $itemId"
            val adjustment = repository.adjustWarehouseStockAndReturnPreviousQuantity(
                warehouseId = warehouseId,
                itemId = itemId,
                newQuantity = newQuantity,
                reasonNote = reasonNote,
                actorName = userName.value.ifBlank { "مستخدم التطبيق" },
                actorDeviceName = if (isMainDevice.value) "الجهاز الرئيسي" else deviceName.value.ifBlank { "الجهاز الفرعي" },
                preventSerialStockDecrease = item?.hasSerialNumbers == true
            )
            val currentQuantity = adjustment.previousQuantity
            val adjustmentVoucherId = adjustment.voucherId
            // Keep serialized-unit records in step with the locally committed stock balance.
            // This is deliberately done before any cloud notification so offline stock increases
            // cannot leave the item with a higher balance but missing unit rows.
            if (item?.hasSerialNumbers == true && newQuantity > currentQuantity + 0.0001) {
                val reconciliation = repository.ensureSerialUnitsForStock(
                    warehouseId = warehouseId,
                    itemId = itemId,
                    expectedCount = newQuantity.toInt().coerceAtLeast(0)
                )
                if (reconciliation.changed) {
                    notifyAndPropagate(
                        action = DeviceAction.EDIT_SERIALS,
                        notificationTitle = "إضافة وحدات تسلسلية للصنف: $itemName",
                        notificationDetails = "تم إنشاء ${reconciliation.records.size} وحدة تسلسلية لتطابق الرصيد المحلي الجديد",
                        warehouseIds = setOf(warehouseId),
                        targetItemIds = setOf(itemId)
                    )
                }
            } else if (item != null && !item.category.contains("ذخائر")) {
                ensureSerialUnitsForStock(
                    warehouseId = warehouseId,
                    itemId = itemId,
                    expectedCount = newQuantity.toInt().coerceAtLeast(1)
                )
            }
            val voucherEventQueued = queueGeneratedStockVoucher(
                voucherId = adjustmentVoucherId,
                operationType = "ADJUST_STOCK",
                title = "تسوية مخزون: $itemName",
                details = "تم تعديل رصيد ($itemName) في ($warehouseName) إلى ${newQuantity.toInt()} — السبب: $reasonNote"
            )
            _userMessage.emit("تم تعديل كمية المخزون وتوثيق السبب بنجاح")
            notifyAndPropagate(
                action = DeviceAction.ADJUST_STOCK,
                cloudAuditViaVoucherEvent = voucherEventQueued,
                notificationTitle = "تسوية وتعديل مخزون للصنف: $itemName",
                notificationDetails = "تم تعديل رصيد ($itemName) في ($warehouseName) إلى ${newQuantity.toInt()} — السبب: $reasonNote",
                warehouseIds = setOf(warehouseId),
                targetItemIds = setOf(itemId)
            )
            onDone()
        }
    }

    // Public shared-data mutations must pass the explicit permission check before Room is changed.
    // A visible UI button is not an authorization boundary for a linked or delegated account.
    private fun authorizeGeneralDataMutation(
        action: DeviceAction,
        denialMessage: String,
        operation: suspend () -> Unit
    ) {
        checkPermission(
            action = action,
            onDenied = {
                viewModelScope.launch { _userMessage.emit(denialMessage) }
            },
            onAllowed = {
                viewModelScope.launch { operation() }
            }
        )
    }

    // 4. Beneficiary Operations
    fun saveBeneficiary(beneficiary: Beneficiary, onDone: (Long) -> Unit = {}) {
        if (beneficiary.id == 0L) {
            // Keep existing add behavior; this separate grant governs edit and delete only.
            viewModelScope.launch {
                val id = repository.insertBeneficiary(beneficiary)
                _userMessage.emit("تمت إضافة الجهة المستفيدة بنجاح")
                notifyAndPropagate(
                    action = DeviceAction.ADD_OR_MANAGE_CATALOG,
                    notificationTitle = "إضافة جهة مستفيدة",
                    notificationDetails = "تمت إضافة الجهة المستفيدة (${beneficiary.name})"
                )
                onDone(id)
            }
        } else {
            authorizeGeneralDataMutation(
                DeviceAction.EDIT_GENERAL_PUBLIC_DATA,
                "لا تملك صلاحية تعديل البيانات العامة الأخرى (الموردون والجهات)."
            ) {
                repository.updateBeneficiary(beneficiary)
                _userMessage.emit("تم تحديث بيانات الجهة المستفيدة")
                notifyAndPropagate(
                    action = DeviceAction.EDIT_GENERAL_PUBLIC_DATA,
                    notificationTitle = "تعديل جهة مستفيدة",
                    notificationDetails = "تم تحديث بيانات (${beneficiary.name})"
                )
                onDone(beneficiary.id)
            }
        }
    }

    suspend fun checkBeneficiaryHasTransactions(name: String, id: Long): Boolean =
        repository.checkBeneficiaryHasTransactions(name, id)

    fun deleteBeneficiary(beneficiary: Beneficiary, onResult: (Boolean) -> Unit = {}) {
        authorizeGeneralDataMutation(
            DeviceAction.EDIT_GENERAL_PUBLIC_DATA,
            "لا تملك صلاحية حذف البيانات العامة الأخرى (الموردون والجهات)."
        ) {
            val success = repository.deleteBeneficiarySafely(beneficiary)
            if (success) {
                _userMessage.emit("تم حذف الجهة المستفيدة بنجاح")
                notifyAndPropagate(
                    action = DeviceAction.EDIT_GENERAL_PUBLIC_DATA,
                    notificationTitle = "حذف جهة مستفيدة",
                    notificationDetails = "تم حذف (${beneficiary.name})",
                    deletedBeneficiaryIds = setOf(beneficiary.id)
                )
            } else {
                _userMessage.emit("لا يمكن حذف الجهة المستفيدة لوجود حركات صرف سابقة مرتبطة بها!")
            }
            onResult(success)
        }
    }

    // 5. Supplier Operations
    fun saveSupplier(supplier: Supplier, onDone: (Long) -> Unit = {}) {
        if (supplier.id == 0L) {
            // Preserve the pre-existing supplier-add permission behavior.
            viewModelScope.launch {
                val id = repository.insertSupplier(supplier)
                _userMessage.emit("تمت إضافة المورد بنجاح")
                notifyAndPropagate(
                    action = DeviceAction.ADD_OR_MANAGE_CATALOG,
                    notificationTitle = "إضافة مورد جديد",
                    notificationDetails = "تمت إضافة المورد (${supplier.name})"
                )
                onDone(id)
            }
        } else {
            authorizeGeneralDataMutation(
                DeviceAction.EDIT_GENERAL_PUBLIC_DATA,
                "لا تملك صلاحية تعديل البيانات العامة الأخرى (الموردون والجهات)."
            ) {
                repository.updateSupplier(supplier)
                _userMessage.emit("تم تحديث بيانات المورد")
                notifyAndPropagate(
                    action = DeviceAction.EDIT_GENERAL_PUBLIC_DATA,
                    notificationTitle = "تحديث بيانات مورد",
                    notificationDetails = "تم تعديل بيانات المورد (${supplier.name})"
                )
                onDone(supplier.id)
            }
        }
    }

    suspend fun checkSupplierHasTransactions(supplierName: String): Boolean =
        repository.checkSupplierHasTransactions(supplierName)

    fun deleteSupplier(supplier: Supplier, onResult: (Boolean) -> Unit = {}) {
        authorizeGeneralDataMutation(
            DeviceAction.EDIT_GENERAL_PUBLIC_DATA,
            "لا تملك صلاحية حذف البيانات العامة الأخرى (الموردون والجهات)."
        ) {
            val success = repository.deleteSupplierSafely(supplier)
            if (success) {
                _userMessage.emit("تم حذف المورد بنجاح")
                notifyAndPropagate(
                    action = DeviceAction.EDIT_GENERAL_PUBLIC_DATA,
                    notificationTitle = "حذف مورد",
                    notificationDetails = "تم حذف المورد (${supplier.name})",
                    deletedSupplierIds = setOf(supplier.id)
                )
            } else {
                _userMessage.emit("لا يمكن حذف المورد لوجود عمليات سابقة مرتبطة به!")
            }
            onResult(success)
        }
    }

    fun updateSupplierName(oldName: String, newName: String, onDone: () -> Unit = {}) {
        authorizeGeneralDataMutation(
            DeviceAction.EDIT_GENERAL_PUBLIC_DATA,
            "لا تملك صلاحية تعديل البيانات العامة الأخرى (الموردون والجهات)."
        ) {
            val supplier = suppliers.value.find { it.name == oldName }
            if (supplier != null) {
                repository.updateSupplier(supplier.copy(name = newName.trim()))
                _userMessage.emit("تم تعديل اسم المورد بنجاح")
                notifyAndPropagate(
                    action = DeviceAction.EDIT_GENERAL_PUBLIC_DATA,
                    notificationTitle = "تعديل اسم مورد",
                    notificationDetails = "تم تغيير اسم المورد من ($oldName) إلى (${newName.trim()})"
                )
            }
            onDone()
        }
    }

    // 6. WarehouseParty Operations (Receivers / Disbursers)
    fun saveParty(party: WarehouseParty, onDone: (Long) -> Unit = {}) {
        if (party.id == 0L) {
            // Keep creating parties independent from the edit/delete grant.
            viewModelScope.launch {
                val id = repository.insertParty(party)
                _userMessage.emit("تمت إضافة الاسم بنجاح")
                notifyAndPropagate(
                    action = DeviceAction.ADD_OR_MANAGE_CATALOG,
                    notificationTitle = "إضافة مستلم / قائم بالصرف",
                    notificationDetails = "تمت إضافة (${party.name})"
                )
                onDone(id)
            }
        } else {
            authorizeGeneralDataMutation(
                DeviceAction.EDIT_GENERAL_PUBLIC_DATA,
                "لا تملك صلاحية تعديل البيانات العامة الأخرى (الموردون والجهات)."
            ) {
                repository.updateParty(party)
                _userMessage.emit("تم تحديث البيانات")
                notifyAndPropagate(
                    action = DeviceAction.EDIT_GENERAL_PUBLIC_DATA,
                    notificationTitle = "تحديث مستلم / قائم بالصرف",
                    notificationDetails = "تم تحديث بيانات (${party.name})"
                )
                onDone(party.id)
            }
        }
    }

    suspend fun checkPartyHasTransactions(name: String): Boolean =
        repository.checkPartyHasTransactions(name)

    fun deleteParty(party: WarehouseParty, onResult: (Boolean) -> Unit = {}) {
        authorizeGeneralDataMutation(
            DeviceAction.EDIT_GENERAL_PUBLIC_DATA,
            "لا تملك صلاحية حذف البيانات العامة الأخرى (الموردون والجهات)."
        ) {
            val success = repository.deletePartySafely(party)
            if (success) {
                _userMessage.emit("تم الحذف بنجاح")
                notifyAndPropagate(
                    action = DeviceAction.EDIT_GENERAL_PUBLIC_DATA,
                    notificationTitle = "حذف مستلم / قائم بالصرف",
                    notificationDetails = "تم حذف (${party.name})",
                    deletedPartyIds = setOf(party.id)
                )
            } else {
                _userMessage.emit("لا يمكن الحذف لوجود عمليات سابقة مرتبطة بالاسم!")
            }
            onResult(success)
        }
    }

    fun updatePartyName(oldName: String, newName: String, onDone: () -> Unit = {}) {
        authorizeGeneralDataMutation(
            DeviceAction.EDIT_GENERAL_PUBLIC_DATA,
            "لا تملك صلاحية تعديل البيانات العامة الأخرى (الموردون والجهات)."
        ) {
            val party = parties.value.find { it.name == oldName }
            if (party != null) {
                repository.updateParty(party.copy(name = newName.trim()))
                _userMessage.emit("تم تعديل الاسم بنجاح")
                notifyAndPropagate(
                    action = DeviceAction.EDIT_GENERAL_PUBLIC_DATA,
                    notificationTitle = "تعديل اسم مستلم / قائم بالصرف",
                    notificationDetails = "تم تعديل الاسم من ($oldName) إلى (${newName.trim()})"
                )
            }
            onDone()
        }
    }

    // 7. Categories, Package Units, Smaller Units & Item Statuses Operations
    fun saveCategory(category: ItemCategory, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            if (category.id == 0L) {
                repository.insertCategory(category)
                notifyAndPropagate(
                    action = DeviceAction.MANAGE_UNITS_AND_CATEGORIES,
                    notificationTitle = "إضافة فئة / تصنيف",
                    notificationDetails = "تمت إضافة الفئة (${category.name})"
                )
            } else {
                repository.updateCategory(category)
                notifyAndPropagate(
                    action = DeviceAction.MANAGE_UNITS_AND_CATEGORIES,
                    notificationTitle = "تعديل فئة / تصنيف",
                    notificationDetails = "تم تحديث الفئة (${category.name})"
                )
            }
            _userMessage.emit("تم حفظ التصنيف")
            onDone()
        }
    }

    suspend fun checkCategoryHasOperations(categoryName: String): Boolean {
        return repository.checkCategoryHasOperations(categoryName)
    }

    suspend fun getItemNamesUsingCategory(categoryName: String): List<String> =
        repository.getItemNamesUsingCategory(categoryName)

    suspend fun getItemNamesUsingUnit(unitName: String): List<String> =
        repository.getItemNamesUsingUnit(unitName)

    suspend fun getItemNamesUsingChildUnit(child: SmallerUnit): List<String> =
        repository.getItemNamesUsingChildUnit(child)

    fun updateCategorySafely(
        category: ItemCategory,
        newName: String,
        newNotes: String = category.notes,
        onResult: (Boolean) -> Unit = {}
    ) {
        viewModelScope.launch {
            val ok = repository.updateCategorySafely(category, newName, newNotes)
            if (ok) {
                _userMessage.emit("تم تعديل الفئة بنجاح")
                notifyAndPropagate(
                    action = DeviceAction.MANAGE_UNITS_AND_CATEGORIES,
                    notificationTitle = "تعديل فئة / تصنيف",
                    notificationDetails = "تم تعديل الفئة إلى (${newName.trim()})"
                )
            } else {
                val names = repository.getItemNamesUsingCategory(category.name)
                val reason = if (names.isNotEmpty()) "الأصناف المرتبطة: ${names.joinToString("، ")}" else "تعذر حفظ التعديل؛ تحقق من اسم الفئة."
                _userMessage.emit("لا يمكن تعديل الفئة (${category.name}). $reason")
            }
            onResult(ok)
        }
    }

    fun deleteCategory(category: ItemCategory) {
        deleteCategorySafely(category)
    }

    fun deleteCategorySafely(category: ItemCategory, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val ok = repository.deleteCategorySafely(category)
            if (ok) {
                _userMessage.emit("تم حذف التصنيف بنجاح")
                notifyAndPropagate(
                    action = DeviceAction.MANAGE_UNITS_AND_CATEGORIES,
                    notificationTitle = "حذف فئة / تصنيف",
                    notificationDetails = "تم حذف الفئة (${category.name})",
                    deletedCategoryIds = setOf(category.id)
                )
            } else {
                val names = repository.getItemNamesUsingCategory(category.name)
                val reason = if (names.isNotEmpty()) "الأصناف المرتبطة: ${names.joinToString("، ")}" else "توجد سجلات أخرى مرتبطة بهذه الفئة."
                _userMessage.emit("لا يمكن حذف الفئة (${category.name}). $reason")
            }
            onResult(ok)
        }
    }

    fun saveUnit(unit: ItemUnit, onDone: (Long) -> Unit = {}) {
        viewModelScope.launch {
            val id = if (unit.id == 0L) {
                repository.insertUnit(unit)
            } else {
                repository.updateUnit(unit)
                unit.id
            }
            _userMessage.emit("تم حفظ وحدة القياس بنجاح")
            notifyAndPropagate(
                action = if (unit.id == 0L) DeviceAction.MANAGE_UNITS_AND_CATEGORIES else DeviceAction.MANAGE_UNITS_AND_CATEGORIES,
                notificationTitle = if (unit.id == 0L) "إضافة وحدة قياس" else "تعديل وحدة قياس",
                notificationDetails = "الوحدة (${unit.name}) — ${unit.smallerUnitsCount.toInt()} ${unit.smallerUnit}"
            )
            onDone(id)
        }
    }

    fun saveUnit(unitName: String, onDone: (Long) -> Unit = {}) {
        saveUnit(ItemUnit(name = unitName), onDone)
    }

    fun updateUnitSafely(unit: ItemUnit, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val ok = repository.updateUnitSafely(unit)
            if (ok) {
                _userMessage.emit("تم تعديل وحدة القياس بنجاح")
                notifyAndPropagate(
                    action = DeviceAction.MANAGE_UNITS_AND_CATEGORIES,
                    notificationTitle = "تعديل وحدة قياس",
                    notificationDetails = "تم تحديث الوحدة (${unit.name})"
                )
            } else {
                val names = repository.getItemNamesUsingUnit(unit.name)
                val reason = if (names.isNotEmpty()) "الأصناف المرتبطة: ${names.joinToString("، ")}" else "توجد حركات مخزنية سابقة مرتبطة بها."
                _userMessage.emit("لا يمكن تعديل الوحدة (${unit.name}). $reason")
            }
            onResult(ok)
        }
    }

    fun updateUnitName(unitId: Long, newName: String, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            repository.updateUnitName(unitId, newName)
            _userMessage.emit("تم تعديل اسم الوحدة بنجاح")
            notifyAndPropagate(
                action = DeviceAction.MANAGE_UNITS_AND_CATEGORIES,
                notificationTitle = "تعديل اسم وحدة",
                notificationDetails = "تم تعديل اسم الوحدة إلى (${newName.trim()})"
            )
            onDone()
        }
    }

    suspend fun checkUnitHasTransactions(unitName: String): Boolean {
        return repository.checkUnitHasTransactions(unitName)
    }

    fun deleteUnit(unit: ItemUnit, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val childUnitIds = repository.getSmallerUnitIdsForParent(unit)
            val success = repository.deleteUnitSafely(unit)
            if (success) {
                _userMessage.emit("تم حذف الوحدة بنجاح")
                notifyAndPropagate(
                    action = DeviceAction.MANAGE_UNITS_AND_CATEGORIES,
                    notificationTitle = "حذف وحدة قياس",
                    notificationDetails = "تم حذف الوحدة (${unit.name})",
                    deletedUnitIds = setOf(unit.id),
                    deletedSmallerUnitIds = childUnitIds
                )
            } else {
                val names = repository.getItemNamesUsingUnit(unit.name)
                val reason = if (names.isNotEmpty()) "الأصناف المرتبطة: ${names.joinToString("، ")}" else "توجد حركات توريد أو صرف سابقة مرتبطة بها."
                _userMessage.emit("لا يمكن حذف الوحدة (${unit.name}). $reason")
            }
            onResult(success)
        }
    }

    // Hierarchical & Parent-Scoped Smaller/Medium Units Operations
    fun saveHierarchicalUnit(
        existingUnit: ItemUnit?,
        largeName: String,
        hasMediumUnit: Boolean,
        mediumName: String,
        mediumPerLarge: Double,
        smallName: String,
        smallCountInParent: Double,
        smallCapacity: Double,
        onResult: (Boolean, String?) -> Unit = { _, _ -> }
    ) {
        viewModelScope.launch {
            val res = repository.saveHierarchicalUnit(
                existingUnit = existingUnit,
                largeName = largeName,
                hasMediumUnit = hasMediumUnit,
                mediumName = mediumName,
                mediumPerLarge = mediumPerLarge,
                smallName = smallName,
                smallCountInParent = smallCountInParent,
                smallCapacity = smallCapacity
            )
            res.onSuccess {
                val summary = if (hasMediumUnit) {
                    "$largeName ← $mediumName (${mediumPerLarge.toInt()}) ← $smallName (${smallCountInParent.toInt()})"
                } else {
                    "$largeName ← $smallName (${smallCountInParent.toInt()})"
                }
                _userMessage.emit("تم حفظ نظام وحدات القياس بنجاح")
                notifyAndPropagate(
                    action = if (existingUnit == null) DeviceAction.MANAGE_UNITS_AND_CATEGORIES else DeviceAction.MANAGE_UNITS_AND_CATEGORIES,
                    notificationTitle = if (existingUnit == null) "إضافة وحدة قياس هرمية" else "تعديل وحدة قياس",
                    notificationDetails = summary
                )
                onResult(true, null)
            }.onFailure { err ->
                val msg = err.localizedMessage ?: "تعذر حفظ وحدة القياس"
                _userMessage.emit(msg)
                onResult(false, msg)
            }
        }
    }

    fun addChildUnitToLargeUnit(
        parentUnit: ItemUnit,
        unitLevel: String,
        name: String,
        countInParent: Double,
        capacity: Double,
        mediumUnitName: String = "",
        onDone: (Long) -> Unit = {}
    ) {
        viewModelScope.launch {
            val id = repository.addChildUnitToLargeUnit(
                parentUnit = parentUnit,
                unitLevel = unitLevel,
                name = name,
                countInParent = countInParent,
                capacity = capacity,
                mediumUnitName = mediumUnitName
            )
            val levelLabel = if (unitLevel == "MEDIUM") "متوسطة" else "صغرى"
            _userMessage.emit("تمت إضافة الوحدة الـ$levelLabel ($name) تحت (${parentUnit.name}) بنجاح")
            notifyAndPropagate(
                action = DeviceAction.MANAGE_UNITS_AND_CATEGORIES,
                notificationTitle = "إضافة وحدة $levelLabel تابعة",
                notificationDetails = "${parentUnit.name} ← ${name.trim()} (${countInParent.toInt()})"
            )
            onDone(id)
        }
    }

    suspend fun checkChildUnitHasOperations(child: SmallerUnit): Boolean {
        return repository.checkChildUnitHasOperations(child)
    }

    fun updateChildUnitSafely(
        existing: SmallerUnit,
        newName: String,
        newCountInParent: Double,
        newCapacity: Double,
        onResult: (Boolean) -> Unit = {}
    ) {
        viewModelScope.launch {
            val ok = repository.updateChildUnitSafely(existing, newName, newCountInParent, newCapacity)
            if (ok) {
                val levelLabel = if (existing.unitLevel == "MEDIUM") "المتوسطة" else "الصغرى"
                _userMessage.emit("تم تعديل الوحدة $levelLabel بنجاح")
                notifyAndPropagate(
                    action = DeviceAction.MANAGE_UNITS_AND_CATEGORIES,
                    notificationTitle = "تعديل وحدة $levelLabel",
                    notificationDetails = "${existing.parentUnitName.ifBlank { "وحدة" }}: (${existing.name}) إلى (${newName.trim()})"
                )
            } else {
                _userMessage.emit("لا يمكن تعديل الوحدة (${existing.name}) تحت (${existing.parentUnitName}) لوجود أصناف أو عمليات مرتبطة بها!")
            }
            onResult(ok)
        }
    }

    fun deleteChildUnitSafely(unit: SmallerUnit, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val ok = repository.deleteSmallerUnitSafely(unit)
            if (ok) {
                val levelLabel = if (unit.unitLevel == "MEDIUM") "المتوسطة" else "الصغرى"
                _userMessage.emit("تم حذف الوحدة $levelLabel (${unit.name}) بنجاح")
                notifyAndPropagate(
                    action = DeviceAction.MANAGE_UNITS_AND_CATEGORIES,
                    notificationTitle = "حذف وحدة $levelLabel",
                    notificationDetails = "تم حذف (${unit.name}) التابعة لـ (${unit.parentUnitName})",
                    deletedSmallerUnitIds = setOf(unit.id)
                )
            } else {
                _userMessage.emit("لا يمكن حذف الوحدة (${unit.name}) تحت (${unit.parentUnitName}) لوجود أصناف أو عمليات مرتبطة بها!")
            }
            onResult(ok)
        }
    }

    // Smaller Units Operations
    fun saveSmallerUnit(unit: SmallerUnit, onDone: (Long) -> Unit = {}) {
        viewModelScope.launch {
            val id = repository.insertSmallerUnit(unit)
            _userMessage.emit("تمت إضافة الوحدة الصغرى (${unit.name}) بنجاح")
            notifyAndPropagate(
                action = DeviceAction.MANAGE_UNITS_AND_CATEGORIES,
                notificationTitle = "إضافة وحدة صغرى",
                notificationDetails = "تمت إضافة (${unit.name}) بسعة ${unit.capacity.toInt()}"
            )
            onDone(id)
        }
    }

    suspend fun checkSmallerUnitHasOperations(name: String): Boolean {
        return repository.checkSmallerUnitHasOperations(name)
    }

    suspend fun checkSmallerUnitUsedByPackageUnit(name: String): Boolean {
        return repository.checkSmallerUnitUsedByPackageUnit(name)
    }

    fun updateSmallerUnitSafely(
        existing: SmallerUnit,
        newName: String,
        newCapacity: Double,
        onResult: (Boolean) -> Unit = {}
    ) {
        viewModelScope.launch {
            val ok = repository.updateSmallerUnitSafely(existing, newName, newCapacity)
            if (ok) {
                _userMessage.emit("تم تعديل الوحدة الصغرى بنجاح")
                notifyAndPropagate(
                    action = DeviceAction.MANAGE_UNITS_AND_CATEGORIES,
                    notificationTitle = "تعديل وحدة صغرى",
                    notificationDetails = "تم تعديل (${existing.name}) إلى (${newName.trim()})"
                )
            } else {
                _userMessage.emit("لا يمكن تعديل الوحدة الصغرى (${existing.name}) لوجود أصناف أو عمليات مرتبطة بها!")
            }
            onResult(ok)
        }
    }

    fun deleteSmallerUnitSafely(unit: SmallerUnit, onResult: (Boolean) -> Unit = {}) {
        deleteChildUnitSafely(unit, onResult)
    }

    // Serial sub-unit options are owned by the main device. Linked users can only select values.
    fun saveSerialSubUnit(name: String, onDone: (Long) -> Unit = {}) {
        if (!isMainDevice.value) {
            viewModelScope.launch { _userMessage.emit("إدارة الوحدات الفرعية متاحة للمستخدم الرئيسي فقط") }
            return
        }
        viewModelScope.launch {
            runCatchingCancellable { repository.insertSerialSubUnit(name) }
                .onSuccess { id ->
                    notifyAndPropagate(
                        action = DeviceAction.MANAGE_UNITS_AND_CATEGORIES,
                        notificationTitle = "إضافة وحدة فرعية للأرقام التسلسلية",
                        notificationDetails = "تمت إضافة الوحدة الفرعية (${name.trim()})",
                        includeSerialSubUnits = true
                    )
                    onDone(id)
                }
                .onFailure { _userMessage.emit(it.localizedMessage ?: "تعذرت إضافة الوحدة الفرعية") }
        }
    }

    fun updateSerialSubUnit(unit: SerialSubUnit, newName: String, onDone: () -> Unit = {}) {
        if (!isMainDevice.value) {
            viewModelScope.launch { _userMessage.emit("تعديل الوحدات الفرعية متاح للمستخدم الرئيسي فقط") }
            return
        }
        viewModelScope.launch {
            runCatchingCancellable { repository.updateSerialSubUnit(unit, newName) }
                .onSuccess {
                    notifyAndPropagate(
                        action = DeviceAction.EDIT_CATALOG_ITEMS,
                        notificationTitle = "تعديل وحدة فرعية للأرقام التسلسلية",
                        notificationDetails = "تم تعديل الوحدة الفرعية إلى (${newName.trim()})",
                        includeSerialSubUnits = true
                    )
                    onDone()
                }
                .onFailure { _userMessage.emit(it.localizedMessage ?: "تعذر تعديل الوحدة الفرعية") }
        }
    }

    fun deleteSerialSubUnit(unit: SerialSubUnit, onDone: () -> Unit = {}) {
        if (!isMainDevice.value) {
            viewModelScope.launch { _userMessage.emit("حذف الوحدات الفرعية متاح للمستخدم الرئيسي فقط") }
            return
        }
        viewModelScope.launch {
            runCatchingCancellable { repository.deleteSerialSubUnit(unit) }
                .onSuccess {
                    notifyAndPropagate(
                        action = DeviceAction.EDIT_CATALOG_ITEMS,
                        notificationTitle = "حذف وحدة فرعية للأرقام التسلسلية",
                        notificationDetails = "تم حذف الوحدة الفرعية (${unit.name}) من قائمة الاختيار",
                        includeSerialSubUnits = true,
                        deletedSerialSubUnitIds = setOf(unit.id)
                    )
                    onDone()
                }
                .onFailure { _userMessage.emit(it.localizedMessage ?: "تعذر حذف الوحدة الفرعية") }
        }
    }

    // Item Status definitions are managed by the workspace owner only.
    // Sub-users may still select an existing status while creating stock documents.
    fun saveItemStatus(statusName: String, onDone: (Long) -> Unit = {}) {
        viewModelScope.launch {
            if (!isMainDevice.value) {
                _userMessage.emit("إضافة حالات الأصناف متاحة للمستخدم الرئيسي فقط")
                return@launch
            }
            val trimmed = statusName.trim()
            if (trimmed.isBlank()) return@launch
            val id = repository.insertItemStatus(ItemStatus(name = trimmed))
            _userMessage.emit("تمت إضافة الحالة ($trimmed) بنجاح")
            notifyAndPropagate(
                action = DeviceAction.ADD_OR_MANAGE_CATALOG,
                notificationTitle = "إضافة حالة صنف جديدة",
                notificationDetails = "تمت إضافة الحالة ($trimmed)"
            )
            onDone(id)
        }
    }

    suspend fun checkItemStatusHasOperations(statusName: String): Boolean {
        return repository.checkItemStatusHasOperations(statusName)
    }

    fun updateItemStatusSafely(
        existing: ItemStatus,
        newName: String,
        warehouseId: Long? = null,
        onResult: (Boolean) -> Unit = {}
    ) {
        if (!isMainDevice.value) {
            viewModelScope.launch {
                _userMessage.emit("تعديل حالات الأصناف متاح للمستخدم الرئيسي فقط")
                onResult(false)
            }
            return
        }
        viewModelScope.launch {
            val ok = repository.updateItemStatusSafely(existing, newName)
            if (ok) {
                _userMessage.emit("تم تعديل الحالة بنجاح")
                notifyAndPropagate(
                    action = DeviceAction.EDIT_CATALOG_ITEMS,
                    notificationTitle = "تعديل حالة صنف",
                    notificationDetails = "تم تعديل الحالة من (${existing.name}) إلى (${newName.trim()})",
                    warehouseIds = setOfNotNull(warehouseId)
                )
            } else {
                _userMessage.emit("لا يمكن تعديل الحالة (${existing.name}) لوجود عمليات أو وحدات مرقمة تستخدمها!")
            }
            onResult(ok)
        }
    }

    fun deleteItemStatusSafely(
        status: ItemStatus,
        warehouseId: Long? = null,
        onResult: (Boolean) -> Unit = {}
    ) {
        if (!isMainDevice.value) {
            viewModelScope.launch {
                _userMessage.emit("حذف حالات الأصناف متاح للمستخدم الرئيسي فقط")
                onResult(false)
            }
            return
        }
        viewModelScope.launch {
            val ok = repository.deleteItemStatusSafely(status)
            if (ok) {
                _userMessage.emit("تم حذف الحالة (${status.name}) بنجاح")
                notifyAndPropagate(
                    action = DeviceAction.EDIT_CATALOG_ITEMS,
                    notificationTitle = "حذف حالة صنف",
                    notificationDetails = "تم حذف الحالة (${status.name})",
                    warehouseIds = setOfNotNull(warehouseId),
                    deletedItemStatusIds = setOf(status.id)
                )
            } else {
                _userMessage.emit("لا يمكن حذف الحالة (${status.name}) لوجود عمليات أو وحدات مرقمة تستخدمها!")
            }
            onResult(ok)
        }
    }

    suspend fun validateInwardVoucherUpdate(
        voucherId: Long,
        destWarehouseId: Long,
        items: List<VoucherItem>
    ): Pair<Boolean, String?> {
        return repository.validateInwardVoucherUpdate(voucherId, destWarehouseId, items)
    }

    // 8. Sequential Voucher Number Generator
    suspend fun getNextVoucherNumber(type: VoucherType, warehouseId: Long? = null): String {
        return repository.generateNextVoucherNumber(type, warehouseId)
    }

    // A voucher can be managed by the workspace owner, or by the exact linked device
    // that created it. Device identity prevents a different sub-user with the same name
    // from changing another user's records.
    fun canManageVoucher(voucher: Voucher): Boolean {
        if (isMainDevice.value || devicePermissions.value.isMainDevice) return true
        val currentDevice = deviceName.value.trim()
        val operationDevice = voucher.deviceName.trim()
        val currentActor = userName.value.trim()
        if (currentDevice.isBlank() || currentActor.isBlank()) return false

        val directlyAttributedToThisDevice =
            operationDevice.equals(currentDevice, ignoreCase = true) &&
                (voucher.createdBy.isBlank() || voucher.createdBy.equals(currentActor, ignoreCase = true))
        if (directlyAttributedToThisDevice) return true

        // Older stock-adjustment vouchers were created before actor/device attribution
        // was added. Recover ownership only when exactly one matching audit event exists
        // for this actor + device + narrow creation-time window. Ambiguous history stays locked.
        if (
            voucher.isStockAdjustment &&
            voucher.createdBy.isBlank() &&
            operationDevice.equals("الجهاز الرئيسي", ignoreCase = true) &&
            voucher.createdAt > 0L
        ) {
            val legacyCreatorMatches = operationAuditLogs.value.filter { log ->
                log.operationType == DeviceAction.ADJUST_STOCK.name &&
                    log.actorName.equals(currentActor, ignoreCase = true) &&
                    log.deviceName.equals(currentDevice, ignoreCase = true) &&
                    log.title.contains("تسوية", ignoreCase = true) &&
                    kotlin.math.abs(log.timestamp - voucher.createdAt) <= 120_000L
            }
            return legacyCreatorMatches.size == 1
        }
        return false
    }

    suspend fun prepareVoucherForEditing(voucher: VoucherWithItems): VoucherWithItems {
        return if (voucher.voucher.isStockAdjustment) {
            repository.prepareStockAdjustmentVoucherForEdit(voucher.voucher.id) ?: voucher
        } else voucher
    }

    private fun voucherCreationPermission(voucher: Voucher): DeviceAction = when {
        voucher.isStockAdjustment -> DeviceAction.ADJUST_STOCK
        voucher.voucherType == VoucherType.INWARD -> DeviceAction.INWARD
        voucher.voucherType == VoucherType.TRANSFER -> DeviceAction.TRANSFER
        else -> DeviceAction.DISBURSEMENT
    }

    private fun voucherEditEventAction(voucher: Voucher): DeviceAction = when {
        voucher.isStockAdjustment -> DeviceAction.ADJUST_STOCK
        voucher.voucherType == VoucherType.INWARD -> DeviceAction.EDIT_SUPPLY_VOUCHER
        voucher.voucherType == VoucherType.TRANSFER -> DeviceAction.EDIT_OR_DELETE
        else -> DeviceAction.EDIT_ISSUE_VOUCHER
    }

    /**
     * Edits a field stored on the latest voucher line. Used by warehouse table cells
     * such as "مستلم العهدة" and the fallback details of non-serial items.
     * Reuses the normal voucher save path so permissions and cloud synchronization
     * remain identical to editing a voucher from the operations screen.
     */
    fun updateVoucherItemField(
        voucherId: Long,
        voucherItemId: Long,
        field: String,
        value: String,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            val current = repository.getVoucherWithItemsById(voucherId)
            if (current == null) {
                _userMessage.emit("العملية المرتبطة بهذه الخلية لم تعد موجودة")
                return@launch
            }
            val existingLine = current.items.firstOrNull { it.id == voucherItemId }
            if (existingLine == null) {
                _userMessage.emit("سطر الصنف المرتبط بهذه الخلية لم يعد موجوداً")
                return@launch
            }
            val updatedLine = when (field) {
                "serial" -> existingLine.copy(serialNumber = value.filter(Char::isDigit))
                "subUnit" -> existingLine.copy(serialSubUnit = if (value == "بدون وحدة") "" else value)
                "status" -> existingLine.copy(itemStatus = value)
                "date" -> existingLine.copy(serialStatusDate = value)
                "notes" -> existingLine.copy(notes = value)
                "receiver" -> existingLine.copy(itemReceiverName = value)
                "fuel" -> existingLine.copy(serialFuelTypeOverride = if (value == "حسب الصنف") "" else value)
                "capacity" -> existingLine.copy(serialFuelTankCapacityOverride = value.toDoubleOrNull())
                else -> {
                    _userMessage.emit("هذا الحقل غير قابل للتعديل")
                    return@launch
                }
            }
            if (updatedLine == existingLine) {
                onDone()
                return@launch
            }
            saveVoucher(
                current.voucher,
                current.items.map { line -> if (line.id == voucherItemId) updatedLine else line },
                onDone
            )
        }
    }

    fun saveVoucher(
        voucher: Voucher,
        items: List<VoucherItem>,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            val existing = if (voucher.id != 0L) repository.getVoucherWithItemsById(voucher.id) else null
            if (voucher.id != 0L && existing == null) {
                _userMessage.emit("العملية التي تحاول تعديلها لم تعد موجودة")
                return@launch
            }
            val original = existing?.voucher
            // A secondary device may edit another device's voucher when the owner
            // granted the matching edit action for every affected warehouse. The
            // runAuthorizedAction below is the enforcing gate on both client and server.

            val isAdjustment = original?.isStockAdjustment == true
            val sourceVoucher = original ?: voucher
            // Edits use the dedicated per-warehouse edit grant; creation keeps
            // the original inward/disbursement/transfer permission.
            val eventAction = if (original != null) voucherEditEventAction(sourceVoucher)
                else voucherCreationPermission(voucher)
            val authorizationAction = if (original != null) eventAction else voucherCreationPermission(sourceVoucher)
            val warehouseIds = setOfNotNull(
                sourceVoucher.sourceWarehouseId,
                sourceVoucher.destinationWarehouseId,
                voucher.sourceWarehouseId,
                voucher.destinationWarehouseId
            )

            runAuthorizedAction(
                action = authorizationAction,
                warehouseIds = warehouseIds,
                deniedMessage = "لا تملك صلاحية تعديل هذه العملية في المخزن المحدد"
            ) {
                val numberingWarehouseId = when (voucher.voucherType) {
                    VoucherType.INWARD -> voucher.destinationWarehouseId
                    VoucherType.TRANSFER, VoucherType.DISBURSEMENT -> voucher.sourceWarehouseId
                }
                val savedVoucher = if (original == null) {
                    voucher.copy(
                        voucherNumber = repository.generateNextVoucherNumber(voucher.voucherType, numberingWarehouseId),
                        createdBy = userName.value.ifBlank { "مستخدم التطبيق" },
                        deviceName = if (isMainDevice.value) "الجهاز الرئيسي" else deviceName.value.ifBlank { "الجهاز الفرعي" },
                        numberingWarehouseId = numberingWarehouseId
                    )
                } else {
                    voucher.copy(
                        createdBy = original.createdBy,
                        deviceName = original.deviceName,
                        numberingWarehouseId = original.numberingWarehouseId ?: numberingWarehouseId
                    )
                }

                // Keep the exact old receipt row IDs before an inward edit replaces them.
                // They are sent as cloud tombstones alongside the new serial snapshot.
                val deletedInwardRows = if (!isAdjustment && original != null &&
                    voucher.voucherType == VoucherType.INWARD
                ) repository.getSerialsCreatedByInwardVoucher(original.id) else emptyList()

                val normalizedVoucherItems = items.map { line ->
                    val receiverName = line.itemReceiverName.trim().takeUnless { it.equals("null", ignoreCase = true) }.orEmpty()
                    line.copy(itemReceiverName = receiverName)
                }
                val savedVoucherId = if (isAdjustment) {
                    repository.updateStockAdjustmentVoucher(savedVoucher, normalizedVoucherItems)
                } else {
                    repository.saveVoucherWithItems(savedVoucher, normalizedVoucherItems)
                }

                // Create the non-ammunition warehouse table rows immediately after a
                // receipt/transfer changes stock, instead of waiting until its screen opens.
                // Capture deleted row IDs so the same queued snapshot removes them on linked devices.
                val serialRowsDeletedByStockChange = mutableListOf<ItemUnitSerialRecord>()
                serialRowsDeletedByStockChange += deletedInwardRows
                if (!isAdjustment &&
                    (voucher.voucherType == VoucherType.INWARD || voucher.voucherType == VoucherType.TRANSFER)
                ) {
                    // Reuse the catalogue already observed by this ViewModel instead
                    // of reading the entire items table again after the receipt commits.
                    val catalogById = this@InventoryViewModel.items.value.associateBy { it.id }
                    val affectedItemIds = (items.map { it.itemId } + existing?.items.orEmpty().map { it.itemId })
                        .distinct()
                    val nonAmmunitionItemIds = affectedItemIds.filter { itemId ->
                        catalogById[itemId]?.category?.trim()
                            ?.contains("ذخائر", ignoreCase = true) != true
                    }
                    val affectedWarehouseIds = buildSet {
                        voucher.destinationWarehouseId?.let { add(it) }
                        if (voucher.voucherType == VoucherType.INWARD) {
                            existing?.voucher?.destinationWarehouseId?.let { add(it) }
                        } else {
                            voucher.sourceWarehouseId?.let { add(it) }
                            existing?.voucher?.sourceWarehouseId?.let { add(it) }
                            existing?.voucher?.destinationWarehouseId?.let { add(it) }
                        }
                    }
                    // Ammunition uses quantity batches and must never enter the
                    // per-unit serial reconciliation path. Avoid even collecting the
                    // full stock snapshot for ammunition-only receipts/transfers.
                    if (nonAmmunitionItemIds.isNotEmpty()) {
                        affectedWarehouseIds.forEach { warehouseId ->
                            nonAmmunitionItemIds.forEach { itemId ->
                                // Reconcile only the touched stock pair. Building the complete
                                // combined-stock snapshot for every receipt/transfer scales with
                                // the entire inventory and unnecessarily delays voucher saves.
                                val expectedCount = repository.getWarehouseItemStockQty(
                                    warehouseId = warehouseId,
                                    itemId = itemId
                                ).toInt().coerceAtLeast(0)
                                val reconciliation = repository.ensureSerialUnitsForStock(
                                    warehouseId = warehouseId,
                                    itemId = itemId,
                                    expectedCount = expectedCount
                                )
                                serialRowsDeletedByStockChange += reconciliation.deletedRecords
                            }
                        }
                    }
                }

                val actionName = when {
                    isAdjustment -> "تعديل المخزون"
                    voucher.voucherType == VoucherType.INWARD -> "التوريد"
                    voucher.voucherType == VoucherType.TRANSFER -> "التحويل المخزني"
                    else -> "أمر الصرف"
                }
                val totalQty = items.sumOf { it.quantity }.toInt()
                val itemSummary = items.map { it.itemName }.filter { it.isNotBlank() }.distinct().joinToString("، ")
                    .ifBlank { "أصناف غير محددة" }
                val itemNameSuffix = itemSummary.takeIf { it != "أصناف غير محددة" }?.let { " • الأصناف: $it" }.orEmpty()
                val notifTitle = if (original == null) {
                    "عملية $actionName (${savedVoucher.voucherNumber})$itemNameSuffix"
                } else {
                    "تعديل عملية $actionName (${savedVoucher.voucherNumber})$itemNameSuffix"
                }
                val notifDetails = if (isAdjustment) {
                    "الصنف: $itemSummary • الرصيد بعد التعديل: $totalQty"
                } else {
                    "الأصناف: $itemSummary • إجمالي الكمية: $totalQty"
                }
                runCatchingCancellable {
                    val syncActorName = userName.value.ifBlank { "مستخدم التطبيق" }
                    val syncDeviceName = if (isMainDevice.value) "الجهاز الرئيسي" else deviceName.value.ifBlank { "الجهاز الفرعي" }

                    // Inward, transfer, and disbursement all mutate the serial/batch rows
                    // that define warehouse stock. Publish the post-save row state first,
                    // then publish the voucher so every linked device applies the same
                    // quantities and stable source-row IDs in the same order.
                    if (voucher.voucherType == VoucherType.TRANSFER ||
                        voucher.voucherType == VoucherType.INWARD ||
                        voucher.voucherType == VoucherType.DISBURSEMENT) {
                        app.supabaseSyncEngine.enqueueEntitySnapshot(
                            operationType = eventAction.name,
                            warehouseIds = warehouseIds,
                            targetItemIds = (items.map { it.itemId } + existing?.items.orEmpty().map { it.itemId }).toSet(),
                            targetVoucherIds = emptySet(),
                            deletedSerialRecords = serialRowsDeletedByStockChange,
                            title = notifTitle,
                            details = notifDetails,
                            actorName = syncActorName,
                            deviceName = syncDeviceName
                        )
                    }
                    app.supabaseSyncEngine.enqueueVoucherUpsert(
                        voucherId = savedVoucherId,
                        operationType = eventAction.name,
                        title = notifTitle,
                        details = notifDetails,
                        actorName = syncActorName,
                        deviceName = syncDeviceName
                    )
                    SupabaseSyncWorker.requestImmediate(getApplication())
                }.onFailure { syncError ->
                    _lastSyncError.value = "حُفظت العملية محلياً، وتعذر إدراج بياناتها وترتيب مزامنتها في الخدمة السحابية: ${syncError.localizedMessage}"
                }
                _userMessage.emit("تم حفظ $actionName بنجاح")
                notifyAndPropagate(
                    action = eventAction,
                    notificationTitle = notifTitle,
                    notificationDetails = notifDetails,
                    warehouseIds = warehouseIds,
                    targetItemIds = items.map { it.itemId }.toSet(),
                    targetVoucherIds = setOf(savedVoucherId),
                    supabaseOnly = !isAdjustment,
                    cloudAuditViaVoucherEvent = isAdjustment
                )
                onDone()
            }
        }
    }

    fun deleteVoucher(
        voucherId: Long,
        warehouseIds: Set<Long> = emptySet(),
        voucherType: VoucherType = VoucherType.INWARD,
        preserveStock: Boolean = false
    ) {
        viewModelScope.launch {
            if (preserveStock && !isMainDevice.value) {
                _userMessage.emit("خيار حذف العملية دون إعادة المخزون متاح للمستخدم الرئيسي فقط")
                return@launch
            }
            val existing = repository.getVoucherWithItemsById(voucherId)
            if (existing == null) {
                _userMessage.emit("العملية التي تحاول حذفها لم تعد موجودة")
                return@launch
            }
            val voucher = existing.voucher
            // Deleting another device's voucher is allowed only through the same
            // warehouse-scoped delete permission enforced immediately below.

            val isAdjustment = voucher.isStockAdjustment
            if (isAdjustment && !isMainDevice.value) {
                _userMessage.emit("حذف بطاقة تعديل رصيد المخزون متاح للمستخدم الرئيسي فقط")
                return@launch
            }
            val eventAction = if (isAdjustment) DeviceAction.ADJUST_STOCK else when (voucher.voucherType) {
                VoucherType.INWARD -> DeviceAction.DELETE_SUPPLY_VOUCHER
                VoucherType.TRANSFER -> DeviceAction.EDIT_OR_DELETE
                VoucherType.DISBURSEMENT -> DeviceAction.DELETE_ISSUE_VOUCHER
            }
            val authorizationAction = eventAction
            val scopedWarehouseIds = setOfNotNull(
                voucher.sourceWarehouseId,
                voucher.destinationWarehouseId
            ).ifEmpty { warehouseIds }
            val itemIds = existing.items.map { it.itemId }.toSet()

            runAuthorizedAction(
                action = authorizationAction,
                warehouseIds = scopedWarehouseIds,
                deniedMessage = "لا تملك صلاحية حذف هذه العملية في المخزن المحدد"
            ) {
                // Capture ammo receipt units before deletion so linked devices can
                // remove the same stable row IDs after receiving the entity snapshot.
                val deletedInwardRows = if (
                    !preserveStock && voucher.voucherType == VoucherType.INWARD && !isAdjustment
                ) repository.getSerialsCreatedByInwardVoucher(voucherId) else emptyList()

                val preservedBaselines = if (preserveStock) {
                    repository.deleteVoucherPreservingStock(voucherId)
                } else {
                    emptyList()
                }
                val deletedAdjustmentId = if (isAdjustment && !preserveStock) {
                    repository.deleteStockAdjustmentVoucher(voucherId)
                } else {
                    if (!isAdjustment && !preserveStock) repository.deleteVoucher(voucherId)
                    null
                }

                val deletedSerialRowsByStockChange = mutableListOf<ItemUnitSerialRecord>()
                deletedSerialRowsByStockChange += deletedInwardRows
                if (!preserveStock && !isAdjustment) {
                    val catalogById = this@InventoryViewModel.items.value.associateBy { it.id }
                    val nonAmmunitionItems = itemIds.filter { itemId ->
                        catalogById[itemId]?.category?.trim()
                            ?.contains("ذخائر", ignoreCase = true) != true
                    }
                    scopedWarehouseIds.forEach { warehouseId ->
                        nonAmmunitionItems.forEach { itemId ->
                            val expectedCount = repository.getWarehouseItemStockQty(
                                warehouseId = warehouseId,
                                itemId = itemId
                            ).toInt().coerceAtLeast(0)
                            val reconciliation = repository.ensureSerialUnitsForStock(
                                warehouseId = warehouseId,
                                itemId = itemId,
                                expectedCount = expectedCount
                            )
                            deletedSerialRowsByStockChange += reconciliation.deletedRecords
                        }
                    }
                }

                val operationName = when {
                    isAdjustment -> "تعديل المخزون"
                    voucher.voucherType == VoucherType.INWARD -> "التوريد"
                    voucher.voucherType == VoucherType.DISBURSEMENT -> "الصرف"
                    else -> "التحويل المخزني"
                }
                val deletedItemNames = existing.items.map { it.itemName }.filter { it.isNotBlank() }.distinct()
                    .joinToString("، ").ifBlank { "أصناف غير محددة" }
                val notifTitle = "حذف عملية " + operationName +
                    if (deletedItemNames != "أصناف غير محددة") " • الأصناف: $deletedItemNames" else ""
                val itemNameDetail = " • الأصناف: $deletedItemNames"
                val notifDetails = when {
                    preserveStock -> "تم حذف بطاقة " + voucher.voucherNumber + " مع الإبقاء على أرصدة المخزون دون تغيير" + itemNameDetail
                    isAdjustment -> "تم حذف تسوية المخزون رقم " + voucher.voucherNumber + " وإعادة احتساب الرصيد من آخر تسوية سابقة والحركات اللاحقة" + itemNameDetail
                    else -> "تم حذف السند رقم " + voucher.voucherNumber + " وعكس أرصدة المخزون المرتبطة به" + itemNameDetail
                }
                runCatchingCancellable {
                    if (deletedSerialRowsByStockChange.isNotEmpty()) {
                        app.supabaseSyncEngine.enqueueEntitySnapshot(
                            operationType = eventAction.name,
                            warehouseIds = scopedWarehouseIds,
                            targetItemIds = itemIds,
                            targetVoucherIds = emptySet(),
                            deletedSerialRecords = deletedSerialRowsByStockChange,
                            title = notifTitle,
                            details = notifDetails,
                            actorName = userName.value.ifBlank { "مستخدم التطبيق" },
                            deviceName = if (isMainDevice.value) "الجهاز الرئيسي" else deviceName.value.ifBlank { "الجهاز الفرعي" }
                        )
                    }
                    app.supabaseSyncEngine.enqueueVoucherDelete(
                        voucherId = voucherId,
                        warehouseIds = scopedWarehouseIds,
                        operationType = eventAction.name,
                        title = notifTitle,
                        details = notifDetails,
                        actorName = userName.value.ifBlank { "مستخدم التطبيق" },
                        deviceName = if (isMainDevice.value) "الجهاز الرئيسي" else deviceName.value.ifBlank { "الجهاز الفرعي" },
                        preserveStock = preserveStock,
                        stockBaselines = preservedBaselines,
                        scopeItemIds = itemIds
                    )
                    SupabaseSyncWorker.requestImmediate(getApplication())
                }.onFailure { syncError ->
                    _lastSyncError.value =
                        "حُذفت العملية محلياً، وتعذر إدراج حذفها في طابور المزامنة السحابية: " +
                            (syncError.localizedMessage ?: "خطأ غير معروف")
                }
                _userMessage.emit(
                    "تم حذف عملية " + operationName +
                        if (preserveStock) " مع الإبقاء على الرصيد" else " مع تحديث أرصدة المخزون"
                )
                notifyAndPropagate(
                    action = eventAction,
                    notificationTitle = notifTitle,
                    notificationDetails = notifDetails,
                    warehouseIds = scopedWarehouseIds,
                    targetItemIds = itemIds,
                    targetVoucherIds = setOf(voucherId),
                    supabaseOnly = !isAdjustment,
                    cloudAuditViaVoucherEvent = isAdjustment,
                    deletedAdjustmentIds = if (preserveStock) emptySet() else setOfNotNull(deletedAdjustmentId)
                )
            }
        }
    }

    fun removeAttachment(voucherId: Long, warehouseIds: Set<Long> = emptySet()) {
        runAuthorizedAction(
            action = DeviceAction.EDIT_OR_DELETE,
            warehouseIds = warehouseIds,
            deniedMessage = "لا تملك صلاحية حذف المرفقات في هذا المخزن"
        ) {
            repository.removeVoucherAttachment(voucherId)
            _userMessage.emit("تم حذف المرفق بنجاح")
            notifyAndPropagate(
                action = DeviceAction.EDIT_OR_DELETE,
                notificationTitle = "حذف مرفق سند",
                notificationDetails = "تمت إزالة الملف المرفق من السند",
                warehouseIds = warehouseIds
            )
        }
    }

    // 10. Local Backups, External Reinstall Recovery & Database/Network Diagnostics
    private fun mayUseBackups(): Boolean = devicePermissions.value.isMainDevice || devicePermissions.value.canBackup

    private fun emitBackupPermissionDenied() {
        viewModelScope.launch { _userMessage.emit("صلاحية النسخ الاحتياطي والتصدير غير ممنوحة من المستخدم الرئيسي") }
    }

    fun createBackup(name: String) {
        if (!mayUseBackups()) { emitBackupPermissionDenied(); return }
        viewModelScope.launch {
            try {
                val savedParts = repository.createBackupSet(name, isCloud = false, accountEmail = "")
                notificationManager.notifyOperation(
                    title = "إنشاء نسخة احتياطية محلية",
                    details = "تم حفظ " + savedParts.size + " ملفاً ضمن مجموعة النسخة (" + name + ")"
                )
                _userMessage.emit("تم إنشاء النسخة الاحتياطية المحلية وحفظ " + savedParts.size + " ملفات مترابطة بالتاريخ والوقت نفسيهما")
            } catch (e: Exception) {
                _userMessage.emit("تعذر إنشاء النسخة: ${e.localizedMessage}")
            }
        }
    }

    suspend fun exportBackupJsonForFile(): String {
        check(mayUseBackups()) { "صلاحية تصدير JSON غير ممنوحة من المستخدم الرئيسي" }
        val dateStr = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.getDefault()).format(Date())
        val record = repository.createBackup("تصدير_$dateStr", isCloud = false, accountEmail = "")
        return record.backupJson
    }

    fun importBackupJsonFromFile(rawJson: String) {
        if (!mayUseBackups()) { emitBackupPermissionDenied(); return }
        viewModelScope.launch {
            _isCloudBackupBusy.value = true
            _cloudSyncOperationLabel.value = "جاري استرداد البيانات من الملف..."
            try {
                val ok = repository.restoreBackupReplacingExisting(rawJson)
                if (ok) {
                    notifyAndPropagate(
                        action = DeviceAction.BACKUP_RESTORE,
                        notificationTitle = "استعادة نسخة من ملف",
                        notificationDetails = "تم استرداد كافة بيانات المخزون بنجاح"
                    )
                    _userMessage.emit("تم استرداد كافة البيانات من الملف بنجاح")
                } else {
                    _userMessage.emit("الملف المختار لا يحتوي على نسخة بيانات صالحة لمخزني الذكي")
                }
            } catch (e: Exception) {
                _userMessage.emit("تعذر استرداد الملف: ${e.localizedMessage}")
            } finally {
                _isCloudBackupBusy.value = false
                _cloudSyncOperationLabel.value = null
            }
        }
    }

    fun restoreBackup(record: BackupRecord) {
        if (!mayUseBackups()) { emitBackupPermissionDenied(); return }
        viewModelScope.launch {
            _isCloudBackupBusy.value = true
            _cloudSyncOperationLabel.value = "جاري استعادة مجموعة النسخ المحلية..."
            try {
                val selectedJson = org.json.JSONObject(record.backupJson)
                val setId = selectedJson.optString("backupSetId").trim()
                val selectedParts = if (setId.isBlank()) {
                    listOf(record)
                } else {
                    backups.value.filter { backup ->
                        runCatching {
                            org.json.JSONObject(backup.backupJson).optString("backupSetId").trim() == setId
                        }.getOrDefault(false)
                    }.sortedBy {
                        runCatching {
                            org.json.JSONObject(it.backupJson).optInt("backupPartIndex", Int.MAX_VALUE)
                        }.getOrDefault(Int.MAX_VALUE)
                    }.ifEmpty { listOf(record) }
                }
                val ok = repository.restoreBackupSetReplacingExisting(selectedParts.map { it.backupJson })
                if (ok) {
                    notifyAndPropagate(
                        action = DeviceAction.BACKUP_RESTORE,
                        notificationTitle = "استعادة نسخة احتياطية",
                        notificationDetails = "تمت استعادة البيانات من (${record.name})"
                    )
                    _userMessage.emit("تمت استعادة البيانات بنجاح من النسخة")
                } else {
                    _userMessage.emit("فشلت استعادة البيانات من النسخة")
                }
            } catch (e: Exception) {
                _userMessage.emit("خطأ أثناء الاستعادة: ${e.localizedMessage}")
            } finally {
                _isCloudBackupBusy.value = false
                _cloudSyncOperationLabel.value = null
            }
        }
    }

    fun renameBackup(record: BackupRecord, newName: String) {
        if (!mayUseBackups()) { emitBackupPermissionDenied(); return }
        viewModelScope.launch {
            val cleanName = newName.trim()
            if (cleanName.isBlank()) {
                _userMessage.emit("يرجى إدخال اسم صالح للنسخة الاحتياطية")
                return@launch
            }
            try {
                repository.renameBackup(record.id, cleanName)
                _userMessage.emit("تم تعديل اسم النسخة الاحتياطية إلى ($cleanName)")
            } catch (e: Exception) {
                _userMessage.emit("تعذر تعديل الاسم: ${e.localizedMessage}")
            }
        }
    }

    fun deleteBackup(record: BackupRecord) {
        if (!mayUseBackups()) { emitBackupPermissionDenied(); return }
        viewModelScope.launch {
            repository.deleteBackup(record)
            notificationManager.notifyOperation(
                title = "حذف نسخة احتياطية محلية",
                details = "تم حذف النسخة (${record.name})"
            )
            _userMessage.emit("تم حذف النسخة الاحتياطية")
        }
    }

    // 10b. Cloud Backup & Restore via Phone Google Account + Google Drive
    private suspend fun <T> executeWithGoogleToken(
        context: Context,
        email: String,
        postConsentAction: PendingPostConsentAction,
        block: suspend (accessToken: String) -> Result<T>
    ): Result<T>? {
        val firstTokenRes = GoogleOAuthHelper.fetchAccessToken(context, email)
        when (firstTokenRes) {
            is OAuthTokenResult.NeedsConsent -> {
                pendingPostConsentAction = postConsentAction
                _pendingConsentRequest.value = PendingConsentRequest(
                    intent = firstTokenRes.consentIntent,
                    email = email
                )
                return null
            }
            is OAuthTokenResult.Error -> {
                return Result.failure(IllegalStateException(firstTokenRes.message))
            }
            is OAuthTokenResult.Success -> {
                val firstCall = block(firstTokenRes.accessToken)
                val err = firstCall.exceptionOrNull()
                val needsFreshGoogleAuthorization = err is GoogleApiHttpException && (
                    err.statusCode == 401 ||
                        (err.statusCode == 403 && (
                            err.message.contains("scope", ignoreCase = true) ||
                                err.message.contains("permission", ignoreCase = true)
                            ))
                    )
                if (needsFreshGoogleAuthorization) {
                    // A 403 caused by a missing Drive scope can come from an older cached token.
                    // Invalidate it, then request the same least-privilege drive.appdata scope again.
                    GoogleOAuthHelper.clearToken(context, firstTokenRes.accessToken)
                    val retryTokenRes = GoogleOAuthHelper.fetchAccessToken(context, email)
                    return when (retryTokenRes) {
                        is OAuthTokenResult.NeedsConsent -> {
                            pendingPostConsentAction = postConsentAction
                            _pendingConsentRequest.value = PendingConsentRequest(
                                intent = retryTokenRes.consentIntent,
                                email = email
                            )
                            null
                        }
                        is OAuthTokenResult.Error -> Result.failure(IllegalStateException(retryTokenRes.message))
                        is OAuthTokenResult.Success -> block(retryTokenRes.accessToken)
                    }
                }
                return firstCall
            }
        }
    }

    fun onGoogleConsentResult(context: Context, granted: Boolean) {
        val action = pendingPostConsentAction
        pendingPostConsentAction = null
        _pendingConsentRequest.value = null
        if (!granted) {
            _isCloudBackupBusy.value = false
            _cloudSyncOperationLabel.value = null
            _cloudAuthError.value = "تم إلغاء منح صلاحية الوصول إلى Google Drive."
            return
        }
        when (action) {
            is PendingPostConsentAction.CreateBackup -> createCloudBackup(context, action.backupName)
            is PendingPostConsentAction.ListBackups -> {
                viewModelScope.launch {
                    preferences.setAutoBackupNeedsConsent(false)
                    refreshCloudBackupsFromDrive(context, action.silent)
                    DailyGoogleDriveBackupWorker.requestImmediate(context)
                }
            }
            is PendingPostConsentAction.RenameBackup -> renameCloudBackup(context, action.item, action.newName)
            is PendingPostConsentAction.RestoreBackup -> restoreCloudBackup(context, action.item)
            is PendingPostConsentAction.DeleteBackup -> deleteCloudBackup(context, action.item)
            is PendingPostConsentAction.ListMonthlyReports -> refreshMonthlyReportReferences(context)
            is PendingPostConsentAction.UploadMonthlyReport -> uploadMonthlyReportReference(context, action.reportName, action.category, action.categoryKey, action.month, action.year, action.reportJson)
            is PendingPostConsentAction.DownloadMonthlyReport -> downloadMonthlyReportReference(context, action.item)
            is PendingPostConsentAction.DeleteMonthlyReport -> deleteMonthlyReportReference(context, action.item)
            is PendingPostConsentAction.RenameMonthlyReport -> renameMonthlyReportReference(context, action.item, action.newName)
            null -> Unit
        }
    }

    /** Link the selected on-device Google account directly. Google OAuth consent is the authorization step;
     * no email message, verification code, Gmail read access, or Gmail send access is involved.
     */
    fun linkGoogleDriveAccount(context: Context, pickedEmail: String) {
        val cleanEmail = pickedEmail.trim()
        if (cleanEmail.isBlank() || !android.util.Patterns.EMAIL_ADDRESS.matcher(cleanEmail).matches()) {
            viewModelScope.launch {
                _userMessage.emit("تعذر اختيار حساب Google صالح. اختر حساباً صحيحاً من الهاتف.")
            }
            return
        }
        viewModelScope.launch {
            preferences.rememberSavedCloudEmail(cleanEmail)
            preferences.setVerifiedGoogleEmail(cleanEmail)
            _cloudAuthError.value = null
            _userMessage.emit("تم اختيار حساب Google. وافق على صلاحية مساحة النسخ الاحتياطي عند ظهور نافذة Google.")
            refreshCloudBackupsFromDrive(context, silent = false)
            DailyGoogleDriveBackupWorker.requestImmediate(context)
        }
    }

    fun disconnectGoogleAccount() {
        viewModelScope.launch {
            preferences.clearVerifiedGoogleEmail()
            _cloudBackupsState.value = CloudBackupUiState.SignedOut
            _cloudAuthError.value = null
            _userMessage.emit("تم فصل حساب Google عن المزامنة السحابية")
        }
    }

    private suspend fun syncLastUploadedMetadata(accountEmail: String, list: List<CloudBackupItem>) {
        val latest = list.firstOrNull() ?: return
        val tsMillis = maxOf(latest.createdAtMillis, latest.updatedAtMillis)
        val resolvedEmail = latest.userEmail.ifBlank { accountEmail }
        if (tsMillis > lastCloudBackupAt.value || lastCloudBackupEmail.value.isBlank()) {
            preferences.recordCloudBackupSuccess(
                email = resolvedEmail,
                backupName = latest.name,
                timestampMillis = if (tsMillis > 0L) tsMillis else System.currentTimeMillis()
            )
        }
    }

    fun refreshCloudBackupsFromDrive(context: Context, silent: Boolean = false) {
        if (!mayUseBackups()) { if (!silent) emitBackupPermissionDenied(); return }
        val email = verifiedGoogleEmail.value.trim()
        if (email.isBlank()) {
            _cloudBackupsState.value = CloudBackupUiState.SignedOut
            return
        }
        viewModelScope.launch {
            if (!silent) {
                _cloudBackupsState.value = CloudBackupUiState.Loading
                _isCloudBackupBusy.value = true
                _cloudSyncOperationLabel.value = "جاري جلب النسخ الاحتياطية من Google Drive..."
                _cloudAuthError.value = null
            } else if (_cloudBackupsState.value !is CloudBackupUiState.Ready) {
                _cloudBackupsState.value = CloudBackupUiState.Loading
            }
            try {
                val res = executeWithGoogleToken(
                    context = context,
                    email = email,
                    postConsentAction = PendingPostConsentAction.ListBackups(email, silent)
                ) { token ->
                    cloudBackupRepo.fetchCloudBackupsFromDrive(token, email)
                } ?: return@launch

                res.onSuccess { list ->
                    _cloudBackupsState.value = CloudBackupUiState.Ready(list)
                    syncLastUploadedMetadata(email, list)
                    if (!silent) {
                        _userMessage.emit(
                            if (list.isEmpty()) "لا توجد نسخ احتياطية مرفوعة للحساب ($email) بعد"
                            else "تم عرض ${list.size} نسخة احتياطية من حساب ($email)"
                        )
                    }
                }.onFailure { err ->
                    val msg = err.localizedMessage ?: "تعذر جلب النسخ السحابية من Google Drive"
                    _cloudBackupsState.value = CloudBackupUiState.Error(msg)
                    if (!silent) {
                        _cloudAuthError.value = msg
                    }
                }
            } finally {
                if (!silent) {
                    _isCloudBackupBusy.value = false
                    _cloudSyncOperationLabel.value = null
                }
            }
        }
    }

    fun refreshMonthlyReportReferences(context: Context) {
        if (!mayUseBackups()) { emitBackupPermissionDenied(); return }
        val email = verifiedGoogleEmail.value.trim()
        if (email.isBlank()) {
            _monthlyReportCloudError.value = "يرجى ربط حساب Google أولاً."
            return
        }
        viewModelScope.launch {
            _monthlyReportCloudBusy.value = true
            _monthlyReportCloudError.value = null
            val result = executeWithGoogleToken(
                context = context,
                email = email,
                postConsentAction = PendingPostConsentAction.ListMonthlyReports(email)
            ) { token -> cloudBackupRepo.listMonthlyReportReferences(token, email) }
            result?.onSuccess { _monthlyReportCloudReferences.value = it }
                ?.onFailure { _monthlyReportCloudError.value = it.localizedMessage ?: "تعذر جلب تقارير الجرد من Google Drive" }
            _monthlyReportCloudBusy.value = false
        }
    }

    fun uploadMonthlyReportReference(
        context: Context,
        reportName: String,
        category: String,
        categoryKey: String,
        month: Int,
        year: Int,
        reportJson: String
    ) {
        if (!mayUseBackups()) { emitBackupPermissionDenied(); return }
        val email = verifiedGoogleEmail.value.trim()
        if (email.isBlank()) {
            _monthlyReportCloudError.value = "يرجى ربط حساب Google أولاً."
            return
        }
        viewModelScope.launch {
            _monthlyReportCloudBusy.value = true
            _monthlyReportCloudError.value = null
            val action = PendingPostConsentAction.UploadMonthlyReport(
                email, reportName, category, categoryKey, month, year, reportJson
            )
            val result = executeWithGoogleToken(context, email, action) { token ->
                cloudBackupRepo.upsertMonthlyReportReference(
                    accessToken = token,
                    accountEmail = email,
                    reportName = reportName,
                    category = category,
                    categoryKey = categoryKey,
                    month = month,
                    year = year,
                    reportJson = reportJson,
                    revision = org.json.JSONObject(reportJson).optLong("revision", 0L)
                )
            }
            result?.onSuccess { uploaded ->
                _monthlyReportCloudReferences.value = (_monthlyReportCloudReferences.value.filterNot {
                    it.categoryKey == categoryKey && it.month == month && it.year == year
                } + uploaded).sortedByDescending { it.updatedAtMillis }
            }?.onFailure { _monthlyReportCloudError.value = it.localizedMessage ?: "تعذر رفع مرجع الجرد الشهري" }
            _monthlyReportCloudBusy.value = false
        }
    }

    fun renameMonthlyReportReference(context: Context, item: CloudMonthlyReportReference, newName: String) {
        if (!mayUseBackups()) { emitBackupPermissionDenied(); return }
        val cleanName = newName.trim().take(120)
        if (cleanName.isBlank()) {
            _monthlyReportCloudError.value = "أدخل اسماً جديداً للتقرير."
            return
        }
        val email = verifiedGoogleEmail.value.trim().ifBlank { item.userEmail }
        if (email.isBlank()) {
            _monthlyReportCloudError.value = "يرجى ربط حساب Google أولاً."
            return
        }
        viewModelScope.launch {
            _monthlyReportCloudBusy.value = true
            _monthlyReportCloudError.value = null
            try {
                val result = executeWithGoogleToken(
                    context = context,
                    email = email,
                    postConsentAction = PendingPostConsentAction.RenameMonthlyReport(email, item, cleanName)
                ) { token ->
                    val sourceJson = cloudBackupRepo.downloadMonthlyReportReference(token, item.id).getOrThrow()
                    val uploaded = cloudBackupRepo.upsertMonthlyReportReference(
                        accessToken = token,
                        accountEmail = email,
                        reportName = cleanName,
                        category = item.category,
                        categoryKey = item.categoryKey,
                        month = item.month,
                        year = item.year,
                        reportJson = sourceJson,
                        revision = org.json.JSONObject(sourceJson).optLong("revision", item.revision)
                    ).getOrThrow()
                    // Keep the original until the renamed copy has been uploaded successfully.
                    cloudBackupRepo.deleteCloudBackup(token, item.id).getOrThrow()
                    Result.success(uploaded)
                }
                result?.onSuccess { renamed ->
                    _monthlyReportCloudReferences.value =
                        (_monthlyReportCloudReferences.value.filterNot { it.id == item.id || (
                            it.categoryKey == renamed.categoryKey && it.month == renamed.month &&
                                it.year == renamed.year && it.name.equals(cleanName, true)
                        ) } + renamed).sortedByDescending { it.updatedAtMillis }
                    _userMessage.emit("تمت إعادة تسمية التقرير السحابي إلى «$cleanName».")
                }?.onFailure { error ->
                    _monthlyReportCloudError.value = error.localizedMessage ?: "تعذرت إعادة تسمية التقرير السحابي."
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _monthlyReportCloudError.value = error.localizedMessage ?: "تعذرت إعادة تسمية التقرير السحابي."
            } finally {
                _monthlyReportCloudBusy.value = false
            }
        }
    }

    fun deleteMonthlyReportReference(context: Context, item: CloudMonthlyReportReference) {
        if (!mayUseBackups()) { emitBackupPermissionDenied(); return }
        val email = verifiedGoogleEmail.value.trim().ifBlank { item.userEmail }
        if (email.isBlank()) {
            _monthlyReportCloudError.value = "يرجى ربط حساب Google أولاً."
            return
        }
        viewModelScope.launch {
            _monthlyReportCloudBusy.value = true
            _monthlyReportCloudError.value = null
            try {
                val result = executeWithGoogleToken(
                    context = context,
                    email = email,
                    postConsentAction = PendingPostConsentAction.DeleteMonthlyReport(email, item)
                ) { token ->
                    cloudBackupRepo.deleteCloudBackup(token, item.id)
                }
                result?.onSuccess {
                    _monthlyReportCloudReferences.value =
                        _monthlyReportCloudReferences.value.filterNot { it.id == item.id }
                    _userMessage.emit("تم حذف مرجع الجرد «${item.name}» من Google Drive.")
                }?.onFailure { error ->
                    _monthlyReportCloudError.value =
                        error.localizedMessage ?: "تعذر حذف مرجع الجرد من Google Drive."
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _monthlyReportCloudError.value =
                    error.localizedMessage ?: "تعذر حذف مرجع الجرد من Google Drive."
            } finally {
                _monthlyReportCloudBusy.value = false
            }
        }
    }

    fun downloadMonthlyReportReference(context: Context, item: CloudMonthlyReportReference) {
        if (!mayUseBackups()) { emitBackupPermissionDenied(); return }
        val email = verifiedGoogleEmail.value.trim().ifBlank { item.userEmail }
        if (email.isBlank()) {
            _monthlyReportCloudError.value = "يرجى ربط حساب Google أولاً."
            return
        }
        viewModelScope.launch {
            _monthlyReportCloudBusy.value = true
            _monthlyReportCloudError.value = null
            _downloadedMonthlyReportJson.value = null
            val result = executeWithGoogleToken(
                context = context,
                email = email,
                postConsentAction = PendingPostConsentAction.DownloadMonthlyReport(email, item)
            ) { token -> cloudBackupRepo.downloadMonthlyReportReference(token, item.id) }
            result?.onSuccess { _downloadedMonthlyReportJson.value = it }
                ?.onFailure { _monthlyReportCloudError.value = it.localizedMessage ?: "تعذر تنزيل تقرير الجرد من Google Drive" }
            _monthlyReportCloudBusy.value = false
        }
    }

    fun clearDownloadedMonthlyReportJson() {
        _downloadedMonthlyReportJson.value = null
    }

    fun createCloudBackup(context: Context, name: String) {
        if (!mayUseBackups()) { emitBackupPermissionDenied(); return }
        val email = verifiedGoogleEmail.value.trim()
        if (email.isBlank()) {
            _cloudAuthError.value = "يرجى إضافة وتأكيد حساب Google أولاً لرفع النسخة السحابية."
            return
        }
        viewModelScope.launch {
            _isCloudBackupBusy.value = true
            _cloudSyncOperationLabel.value = "جاري رفع النسخة السحابية إلى Google Drive ($email)..."
            _cloudAuthError.value = null
            try {
                val cleanName = name.trim().ifBlank { "نسخة_سحابية" }
                val parts = repository.buildCloudBackupParts(cleanName, email)
                val currentOrg = preferences.orgNameFlow.first()

                val res = executeWithGoogleToken(
                    context = context,
                    email = email,
                    postConsentAction = PendingPostConsentAction.CreateBackup(email, cleanName)
                ) { token ->
                    val uploadedParts = mutableListOf<CloudBackupItem>()
                    var uploadFailure: Throwable? = null
                    for (part in parts) {
                        val meta = org.json.JSONObject(part.backupJson)
                        val uploaded = cloudBackupRepo.createCloudBackup(
                            accessToken = token,
                            userEmail = email,
                            name = part.name,
                            orgName = currentOrg,
                            warehouseCount = part.warehouseCount,
                            itemCount = part.itemCount,
                            voucherCount = part.voucherCount,
                            backupJson = part.backupJson,
                            backupSetId = meta.optString("backupSetId"),
                            backupSetTimestamp = meta.optLong("backupSetTimestamp", part.timestamp),
                            backupPartType = meta.optString("backupPartType"),
                            backupPartTitle = meta.optString("backupPartTitle", part.name),
                            backupWarehouseId = meta.optLong("backupWarehouseId", 0L).takeIf { it > 0L },
                            backupWarehouseName = meta.optString("backupWarehouseName"),
                            backupPartIndex = meta.optInt("backupPartIndex", 0),
                            backupPartCount = meta.optInt("backupPartCount", parts.size)
                        )
                        uploaded.onSuccess { uploadedParts.add(it) }
                            .onFailure { uploadFailure = it }
                        if (uploadFailure != null) break
                    }

                    if (uploadFailure != null) {
                        // Do not leave half a backup set visible when one part fails.
                        uploadedParts.forEach { createdPart ->
                            runCatching { cloudBackupRepo.deleteCloudBackup(token, createdPart.id) }
                        }
                        Result.failure(uploadFailure!!)
                    } else {
                        val retained = cloudBackupRepo.retainLatestCloudBackups(
                            accessToken = token,
                            accountEmail = email,
                            keepCount = 5
                        )
                        if (retained.isFailure) Result.failure(retained.exceptionOrNull()!!)
                        else Result.success(uploadedParts)
                    }
                } ?: return@launch

                res.onSuccess { createdParts ->
                    preferences.recordCloudBackupSuccess(
                        email = email,
                        backupName = cleanName,
                        timestampMillis = System.currentTimeMillis()
                    )
                    DailyGoogleDriveBackupWorker.requestImmediate(context)
                    val currentList = (_cloudBackupsState.value as? CloudBackupUiState.Ready)?.backups.orEmpty()
                    val uploadedIds = createdParts.mapTo(mutableSetOf()) { it.id }
                    _cloudBackupsState.value = CloudBackupUiState.Ready(
                        createdParts + currentList.filterNot { it.id in uploadedIds }
                    )
                    notificationManager.notifyOperation(
                        title = "رفع نسخة احتياطية سحابية",
                        details = "تم رفع " + createdParts.size + " ملفات مترابطة ضمن النسخة (" + cleanName + ") إلى Google Drive للحساب (" + email + ")"
                    )
                    _userMessage.emit("تم رفع مجموعة النسخة السحابية (" + cleanName + ") وعدد ملفاتها " + createdParts.size + " بنجاح إلى حساب " + email)
                }.onFailure { err ->
                    _cloudAuthError.value = err.localizedMessage ?: "تعذر رفع النسخة السحابية"
                }
            } finally {
                _isCloudBackupBusy.value = false
                _cloudSyncOperationLabel.value = null
            }
        }
    }

    fun renameCloudBackup(context: Context, item: CloudBackupItem, newName: String) {
        if (!mayUseBackups()) { emitBackupPermissionDenied(); return }
        val email = verifiedGoogleEmail.value.trim()
        if (email.isBlank()) return
        val cleanName = newName.trim()
        if (cleanName.isBlank()) {
            viewModelScope.launch { _userMessage.emit("يرجى إدخال اسم صالح للنسخة السحابية") }
            return
        }
        viewModelScope.launch {
            _isCloudBackupBusy.value = true
            _cloudSyncOperationLabel.value = "جاري تعديل اسم النسخة السحابية..."
            _cloudAuthError.value = null
            try {
                val res = executeWithGoogleToken(
                    context = context,
                    email = email,
                    postConsentAction = PendingPostConsentAction.RenameBackup(email, item, cleanName)
                ) { token ->
                    cloudBackupRepo.renameCloudBackup(token, item.id, cleanName)
                } ?: return@launch

                res.onSuccess {
                    if (lastCloudBackupName.value == item.name) {
                        preferences.recordCloudBackupSuccess(
                            email = email,
                            backupName = cleanName,
                            timestampMillis = lastCloudBackupAt.value.takeIf { it > 0L } ?: System.currentTimeMillis()
                        )
                    }
                    refreshCloudBackupsFromDrive(context, silent = true)
                    _userMessage.emit("تم تعديل اسم النسخة السحابية إلى ($cleanName)")
                }.onFailure { err ->
                    _cloudAuthError.value = err.localizedMessage ?: "تعذر تعديل اسم النسخة السحابية"
                }
            } finally {
                _isCloudBackupBusy.value = false
                _cloudSyncOperationLabel.value = null
            }
        }
    }

    fun restoreCloudBackup(context: Context, item: CloudBackupItem) {
        if (!mayUseBackups()) { emitBackupPermissionDenied(); return }
        val email = verifiedGoogleEmail.value.trim()
        if (email.isBlank()) {
            _cloudAuthError.value = "يرجى إضافة وتأكيد حساب Google أولاً."
            return
        }
        viewModelScope.launch {
            _isCloudBackupBusy.value = true
            _cloudSyncOperationLabel.value = "جاري تنزيل واستعادة مجموعة النسخ (${item.name})..."
            _cloudAuthError.value = null
            try {
                val readyParts = (_cloudBackupsState.value as? CloudBackupUiState.Ready)?.backups.orEmpty()
                val selectedParts = if (item.backupSetId.isBlank()) {
                    listOf(item)
                } else {
                    readyParts.filter { it.backupSetId == item.backupSetId }
                        .sortedBy { it.backupPartIndex.takeIf { index -> index > 0 } ?: Int.MAX_VALUE }
                        .ifEmpty { listOf(item) }
                }

                val jsonRes = if (selectedParts.all { it.backupJson.isNotBlank() }) {
                    Result.success(selectedParts.map { it.backupJson })
                } else {
                    executeWithGoogleToken(
                        context = context,
                        email = email,
                        postConsentAction = PendingPostConsentAction.RestoreBackup(email, item)
                    ) { token ->
                        val downloadedParts = mutableListOf<String>()
                        var downloadFailure: Throwable? = null
                        for (part in selectedParts) {
                            val partResult = if (part.backupJson.isNotBlank()) {
                                Result.success(part.backupJson)
                            } else {
                                cloudBackupRepo.downloadBackupJson(token, part.id)
                            }
                            partResult.onSuccess { downloadedParts.add(it) }
                                .onFailure { downloadFailure = it }
                            if (downloadFailure != null) break
                        }
                        if (downloadFailure != null) Result.failure(downloadFailure!!)
                        else Result.success(downloadedParts)
                    } ?: return@launch
                }

                jsonRes.onSuccess { rawJsonParts ->
                    val ok = repository.restoreBackupSetReplacingExisting(rawJsonParts)
                    if (ok) {
                        notifyAndPropagate(
                            action = DeviceAction.BACKUP_RESTORE,
                            notificationTitle = "استعادة نسخة سحابية",
                            notificationDetails = "تمت استعادة المجموعة المرتبطة بالنسخة (${item.name}) بالكامل"
                        )
                        _userMessage.emit("تمت استعادة مجموعة النسخة السحابية (${item.name}) بالكامل ✓")
                    } else {
                        _userMessage.emit("تعذر قراءة محتوى النسخة السحابية")
                    }
                }.onFailure { err ->
                    _cloudAuthError.value = err.localizedMessage ?: "تعذر تنزيل النسخة السحابية"
                }
            } catch (e: Exception) {
                _userMessage.emit("خطأ أثناء استعادة النسخة السحابية: ${e.localizedMessage}")
            } finally {
                _isCloudBackupBusy.value = false
                _cloudSyncOperationLabel.value = null
            }
        }
    }

    fun deleteCloudBackup(context: Context, item: CloudBackupItem) {
        if (!mayUseBackups()) { emitBackupPermissionDenied(); return }
        val email = verifiedGoogleEmail.value.trim()
        if (email.isBlank()) return
        viewModelScope.launch {
            _isCloudBackupBusy.value = true
            _cloudSyncOperationLabel.value = "جاري حذف النسخة من Google Drive..."
            _cloudAuthError.value = null
            try {
                val res = executeWithGoogleToken(
                    context = context,
                    email = email,
                    postConsentAction = PendingPostConsentAction.DeleteBackup(email, item)
                ) { token ->
                    cloudBackupRepo.deleteCloudBackup(token, item.id)
                } ?: return@launch

                res.onSuccess {
                    val currentList = (_cloudBackupsState.value as? CloudBackupUiState.Ready)?.backups.orEmpty()
                    _cloudBackupsState.value = CloudBackupUiState.Ready(currentList.filterNot { it.id == item.id })
                    notificationManager.notifyOperation(
                        title = "حذف نسخة سحابية",
                        details = "تم حذف النسخة السحابية (${item.name}) نهائياً"
                    )
                    _userMessage.emit("تم حذف النسخة السحابية (${item.name}) بنجاح")
                }.onFailure { err ->
                    _cloudAuthError.value = err.localizedMessage ?: "تعذر حذف النسخة السحابية"
                }
            } finally {
                _isCloudBackupBusy.value = false
                _cloudSyncOperationLabel.value = null
            }
        }
    }

    private sealed interface PendingPostConsentAction {
        data class CreateBackup(val email: String, val backupName: String) : PendingPostConsentAction
        data class ListBackups(val email: String, val silent: Boolean) : PendingPostConsentAction
        data class RenameBackup(val email: String, val item: CloudBackupItem, val newName: String) : PendingPostConsentAction
        data class RestoreBackup(val email: String, val item: CloudBackupItem) : PendingPostConsentAction
        data class DeleteBackup(val email: String, val item: CloudBackupItem) : PendingPostConsentAction
        data class ListMonthlyReports(val email: String) : PendingPostConsentAction
        data class UploadMonthlyReport(val email: String, val reportName: String, val category: String, val categoryKey: String, val month: Int, val year: Int, val reportJson: String) : PendingPostConsentAction
        data class DownloadMonthlyReport(val email: String, val item: CloudMonthlyReportReference) : PendingPostConsentAction
        data class DeleteMonthlyReport(val email: String, val item: CloudMonthlyReportReference) : PendingPostConsentAction
        data class RenameMonthlyReport(val email: String, val item: CloudMonthlyReportReference, val newName: String) : PendingPostConsentAction
    }

    fun runLocalDatabaseCheck() {
        viewModelScope.launch {
            awaitLocalDatabaseStartupReadiness()
            _isRunningDiagnostics.value = true
            try {
                val checks = mutableListOf<DiagnosticCheckItem>()
                val localResult = runCatchingCancellable { repository.getLocalDiagnosticsCounts() }
                localResult.onSuccess { counts ->
                    checks.add(
                        DiagnosticCheckItem(
                            title = "فحص قاعدة البيانات المحلية (Room)",
                            passed = true,
                            detail = "سليمة • مخازن: ${counts.warehouses} | أصناف: ${counts.items} | سندات: ${counts.vouchers} | وحدات متاحة: ${counts.activeSerials} (منصرف: ${counts.disbursedSerials})",
                            status = DiagnosticStatus.PASS
                        )
                    )
                }.onFailure { err ->
                    checks.add(
                        DiagnosticCheckItem(
                            title = "فحص قاعدة البيانات المحلية (Room)",
                            passed = false,
                            detail = "خطأ في الفحص المحلي: ${err.localizedMessage}",
                            status = DiagnosticStatus.FAIL
                        )
                    )
                }

                val cloudResult = runCatchingCancellable {
                    if (isMainDevice.value) cloudSyncEngine.ensureMainWorkspace()
                    cloudSyncEngine.syncOnce()
                }
                checks.add(
                    DiagnosticCheckItem(
                        title = "اتصال الأجهزة عبر Firebase Firestore",
                        passed = cloudResult.isSuccess,
                        detail = cloudResult.fold(
                            onSuccess = {
                                "الاتصال السحابي يعمل؛ لا يحتاج الجهازان إلى نفس شبكة Wi-Fi أو نقطة اتصال."
                            },
                            onFailure = { error ->
                                error.localizedMessage ?: "تعذر الاتصال بـ Firebase. تحقق من الإنترنت وتسجيل الدخول وقواعد Firestore."
                            }
                        ),
                        status = if (cloudResult.isSuccess) DiagnosticStatus.PASS else DiagnosticStatus.WARNING
                    )
                )

                _diagnosticsReport.value = DiagnosticsReport(
                    checkedAtMillis = System.currentTimeMillis(),
                    checks = checks
                )
            } finally {
                _isRunningDiagnostics.value = false
            }
        }
    }

    // 11. Settings Actions
    fun setTheme(theme: AppTheme) {
        viewModelScope.launch { preferences.setTheme(theme) }
    }

    fun setUserName(name: String) {
        viewModelScope.launch { preferences.setUserName(name) }
    }

    fun setOrgName(name: String) {
        viewModelScope.launch { preferences.setOrgName(name) }
    }

    fun savePersonnelRecord(record: PersonnelRecord, onDone: () -> Unit = {}) {
        val existing = personnelRecords.value.firstOrNull { it.id == record.id && it.warehouseId == record.warehouseId }
        val grant = devicePermissions.value.warehousePermissions.firstOrNull { it.warehouseId == record.warehouseId }
        val isOwner = isMainDevice.value || devicePermissions.value.isMainDevice
        val canManage = isOwner || grant?.canAddPersonnel == true
        val canEditArming = isOwner || grant?.canEditPersonnelArming == true
        val showArmedStatusInEditor = isOwner || grant?.showPersonnelArmedStatusInEditor != false
        val showWeaponNumberInEditor = isOwner || grant?.showPersonnelWeaponNumberInEditor != false
        val showWeaponNoteInEditor = isOwner || grant?.showPersonnelWeaponNoteInEditor != false
        if (existing == null && !canManage) {
            viewModelScope.launch { _userMessage.emit("لا تملك صلاحية إضافة فرد إلى مخزن البشرية") }
            return
        }

        // A user without the separate arming grant cannot smuggle weapon fields
        // through the normal personnel edit form.
        val safeRecord = record.copy(
            armedStatus = if (canEditArming && showArmedStatusInEditor) record.armedStatus
                else existing?.armedStatus ?: "غير مسلح",
            weaponNumber = if (canEditArming && showWeaponNumberInEditor) record.weaponNumber
                else existing?.weaponNumber.orEmpty(),
            weaponNote = if (canEditArming && showWeaponNoteInEditor) record.weaponNote
                else existing?.weaponNote.orEmpty()
        )
        val coreChanged = existing == null ||
            existing.personNumber != safeRecord.personNumber ||
            existing.personName != safeRecord.personName ||
            existing.classification != safeRecord.classification ||
            existing.mainUnit != safeRecord.mainUnit ||
            existing.subUnit != safeRecord.subUnit ||
            existing.personStatus != safeRecord.personStatus ||
            existing.statusDate != safeRecord.statusDate ||
            existing.notes != safeRecord.notes
        val armingChanged = existing == null &&
            (safeRecord.armedStatus == "مسلح" || safeRecord.weaponNumber.isNotBlank() || safeRecord.weaponNote.isNotBlank()) ||
            existing != null &&
            (existing.armedStatus != safeRecord.armedStatus || existing.weaponNumber != safeRecord.weaponNumber || existing.weaponNote != safeRecord.weaponNote)
        val action = when {
            existing == null && armingChanged -> DeviceAction.EDIT_PERSONNEL_WITH_ARMING
            existing == null -> DeviceAction.ADD_PERSONNEL
            coreChanged && armingChanged -> DeviceAction.EDIT_PERSONNEL_WITH_ARMING
            coreChanged -> DeviceAction.EDIT_PERSONNEL
            armingChanged -> DeviceAction.EDIT_PERSONNEL_ARMING_ONLY
            else -> DeviceAction.EDIT_PERSONNEL
        }
        if (coreChanged && !canManage) {
            viewModelScope.launch { _userMessage.emit("لا تملك صلاحية تعديل بيانات الفرد الأساسية؛ يمكنك تعديل بيانات التسليح فقط") }
            return
        }
        if (armingChanged && !canEditArming) {
            viewModelScope.launch { _userMessage.emit("لا تملك صلاحية إدخال أو تعديل حالة التسليح ورقم السلاح") }
            return
        }

        checkPermission(
            action = action,
            warehouseIds = setOf(record.warehouseId),
            onDenied = { viewModelScope.launch { _userMessage.emit("لا تملك الصلاحية اللازمة لتنفيذ تعديل بيانات الفرد") } }
        ) {
            viewModelScope.launch {
                try {
                    val saved = repository.savePersonnelRecord(safeRecord)
                    val title = if (existing == null) "إضافة فرد: ${saved.personName}" else "تعديل بيانات الفرد: ${saved.personName}"
                    notifyAndPropagate(
                        action = action,
                        notificationTitle = title,
                        notificationDetails = "رقم الفرد: ${saved.personNumber} | الاسم: ${saved.personName} | الوحدة: ${saved.mainUnit} / ${saved.subUnit} • الوحدة الرئيسية: ${saved.mainUnit}",
                        scopePersonnelMainUnits = setOf(saved.mainUnit).filter { it.isNotBlank() }.toSet(),
                        warehouseIds = setOf(saved.warehouseId)
                    )
                    _userMessage.emit(if (existing == null) "تمت إضافة الفرد ${saved.personName}" else "تم تحديث بيانات الفرد ${saved.personName}")
                    onDone()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    _userMessage.emit(error.localizedMessage ?: "تعذر حفظ بيانات الفرد")
                }
            }
        }
    }

    fun deletePersonnelRecord(record: PersonnelRecord) {
        checkPermission(
            action = DeviceAction.DELETE_PERSONNEL,
            warehouseIds = setOf(record.warehouseId),
            onDenied = { viewModelScope.launch { _userMessage.emit("لا تملك صلاحية حذف بيانات الأفراد في هذا المخزن") } }
        ) {
            viewModelScope.launch {
                try {
                    repository.deletePersonnelRecord(record.id)
                    notifyAndPropagate(
                        action = DeviceAction.DELETE_PERSONNEL,
                        notificationTitle = "حذف الفرد: ${record.personName}",
                        notificationDetails = "تم حذف سجل الفرد رقم ${record.personNumber} من مخزن البشرية • الوحدة الرئيسية: ${record.mainUnit}",
                        warehouseIds = setOf(record.warehouseId),
                        deletedPersonnelIds = setOf(record.id),
                        deletedPersonnelMainUnits = mapOf(record.id to record.mainUnit),
                        scopePersonnelMainUnits = setOf(record.mainUnit).filter { it.isNotBlank() }.toSet()
                    )
                    _userMessage.emit("تم حذف سجل الفرد ${record.personName}")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    _userMessage.emit(error.localizedMessage ?: "تعذر حذف سجل الفرد")
                }
            }
        }
    }

    fun deletePersonnelRecords(
        warehouseId: Long,
        recordIds: Set<Long>,
        onDone: (Boolean) -> Unit = {}
    ) {
        val safeIds = recordIds.filter { it > 0L }.toSet()
        val deletedPersonnelMainUnits = personnelRecords.value
            .filter { it.warehouseId == warehouseId && it.id in safeIds }
            .associate { it.id to it.mainUnit }
        if (safeIds.isEmpty()) {
            onDone(false)
            return
        }
        checkPermission(
            action = DeviceAction.DELETE_PERSONNEL,
            warehouseIds = setOf(warehouseId),
            onDenied = {
                viewModelScope.launch {
                    _userMessage.emit("لا تملك صلاحية حذف بيانات الأفراد في هذا المخزن")
                    onDone(false)
                }
            }
        ) {
            viewModelScope.launch {
                try {
                    val deletedCount = repository.deletePersonnelRecords(warehouseId, safeIds)
                    if (deletedCount > 0) {
                        onDone(true)
                        runCatching {
                            notifyAndPropagate(
                                action = DeviceAction.DELETE_PERSONNEL,
                                notificationTitle = "حذف عدة أفراد من مخزن البشرية",
                                notificationDetails = "تم حذف $deletedCount سجل فرد بعد تحديدها يدوياً من بطاقات الأفراد • الوحدات الرئيسية: ${deletedPersonnelMainUnits.values.filter { it.isNotBlank() }.distinct().joinToString("، ")}",
                                warehouseIds = setOf(warehouseId),
                                deletedPersonnelIds = safeIds,
                                deletedPersonnelMainUnits = deletedPersonnelMainUnits,
                                scopePersonnelMainUnits = deletedPersonnelMainUnits.values.filter { it.isNotBlank() }.toSet()
                            )
                        }.onFailure { syncError ->
                            _lastSyncError.value =
                                "حُذفت السجلات محلياً، وتعذر إرسال إشعار الحذف للمزامنة: " +
                                    (syncError.localizedMessage ?: "خطأ غير معروف")
                        }
                        _userMessage.emit("تم حذف $deletedCount سجل فرد بنجاح")
                    } else {
                        onDone(false)
                        _userMessage.emit("لم يتم العثور على سجلات الأفراد المحددة للحذف")
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    onDone(false)
                    _userMessage.emit(error.localizedMessage ?: "تعذر حذف الأفراد المحددين")
                }
            }
        }
    }

    fun importPersonnelRows(
        warehouseId: Long,
        rows: List<PersonnelRecord>,
        fieldsToCorrect: Set<String>? = null,
        onDone: (PersonnelImportResult) -> Unit = {}
    ) {
        val grant = devicePermissions.value.warehousePermissions.firstOrNull { it.warehouseId == warehouseId }
        val isOwner = isMainDevice.value || devicePermissions.value.isMainDevice
        val canManage = isOwner || grant?.canAddPersonnel == true
        val canCorrect = isOwner || grant?.canCorrectPersonnelExcel == true
        val canCorrectArming = isOwner || grant?.canCorrectPersonnelArmingExcel == true
        val armingFields = setOf("armedStatus", "weaponNumber", "weaponNote")
        val selectedFields = fieldsToCorrect.orEmpty()
        val includesArming = selectedFields.any { it in armingFields }
        val includesCore = selectedFields.any { it !in armingFields }

        val action = when {
            fieldsToCorrect == null && canCorrectArming && rows.any { it.armedStatus == "مسلح" || it.weaponNumber.isNotBlank() } ->
                DeviceAction.EDIT_PERSONNEL_WITH_ARMING
            fieldsToCorrect == null -> DeviceAction.ADD_PERSONNEL
            includesArming && includesCore -> DeviceAction.CORRECT_PERSONNEL_EXCEL_WITH_ARMING
            includesArming -> DeviceAction.CORRECT_PERSONNEL_ARMING_EXCEL
            else -> DeviceAction.CORRECT_PERSONNEL_EXCEL
        }
        if (fieldsToCorrect == null && !canManage) {
            viewModelScope.launch { _userMessage.emit("لا تملك صلاحية استيراد سجلات الأفراد") }
            return
        }
        if (fieldsToCorrect != null && selectedFields.isEmpty()) {
            viewModelScope.launch { _userMessage.emit("اختر عموداً واحداً على الأقل للتصحيح") }
            return
        }
        if (includesCore && !canCorrect) {
            viewModelScope.launch { _userMessage.emit("لا تملك صلاحية تصحيح بيانات الأفراد من Excel") }
            return
        }
        if (includesArming && !canCorrectArming) {
            viewModelScope.launch { _userMessage.emit("لا تملك صلاحية تصحيح حالة التسليح ورقم السلاح من Excel") }
            return
        }

        // Strip weapon data from a standard import whenever the separate permission
        // is absent; the person-number key remains mandatory for every correction.
        val safeRows = if (fieldsToCorrect == null && !canCorrectArming) {
            rows.map { it.copy(armedStatus = "غير مسلح", weaponNumber = "", weaponNote = "") }
        } else rows

        checkPermission(
            action = action,
            warehouseIds = setOf(warehouseId),
            onDenied = { viewModelScope.launch { _userMessage.emit("لا تملك الصلاحية اللازمة لاستيراد أو تصحيح هذه الحقول") } }
        ) {
            viewModelScope.launch {
                try {
                    _excelImportProgress.value = 0
                    val result = repository.importPersonnelRecords(
                        warehouseId = warehouseId,
                        importedRows = safeRows,
                        fieldsToCorrect = fieldsToCorrect,
                        onProgress = { percentage -> _excelImportProgress.value = percentage }
                    )
                    _excelImportProgress.value = 100
                    delay(250L)
                    notifyAndPropagate(
                        action = action,
                        notificationTitle = if (fieldsToCorrect == null) "استيراد بيانات الأفراد" else "تصحيح بيانات الأفراد",
                        notificationDetails = "تمت إضافة ${result.inserted} وتحديث ${result.updated} ولم يُعثر على ${result.notFound} رقم فرد",
                        warehouseIds = setOf(warehouseId)
                    )
                    _userMessage.emit("اكتمل الاستيراد: إضافة ${result.inserted}، تحديث ${result.updated}، أرقام غير موجودة ${result.notFound}")
                    onDone(result)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    _userMessage.emit(error.localizedMessage ?: "تعذر استيراد بيانات الأفراد")
                } finally {
                    _excelImportProgress.value = null
                }
            }
        }
    }

    fun authorizePersonnelReportExport(
        warehouseId: Long,
        armingOnly: Boolean,
        onAllowed: () -> Unit
    ) {
        val action = if (armingOnly) DeviceAction.SAVE_PERSONNEL_ARMING_REPORT else DeviceAction.SAVE_PERSONNEL_REPORT
        val deniedMessage = if (armingOnly) {
            "لا تملك صلاحية حفظ تقرير التسليح"
        } else {
            "لا تملك صلاحية حفظ تقارير البشرية"
        }
        // Reports are rendered entirely on-device. Check the cached device grant locally
        // so preview, PDF and Excel export remain available without an Internet connection.
        checkPermission(
            action = action,
            warehouseIds = setOf(warehouseId),
            onDenied = { viewModelScope.launch { _userMessage.emit(deniedMessage) } },
            onAllowed = onAllowed
        )
    }

    fun savePersonnelLookupOption(
        warehouseId: Long,
        optionType: String,
        name: String
    ) {
        if (!isMainDevice.value) {
            viewModelScope.launch { _userMessage.emit("إدارة قوائم البشرية متاحة للمستخدم الرئيسي فقط") }
            return
        }
        viewModelScope.launch {
            try {
                repository.savePersonnelLookupOption(warehouseId, optionType, name)
                notifyAndPropagate(
                    action = DeviceAction.EDIT_INVENTORY,
                    notificationTitle = "تحديث قائمة البشرية",
                    notificationDetails = "تمت إضافة خيار $name إلى قائمة ${optionTypeLabelForPersonnel(optionType)}",
                    warehouseIds = setOf(warehouseId)
                )
                _userMessage.emit("تم حفظ الخيار $name")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _userMessage.emit(error.localizedMessage ?: "تعذر إضافة الخيار")
            }
        }
    }

    fun deletePersonnelLookupOption(option: PersonnelLookupOption) {
        if (!isMainDevice.value) {
            viewModelScope.launch { _userMessage.emit("إدارة قوائم البشرية متاحة للمستخدم الرئيسي فقط") }
            return
        }
        viewModelScope.launch {
            try {
                repository.deletePersonnelLookupOption(option)
                notifyAndPropagate(
                    action = DeviceAction.EDIT_INVENTORY,
                    notificationTitle = "حذف خيار من قوائم البشرية",
                    notificationDetails = "تم حذف الخيار ${option.name}",
                    warehouseIds = setOf(option.warehouseId),
                    deletedPersonnelOptionIds = setOf(option.id)
                )
                _userMessage.emit("تم حذف الخيار ${option.name}")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _userMessage.emit(error.localizedMessage ?: "تعذر حذف الخيار")
            }
        }
    }

    fun setPersonnelOutsideLimit(warehouseId: Long, mainUnit: String, percentage: Int?) {
        if (!isMainDevice.value) {
            viewModelScope.launch { _userMessage.emit("تعديل حدود نسبة الخارج متاح للمستخدم الرئيسي فقط") }
            return
        }
        val unit = mainUnit.trim()
        if (unit.isBlank()) return
        viewModelScope.launch {
            try {
                val separator = '\u001F'
                val existing = personnelLookupOptions.value.filter { option ->
                    option.warehouseId == warehouseId &&
                        option.optionType == "OUTSIDE_LIMIT" &&
                        option.name.substringBefore(separator, option.name).trim() == unit
                }
                existing.forEach { repository.deletePersonnelLookupOption(it) }
                val safePercentage = percentage?.coerceIn(0, 100)
                if (safePercentage != null) {
                    repository.savePersonnelLookupOption(
                        warehouseId = warehouseId,
                        optionType = "OUTSIDE_LIMIT",
                        name = "$unit$separator$safePercentage"
                    )
                }
                notifyAndPropagate(
                    action = DeviceAction.EDIT_INVENTORY,
                    notificationTitle = "تحديث حد نسبة الخارج",
                    notificationDetails = if (safePercentage == null) {
                        "تم إلغاء حد نسبة الخارج للوحدة $unit"
                    } else {
                        "تم تحديد الحد المسموح للخارج في $unit بنسبة $safePercentage%"
                    },
                    warehouseIds = setOf(warehouseId),
                    deletedPersonnelOptionIds = existing.map { it.id }.toSet()
                )
                _userMessage.emit(
                    if (safePercentage == null) "تم إلغاء حد نسبة الخارج للوحدة $unit"
                    else "تم حفظ حد الخارج للوحدة $unit: $safePercentage%"
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _userMessage.emit(error.localizedMessage ?: "تعذر تحديث حد نسبة الخارج")
            }
        }
    }

    private fun optionTypeLabelForPersonnel(type: String): String = when (type) {
        "MAIN_UNIT" -> "الوحدة الرئيسية"
        "SUB_UNIT" -> "الوحدة الفرعية"
        "PERSON_STATUS" -> "حالة الفرد"
        "RANK" -> "الرتبة"
        "OUTSIDE_LIMIT" -> "حد نسبة الخارج"
        else -> type
    }

    // Item Unit Serial Tracking
    fun getSerialsForWarehouseItem(warehouseId: Long, itemId: Long): kotlinx.coroutines.flow.Flow<List<ItemUnitSerialRecord>> {
        return repository.getSerialsForWarehouseItem(warehouseId, itemId)
    }

    suspend fun getSerialsList(warehouseId: Long, itemId: Long): List<ItemUnitSerialRecord> {
        return repository.getSerialsList(warehouseId, itemId)
    }

    suspend fun getExcludedSerialsList(warehouseId: Long, itemId: Long): List<ItemUnitSerialRecord> {
        return repository.getExcludedSerialsList(warehouseId, itemId)
    }

    suspend fun getAllExcludedSerialsForWarehouse(warehouseId: Long): List<ItemUnitSerialRecord> {
        return repository.getAllExcludedSerialsForWarehouse(warehouseId)
    }

    fun excludeSerialUnits(
        warehouseId: Long,
        itemId: Long,
        serialRecordIds: Set<Long>,
        exclusionDate: String,
        exclusionReason: String,
        attachmentsJson: String,
        onDone: (List<ItemUnitSerialRecord>) -> Unit = {}
    ) {
        if (serialRecordIds.isEmpty()) return
        if (exclusionReason.isBlank()) {
            viewModelScope.launch {
                _userMessage.emit("تحذير: يجب إدخال سبب الاستبعاد قبل نقل الوحدات إلى المستبعدات")
            }
            return
        }
        runAuthorizedAction(
            action = DeviceAction.EXCLUDE_SERIAL_UNITS,
            warehouseIds = setOf(warehouseId),
            deniedMessage = "لا تملك صلاحية نقل الوحدات إلى المستبعدات في هذا المخزن"
        ) {
            try {
                val itemName = items.value.firstOrNull { it.id == itemId }?.name ?: "الصنف"
                val warehouseName = warehouses.value.firstOrNull { it.id == warehouseId }?.name ?: "المخزن"
                val (excluded, adjustmentId) = app.supabaseSyncEngine.withLocalSerialMutation {
                    val beforeRows = repository.getSerialsList(warehouseId, itemId)
                    val selectedBefore = beforeRows.filter { it.id in serialRecordIds }.associateBy { it.id }
                    val (changedRows, generatedAdjustmentId) = repository.excludeSerialUnits(
                        warehouseId = warehouseId,
                        itemId = itemId,
                        serialRecordIds = serialRecordIds,
                        exclusionDate = exclusionDate,
                        exclusionReason = exclusionReason,
                        attachmentsJson = attachmentsJson,
                        actorName = userName.value.ifBlank { "مستخدم التطبيق" },
                        actorDeviceName = if (isMainDevice.value) "الجهاز الرئيسي" else deviceName.value.ifBlank { "الجهاز الفرعي" }
                    )
                    val changes = changedRows.mapNotNull { after ->
                        selectedBefore[after.id]?.let { before -> SerialRecordChange(before = before, after = after) }
                    }
                    if (changes.isNotEmpty()) {
                        queueSerialChangesAndAudit(
                            changes = changes,
                            operationType = "EXCLUDE_SERIALS",
                            titleOverride = "استبعاد وحدات: $itemName",
                            detailsPrefix = "تم نقل ${changes.sumOf { it.after.quantity.coerceAtLeast(0) }} وحدة إلى المستبعدات"
                        )
                    }
                    changedRows to generatedAdjustmentId
                }
                requestSerialCloudSync()
                val excludedQuantity = excluded.sumOf { it.quantity.coerceAtLeast(0) }
                val details = "تم استبعاد $excludedQuantity وحدة من الصنف $itemName في $warehouseName بتاريخ $exclusionDate. السبب: $exclusionReason"
                val voucherQueued = adjustmentId?.let {
                    queueGeneratedStockVoucher(
                        voucherId = it,
                        operationType = "EXCLUDE_SERIALS",
                        title = "استبعاد وحدات من $itemName",
                        details = details
                    )
                } ?: false
                notifyAndPropagate(
                    action = DeviceAction.EXCLUDE_SERIAL_UNITS,
                    cloudAuditViaVoucherEvent = voucherQueued,
                    notificationTitle = "استبعاد وحدات: $itemName",
                    notificationDetails = details,
                    warehouseIds = setOf(warehouseId),
                    targetItemIds = setOf(itemId)
                )
                _userMessage.emit("تم نقل $excludedQuantity وحدة إلى المستبعدات وتحديث رصيد المخزن")
                onDone(excluded)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _userMessage.emit(error.localizedMessage ?: "تعذر استبعاد الوحدات المحددة")
            }
        }
    }

    fun restoreExcludedSerialUnits(
        warehouseId: Long,
        itemId: Long,
        serialRecordIds: Set<Long>,
        onDone: (List<ItemUnitSerialRecord>) -> Unit = {}
    ) {
        if (serialRecordIds.isEmpty()) return
        runAuthorizedAction(
            action = DeviceAction.RESTORE_EXCLUDED_ITEMS,
            warehouseIds = setOf(warehouseId),
            deniedMessage = "لا تملك صلاحية إعادة الوحدات من المستبعدات إلى الفعلي"
        ) {
            try {
                val itemName = items.value.firstOrNull { it.id == itemId }?.name ?: "الصنف"
                val warehouseName = warehouses.value.firstOrNull { it.id == warehouseId }?.name ?: "المخزن"
                val (restored, adjustmentId) = app.supabaseSyncEngine.withLocalSerialMutation {
                    val beforeRows = repository.getExcludedSerialsList(warehouseId, itemId)
                    val selectedBefore = beforeRows.filter { it.id in serialRecordIds }.associateBy { it.id }
                    val (changedRows, generatedAdjustmentId) = repository.restoreExcludedSerialUnits(
                        warehouseId = warehouseId,
                        itemId = itemId,
                        serialRecordIds = serialRecordIds,
                        actorName = userName.value.ifBlank { "مستخدم التطبيق" },
                        actorDeviceName = if (isMainDevice.value) "الجهاز الرئيسي" else deviceName.value.ifBlank { "الجهاز الفرعي" }
                    )
                    val changes = changedRows.mapNotNull { after ->
                        selectedBefore[after.id]?.let { before -> SerialRecordChange(before = before, after = after) }
                    }
                    if (changes.isNotEmpty()) {
                        queueSerialChangesAndAudit(
                            changes = changes,
                            operationType = "RESTORE_EXCLUDED_ITEMS",
                            titleOverride = "إعادة وحدات إلى الفعلي: $itemName",
                            detailsPrefix = "تمت إعادة ${changes.sumOf { it.after.quantity.coerceAtLeast(0) }} وحدة إلى المخزون الفعلي"
                        )
                    }
                    changedRows to generatedAdjustmentId
                }
                requestSerialCloudSync()
                val restoredQuantity = restored.sumOf { it.quantity.coerceAtLeast(0) }
                val details = "تمت إعادة $restoredQuantity وحدة من المستبعدات إلى الفعلي في الصنف $itemName داخل $warehouseName"
                val voucherQueued = adjustmentId?.let {
                    queueGeneratedStockVoucher(
                        voucherId = it,
                        operationType = "RESTORE_EXCLUDED_ITEMS",
                        title = "إعادة وحدات إلى الفعلي: $itemName",
                        details = details
                    )
                } ?: false
                notifyAndPropagate(
                    action = DeviceAction.RESTORE_EXCLUDED_ITEMS,
                    cloudAuditViaVoucherEvent = voucherQueued,
                    notificationTitle = "إعادة وحدات إلى الفعلي: $itemName",
                    notificationDetails = details,
                    warehouseIds = setOf(warehouseId),
                    targetItemIds = setOf(itemId)
                )
                _userMessage.emit("تمت إعادة $restoredQuantity وحدة إلى الفعلي وتحديث رصيد المخزن")
                onDone(restored)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _userMessage.emit(error.localizedMessage ?: "تعذرت إعادة الوحدات إلى الفعلي")
            }
        }
    }

    suspend fun getNextStartUnitIndex(warehouseId: Long, itemId: Long): Int {
        return repository.getNextStartUnitIndex(warehouseId, itemId)
    }

    suspend fun ensureSerialUnitsForStock(
        warehouseId: Long,
        itemId: Long,
        expectedCount: Int
    ): List<ItemUnitSerialRecord> {
        val result = repository.ensureSerialUnitsForStock(warehouseId, itemId, expectedCount)
        // Entry-time reconciliation is an internal maintenance change, not a user
        // operation. Sync the exact serial delta (including deletion tombstones) without
        // adding an activity-log row or generating a notification.
        if (result.changed) {
            try {
                app.supabaseSyncEngine.enqueueEntitySnapshot(
                    operationType = "SERIAL_RECONCILIATION",
                    warehouseIds = setOf(warehouseId),
                    targetItemIds = setOf(itemId),
                    targetVoucherIds = emptySet(),
                    deletedSerialRecords = result.deletedRecords,
                    title = "",
                    details = "",
                    actorName = userName.value.ifBlank { "مستخدم التطبيق" },
                    deviceName = if (isMainDevice.value) "الجهاز الرئيسي" else deviceName.value.ifBlank { "الجهاز الفرعي" }
                )
                requestSerialCloudSync()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _lastSyncError.value =
                    "تمت مراجعة الوحدات وحفظها محلياً، وتعذر إدراج التغيير في المزامنة: ${error.localizedMessage ?: error.javaClass.simpleName}"
            }
        }
        return result.records
    }

    suspend fun ensureSerialUnitsForWarehouseStock(
        warehouseId: Long,
        expectedCounts: Collection<Pair<Long, Int>>
    ) {
        if (expectedCounts.isEmpty()) return
        try {
            val results = repository.ensureSerialUnitsForWarehouseStock(warehouseId, expectedCounts)
            val changedResults = results.filterValues { it.changed }
            if (changedResults.isEmpty()) return

            app.supabaseSyncEngine.enqueueEntitySnapshot(
                operationType = "SERIAL_RECONCILIATION",
                warehouseIds = setOf(warehouseId),
                targetItemIds = changedResults.keys,
                targetVoucherIds = emptySet(),
                deletedSerialRecords = changedResults.values.flatMap { it.deletedRecords },
                title = "",
                details = "",
                actorName = userName.value.ifBlank { "مستخدم التطبيق" },
                deviceName = if (isMainDevice.value) "الجهاز الرئيسي" else deviceName.value.ifBlank { "الجهاز الفرعي" }
            )
            requestSerialCloudSync()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            _lastSyncError.value =
                "تمت مراجعة صفوف الوحدات محلياً، وتعذر إدراج التغييرات في المزامنة: ${error.localizedMessage ?: error.javaClass.simpleName}"
        }
    }

    private fun buildDeletedSerialArchiveDetails(
        archiveType: String,
        targetSection: String,
        restoreQuantity: Double,
        message: String,
        records: List<ItemUnitSerialRecord>,
        warehouseIdOverride: Long? = null,
        itemIdOverride: Long? = null
    ): String = JSONObject().apply {
        put("archiveType", archiveType)
        put("targetSection", targetSection)
        put("warehouseId", warehouseIdOverride ?: records.firstOrNull()?.warehouseId ?: -1L)
        val archiveItemId = itemIdOverride ?: records.firstOrNull()?.itemId ?: -1L
        put("itemId", archiveItemId)
        put("itemName", items.value.firstOrNull { it.id == archiveItemId }?.name.orEmpty())
        put("restoreQuantity", restoreQuantity)
        put("message", message)
        put("rows", JSONArray().apply {
            records.forEach { row ->
                put(JSONObject().apply {
                    put("id", row.id)
                    put("warehouseId", row.warehouseId)
                    put("itemId", row.itemId)
                    put("unitIndex", row.unitIndex)
                    put("quantity", row.quantity)
                    put("serialNumber", row.serialNumber)
                    put("subUnit", row.subUnit)
                    put("status", row.status)
                    put("statusDate", row.statusDate)
                    put("fuelTypeOverride", row.fuelTypeOverride)
                    put("fuelTankCapacityOverride", row.fuelTankCapacityOverride ?: JSONObject.NULL)
                    put("notes", row.notes)
                    put("disbursedVoucherId", row.disbursedVoucherId ?: JSONObject.NULL)
                    put("updatedAt", row.updatedAt)
                    put("isExcluded", row.isExcluded)
                    put("exclusionDate", row.exclusionDate)
                    put("exclusionReason", row.exclusionReason)
                    put("exclusionAttachmentsJson", row.exclusionAttachmentsJson)
                    put("receiverNameOverride", row.receiverNameOverride ?: JSONObject.NULL)
                    put("inwardVoucherId", row.inwardVoucherId ?: JSONObject.NULL)
                })
            }
        })
    }.toString()

    private fun parseDeletedSerialArchive(payload: JSONObject): List<ItemUnitSerialRecord> {
        val rows = payload.optJSONArray("rows")
            ?: throw IllegalArgumentException("سجل الحذف لا يحتوي على نسخة من بيانات الصفوف")
        return (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            fun nullableLong(key: String): Long? = if (row.isNull(key)) null else row.optLong(key)
            fun nullableDouble(key: String): Double? = if (row.isNull(key)) null else row.optDouble(key)
            fun nullableString(key: String): String? = if (row.isNull(key)) null else row.optString(key)
            ItemUnitSerialRecord(
                id = row.optLong("id"),
                warehouseId = row.optLong("warehouseId"),
                itemId = row.optLong("itemId"),
                unitIndex = row.optInt("unitIndex"),
                quantity = row.optInt("quantity", 1).coerceAtLeast(1),
                serialNumber = row.optString("serialNumber"),
                subUnit = row.optString("subUnit"),
                status = row.optString("status", "موجود"),
                statusDate = row.optString("statusDate"),
                fuelTypeOverride = row.optString("fuelTypeOverride"),
                fuelTankCapacityOverride = nullableDouble("fuelTankCapacityOverride"),
                notes = row.optString("notes"),
                disbursedVoucherId = nullableLong("disbursedVoucherId"),
                updatedAt = row.optLong("updatedAt"),
                isExcluded = row.optBoolean("isExcluded"),
                exclusionDate = row.optString("exclusionDate"),
                exclusionReason = row.optString("exclusionReason"),
                exclusionAttachmentsJson = row.optString("exclusionAttachmentsJson", "[]"),
                receiverNameOverride = nullableString("receiverNameOverride"),
                inwardVoucherId = nullableLong("inwardVoucherId")
            )
        }
    }

    fun restoreDeletedSerialArchive(log: OperationAuditLog, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            try {
                val payload = JSONObject(log.details)
                val archiveType = payload.optString("archiveType")
                val targetSection = payload.optString("targetSection")
                require(archiveType in setOf("DELETED_WAREHOUSE_ITEM_ROW", "DELETED_WAREHOUSE_SERIAL_ROWS")) {
                    "هذه العملية لا تحتوي على نسخة صفوف قابلة للاستعادة"
                }
                val warehouseId = payload.optLong("warehouseId", -1L)
                val itemId = payload.optLong("itemId", -1L)
                require(warehouseId > 0L && itemId > 0L) { "بيانات المخزن أو الصنف في سجل الحذف غير صحيحة" }
                val records = parseDeletedSerialArchive(payload)
                val restoreQuantity = payload.optDouble("restoreQuantity", 0.0)
                val targetAction = DeviceAction.RESTORE_DELETED_ROWS
                runAuthorizedAction(
                    action = targetAction,
                    warehouseIds = setOf(warehouseId),
                    deniedMessage = "لا تملك صلاحية استعادة الصفوف المحذوفة في هذا المخزن"
                ) {
                    viewModelScope.launch {
                        try {
                            val actor = userName.value.ifBlank { "مستخدم التطبيق" }
                            val actorDevice = if (isMainDevice.value) "الجهاز الرئيسي"
                                else deviceName.value.ifBlank { "الجهاز الفرعي" }
                            val (restored, adjustmentId) = repository.restoreDeletedSerialRows(
                                warehouseId = warehouseId,
                                itemId = itemId,
                                deletedRecords = records,
                                targetSection = targetSection,
                                restoreQuantity = restoreQuantity,
                                requireRemovedMembership = archiveType == "DELETED_WAREHOUSE_ITEM_ROW",
                                actorName = actor,
                                actorDeviceName = actorDevice
                            )
                            val itemName = items.value.firstOrNull { it.id == itemId }?.name ?: "الصنف"
                            val warehouseName = warehouses.value.firstOrNull { it.id == warehouseId }?.name ?: "المخزن"
                            val details = when {
                                archiveType == "DELETED_WAREHOUSE_ITEM_ROW" && restoreQuantity > 0.0001 ->
                                    "تمت استعادة الصنف ($itemName) إلى جدول ($warehouseName) وإعادة رصيده السابق بمقدار $restoreQuantity."
                                archiveType == "DELETED_WAREHOUSE_ITEM_ROW" ->
                                    "تمت إعادة إظهار الصنف ($itemName) في جدول ($warehouseName) مع الاحتفاظ بالرصيد والبيانات دون تغيير."
                                targetSection == "ACTIVE" ->
                                    "تمت استعادة ${restored.size} صفاً للصنف ($itemName) إلى المخزون الفعلي في ($warehouseName)، وأضيف إلى الرصيد مقدار $restoreQuantity."
                                else ->
                                    "تمت استعادة ${restored.size} صفاً للصنف ($itemName) إلى قائمة المستبعدات في ($warehouseName) دون تغيير الرصيد الفعلي."
                            }
                            val voucherQueued = adjustmentId?.let {
                                queueGeneratedStockVoucher(
                                    voucherId = it,
                                    operationType = "ADJUST_STOCK",
                                    title = "استعادة صفوف محذوفة: $itemName",
                                    details = details
                                )
                            } ?: false
                            deleteOperationLogs(listOf(log.id))
                            notifyAndPropagate(
                                action = targetAction,
                                cloudAuditViaVoucherEvent = voucherQueued,
                                notificationTitle = "استعادة صفوف محذوفة: $itemName",
                                notificationDetails = details,
                                warehouseIds = setOf(warehouseId),
                                targetItemIds = setOf(itemId)
                            )
                            requestSerialCloudSync()
                            _userMessage.emit(
                                if (archiveType == "DELETED_WAREHOUSE_ITEM_ROW") "تمت إعادة الصنف إلى جدول المخزن بنجاح"
                                else "تمت استعادة ${restored.size} صفاً بنجاح"
                            )
                            onDone()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            _userMessage.emit(error.localizedMessage ?: "تعذرت استعادة الصفوف المحذوفة")
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _userMessage.emit(error.localizedMessage ?: "تعذر قراءة سجل الحذف")
            }
        }
    }

    fun deleteSerialUnits(
        warehouseId: Long,
        itemId: Long,
        serialRecordIds: Set<Long>,
        operationContext: String = "",
        relatedDeletedItemNames: List<String> = emptyList(),
        onDone: (SerialUnitDeletionResult) -> Unit = {}
    ) {
        if (serialRecordIds.isEmpty()) return
        viewModelScope.launch {
            try {
                val item = items.value.firstOrNull { it.id == itemId }
                val itemName = item?.name?.takeIf { it.isNotBlank() } ?: "صنف"
                val itemNames = (relatedDeletedItemNames + itemName)
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
                val warehouseName = warehouses.value.firstOrNull { it.id == warehouseId }?.name ?: "المخزن"
                val result = repository.deleteSerialUnitsAndReduceStock(
                    warehouseId = warehouseId,
                    itemId = itemId,
                    serialRecordIds = serialRecordIds,
                    reasonNote = "حذف الصفوف المحددة نهائياً من جدول المخزن",
                    actorName = userName.value.ifBlank { "مستخدم التطبيق" },
                    actorDeviceName = if (isMainDevice.value) "الجهاز الرئيسي" else deviceName.value.ifBlank { "الجهاز الفرعي" },
                    relatedDeletedItemNames = itemNames,
                    deletionBatchId = operationContext
                )
                val deletedQuantity = result.deletedRecords.sumOf { it.quantity.coerceAtLeast(0) }.toDouble()
                val remainingQuantity = repository.getWarehouseItemStockQty(warehouseId, itemId)
                val namesSummary = itemNames.joinToString("، ")
                val details = "تم حذف $itemName من ($warehouseName). " +
                    "الكمية المحذوفة: ${deletedQuantity.toInt()} ${item?.unit ?: "حبة"}، " +
                    "والكمية المتبقية بعد الحذف: ${remainingQuantity.toInt()}. " +
                    if (itemNames.size > 1) "الأصناف التي شملها التحديد: $namesSummary." else ""
                if (result.adjustmentVoucherId != null) {
                    queueGeneratedStockVoucher(
                        voucherId = result.adjustmentVoucherId,
                        operationType = "REMOVE_ITEM_FROM_WAREHOUSE",
                        title = "حذف صنف من المخزن: $namesSummary",
                        details = details,
                        notifyOnRemote = false
                    )
                }
                // Keep only item names, deleted quantity and remaining balance.
                // Deleted unit identifiers and their serial metadata are not archived.
                val auditDetails = JSONObject()
                    .put("kind", "WAREHOUSE_ITEM_DELETION")
                    .put("warehouseId", warehouseId)
                    .put("warehouseName", warehouseName)
                    .put("itemId", itemId)
                    .put("itemName", itemName)
                    .put("category", item?.category.orEmpty())
                    .put("deletedQuantity", deletedQuantity)
                    .put("remainingQuantity", remainingQuantity)
                    .put("itemNames", JSONArray().apply { itemNames.forEach { put(it) } })
                    .put("deletionBatchId", operationContext)
                    .toString()
                repository.recordOperation(
                    OperationAuditLog(
                        actorName = userName.value.ifBlank { "مستخدم التطبيق" },
                        deviceName = if (isMainDevice.value) "الجهاز الرئيسي" else deviceName.value.ifBlank { "الجهاز الفرعي" },
                        operationType = "DELETED_WAREHOUSE_ITEM_ROW",
                        title = if (itemNames.size > 1) "حذف أصناف من جدول المخزن: $namesSummary"
                            else "حذف صف من صنف: $itemName",
                        details = auditDetails
                    )
                )
                // Only ID-based deletion tombstones are sent to linked devices.
                // Serial numbers, statuses, notes and receiver metadata are not retained.
                notifyAndPropagate(
                    action = DeviceAction.ADJUST_STOCK,
                    cloudAuditViaVoucherEvent = true,
                    notificationTitle = "حذف صفوف من الصنف: $namesSummary",
                    notificationDetails = details,
                    warehouseIds = setOf(warehouseId),
                    targetItemIds = setOf(itemId),
                    deletedSerialRecords = result.deletedRecords,
                    persistLocalAuditLog = false,
                    auditOperationTypeOverride = "DELETED_WAREHOUSE_ITEM_ROW",
                    auditDetailsOverride = auditDetails,
                    includeTargetItemNames = false
                )
                _userMessage.emit(
                    "تم حذف ${deletedQuantity.toInt()} وحدة من $itemName؛ والمتبقي ${remainingQuantity.toInt()}"
                )
                onDone(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _userMessage.emit(error.localizedMessage ?: "تعذر حذف الصفوف المحددة نهائياً")
            }
        }
    }

    suspend fun findDuplicateSerialNumbers(): List<DuplicateSerialGroup> {
        val accessibleWarehouseIds = warehouses.value.map { it.id }.toSet()
        val allowed = if (devicePermissions.value.isMainDevice ||
            (devicePermissions.value.canViewAllWarehouses && devicePermissions.value.warehousePermissions.isEmpty())
        ) null else accessibleWarehouseIds
        return repository.findDuplicateSerialNumberGroups(allowed)
    }

    private suspend fun findChangedSerialRecords(serials: List<ItemUnitSerialRecord>): List<SerialRecordChange> {
        if (serials.isEmpty()) return emptyList()
        // Existing row IDs are globally unique. Read only the rows being edited rather
        // than materializing every serial unit for each affected item on every save.
        val existingById = repository.getSerialRecordsByIds(
            serials.mapNotNull { it.id.takeIf { id -> id > 0L } }
        ).associateBy { it.id }
        return serials.mapNotNull { candidate ->
            // A unit's database ID is its identity. Never match a new row or a missing ID
            // to another unit merely because the visible sequence number is the same.
            val old = candidate.id.takeIf { it > 0L }?.let(existingById::get)
            val changed = old == null ||
                old.unitIndex != candidate.unitIndex ||
                old.quantity != candidate.quantity ||
                old.serialNumber != candidate.serialNumber ||
                old.subUnit != candidate.subUnit ||
                old.status != candidate.status ||
                old.statusDate != candidate.statusDate ||
                old.fuelTypeOverride != candidate.fuelTypeOverride ||
                old.fuelTankCapacityOverride != candidate.fuelTankCapacityOverride ||
                old.notes != candidate.notes ||
                old.receiverNameOverride != candidate.receiverNameOverride ||
                old.inwardVoucherId != candidate.inwardVoucherId ||
                old.isExcluded != candidate.isExcluded ||
                old.exclusionDate != candidate.exclusionDate ||
                old.exclusionReason != candidate.exclusionReason ||
                old.exclusionAttachmentsJson != candidate.exclusionAttachmentsJson
            if (changed) SerialRecordChange(before = old, after = candidate) else null
        }
    }

    /**
     * Save serial edits and persist their cloud outbox snapshot before releasing the
     * same mutex used by cloud snapshot application. This prevents an in-flight sync
     * from applying its older download after the local save but before the edit is queued.
     */
    suspend fun saveSerialsAndGet(serials: List<ItemUnitSerialRecord>): List<ItemUnitSerialRecord> {
        val (saved, hasPendingCloudChange) = app.supabaseSyncEngine.withLocalSerialMutation {
            val changed = findChangedSerialRecords(serials)
            repository.validateUniqueSerialNumbers(changed.map { it.after })
            val persisted = repository.saveSerialsAndReturn(serials)
            val changedIds = changed.map { it.after.id }.filter { it > 0L }.toSet()
            val changedKeys = changed.map { Triple(it.after.warehouseId, it.after.itemId, it.after.unitIndex) }.toSet()
            val changedById = changed.filter { it.after.id > 0L }.associateBy { it.after.id }
            val changedByKey = changed.associateBy {
                Triple(it.after.warehouseId, it.after.itemId, it.after.unitIndex)
            }
            val persistedChanges = persisted.mapNotNull { row ->
                val key = Triple(row.warehouseId, row.itemId, row.unitIndex)
                val tracked = changedById[row.id] ?: changedByKey[key]
                    ?: return@mapNotNull null
                SerialRecordChange(before = tracked.before, after = row)
            }.filter { change ->
                change.after.id in changedIds ||
                    Triple(change.after.warehouseId, change.after.itemId, change.after.unitIndex) in changedKeys
            }
            if (persistedChanges.isNotEmpty()) {
                queueSerialChangesAndAudit(persistedChanges)
            }
            persisted to persistedChanges.isNotEmpty()
        }

        if (hasPendingCloudChange) {
            requestSerialCloudSync()
        }
        return saved
    }

    /** Main-device-only Excel import: increase stock, create stable unit rows, then fill their details. */
    suspend fun importSerialUnitDetails(
        warehouseId: Long,
        itemId: Long,
        details: List<ItemUnitSerialRecord>,
        notifyCompletion: Boolean = true,
        onProgress: (Int) -> Unit = {}
    ): List<ItemUnitSerialRecord> {
        val currentPermissions = devicePermissions.value
        val ownerDevice = isMainDevice.value || currentPermissions.isMainDevice
        check(ownerDevice || currentPermissions.canImportItemUnits) {
            "لا تملك صلاحية استيراد وحدات الأصناف من Excel"
        }
        val targetWarehouseGrant = if (ownerDevice) null else
            currentPermissions.warehousePermissions.firstOrNull { it.warehouseId == warehouseId }
        if (!ownerDevice) {
            check(targetWarehouseGrant?.canView == true || currentPermissions.canViewAllWarehouses) {
                "لا تملك صلاحية الوصول إلى المخزن المحدد لاستيراد الوحدات"
            }
            check(targetWarehouseGrant?.requireInternetForModifications != true || hasValidatedInternetConnection()) {
                "يجب الاتصال بالإنترنت لاستيراد الوحدات إلى هذا المخزن"
            }
        }
        require(details.isNotEmpty()) { "لا توجد وحدات صالحة للاستيراد" }
        onProgress(0)
        val item = items.value.firstOrNull { it.id == itemId }
            ?: throw IllegalArgumentException("الصنف المحدد غير موجود")
        if (!ownerDevice && targetWarehouseGrant?.restrictItemCategories == true) {
            check(targetWarehouseGrant.visibleItemCategories.any {
                it.trim().equals(item.category.trim(), ignoreCase = true)
            }) {
                "لا تملك صلاحية استيراد وحدات لهذه الفئة من الأصناف"
            }
        }
        // The warehouse table stores one durable row per imported unit for every
        // non-ammunition category, even when the catalogue serial-number flag is off.
        // The ammunition matrix import also uses these row identities to populate its
        // per-sub-unit count columns.

        // The workbook row identifies a destination warehouse, not an existing membership.
        // Ensure/reactivate the association before applying the stock adjustment and serial rows.
        repository.ensureWarehouseItemAssociation(warehouseId, itemId)
        val current = repository.getWarehouseItemStockQty(warehouseId, itemId)
        require(kotlin.math.abs(current - current.toInt()) < 0.0001) { "رصيد الصنف يجب أن يكون عدداً صحيحاً قبل استيراد الوحدات" }
        // Reconcile the existing stock before adding imported units. Never use takeLast()
        // after increasing stock: when stale/extra records exist that could overwrite them.
        val existingRecords = repository.ensureSerialUnitsForStock(
            warehouseId = warehouseId, itemId = itemId, expectedCount = current.toInt()
        ).records
        onProgress(15)
        val firstNewUnitIndex = (existingRecords.maxOfOrNull { it.unitIndex } ?: 0) + 1
        val target = current + details.size
        val warehouseName = warehouses.value.firstOrNull { it.id == warehouseId }?.name ?: "المخزن"
        val adjustmentId = repository.adjustWarehouseStock(
            warehouseId = warehouseId,
            itemId = itemId,
            newQuantity = target,
            reasonNote = "استيراد تفاصيل الوحدات من ملف Excel",
            actorName = userName.value.ifBlank { "مستخدم التطبيق" },
            actorDeviceName = "الجهاز الرئيسي"
        )
        onProgress(40)
        // Always create new identities for imported units; existing unit IDs and metadata stay intact.
        val completed = details.mapIndexed { index, detail ->
            ItemUnitSerialRecord(
                warehouseId = warehouseId,
                itemId = itemId,
                unitIndex = firstNewUnitIndex + index,
                serialNumber = detail.serialNumber.trim(),
                subUnit = detail.subUnit.trim(),
                status = detail.status.trim().ifBlank { "موجود" },
                statusDate = detail.statusDate.trim(),
                fuelTypeOverride = detail.fuelTypeOverride,
                fuelTankCapacityOverride = detail.fuelTankCapacityOverride,
                notes = detail.notes.trim()
            )
        }
        onProgress(65)
        val saved = saveSerialsAndGet(completed)
        onProgress(95)
        val voucherQueued = queueGeneratedStockVoucher(
            voucherId = adjustmentId,
            operationType = "ADJUST_STOCK",
            title = "استيراد وحدات للصنف: ${item.name}",
            details = "تم استيراد ${saved.size} وحدة إلى مخزن ($warehouseName) للصنف (${item.name}) من Excel",
            notifyOnRemote = notifyCompletion
        )
        onProgress(100)
        if (notifyCompletion) {
            notifyAndPropagate(
                action = DeviceAction.ADJUST_STOCK,
                cloudAuditViaVoucherEvent = voucherQueued,
                notificationTitle = "استيراد وحدات للصنف: ${item.name}",
                notificationDetails = "تم استيراد ${saved.size} وحدة إلى مخزن ($warehouseName)",
                warehouseIds = setOf(warehouseId),
                targetItemIds = setOf(itemId)
            )
        }
        return saved
    }

    fun notifyExcelImportCompleted(
        notificationTitle: String,
        notificationDetails: String,
        warehouseIds: Set<Long>,
        targetItemIds: Set<Long>
    ) {
        notifyAndPropagate(
            action = DeviceAction.ADJUST_STOCK,
            notificationTitle = notificationTitle,
            notificationDetails = notificationDetails,
            warehouseIds = warehouseIds,
            targetItemIds = targetItemIds,
            auditOperationTypeOverride = "EXCEL_IMPORT"
        )
    }

    private suspend fun queueSerialChangesAndAudit(
        changes: List<SerialRecordChange>,
        operationType: String = DeviceAction.EDIT_SERIALS.name,
        titleOverride: String? = null,
        detailsPrefix: String? = null
    ): Unit = withContext(Dispatchers.IO) {
        if (changes.isEmpty()) return@withContext
        val serials = changes.map { it.after }
        val warehouseIds = serials.map { it.warehouseId }.toSet()
        val itemIds = serials.map { it.itemId }.toSet()
        val changedItemNames = itemIds.mapNotNull { itemId ->
            items.value.firstOrNull { it.id == itemId }?.name
        }.distinct()
        val title = titleOverride ?: when {
            changedItemNames.size == 1 && changes.size == 1 ->
                "تعديل بيانات وحدة للصنف: ${changedItemNames.first()}"
            changedItemNames.size == 1 ->
                "تعديل بيانات وحدات للصنف: ${changedItemNames.first()}"
            changedItemNames.isEmpty() -> "تعديل بيانات وحدة"
            else -> "تعديل بيانات وحدات للأصناف: ${changedItemNames.joinToString("، ")}"
        }
        val details = buildSerialAuditDetails(
            changes,
            detailsPrefix ?: "تم تعديل بيانات ${changes.size} وحدة"
        )
        val actorName = userName.value.ifBlank { "مستخدم التطبيق" }
        val actorDevice = if (isMainDevice.value) "الجهاز الرئيسي" else deviceName.value.ifBlank { "الجهاز الفرعي" }

        // Queue the inventory delta first. It is a durable local outbox write and does
        // not wait for network availability or for the currently-running sync mutex.
        app.supabaseSyncEngine.enqueueEntitySnapshot(
            operationType = operationType,
            warehouseIds = warehouseIds,
            targetItemIds = itemIds,
            targetVoucherIds = emptySet(),
            serialRecordsOverride = serials,
            title = title,
            details = details,
            actorName = actorName,
            deviceName = actorDevice
        )
        app.supabaseSyncEngine.enqueueAuditOperation(
            operationType = operationType,
            warehouseIds = warehouseIds,
            title = title,
            details = details,
            actorName = actorName,
            deviceName = actorDevice
        )
        repository.recordOperation(
            OperationAuditLog(
                actorName = actorName,
                deviceName = actorDevice,
                operationType = operationType,
                title = title,
                details = details
            )
        )
        notificationManager.notifyOperation(
            title = title,
            details = details,
            isRemoteSubDeviceAlert = false
        )
    }

    private fun requestSerialCloudSync() {
        viewModelScope.launch {
            if (!preferences.hasCompletedLocalDatabaseStartupPreparation()) return@launch
            scheduleQueuedCloudSync()
        }
    }

    fun saveSerials(
        serials: List<ItemUnitSerialRecord>,
        onFailure: (Throwable) -> Unit = {},
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            try {
                saveSerialsAndGet(serials)
                _userMessage.emit("تم حفظ الأرقام المميزة والحالات بنجاح")
                onDone()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _userMessage.emit(
                    ArabicErrorFormatter.translate(error.localizedMessage ?: "تعذر حفظ الرقم المميز؛ قد يكون مكرراً")
                )
                onFailure(error)
            }
        }
    }

    private fun buildSerialAuditDetails(changes: List<SerialRecordChange>, prefix: String): String {
        val grouped = changes.groupBy { it.after.itemId to it.after.warehouseId }
        val sections = grouped.map { (key, rows) ->
            val itemName = items.value.firstOrNull { it.id == key.first }?.name ?: "صنف غير معروف"
            val warehouseName = warehouses.value.firstOrNull { it.id == key.second }?.name ?: "مخزن غير معروف"
            val entries = rows.sortedBy { it.after.unitIndex }.joinToString("\n") { change ->
                val before = change.before
                val after = change.after
                val changedFields = buildList {
                    if (before == null) add("إضافة سجل الوحدة")
                    else {
                        if (before.serialNumber != after.serialNumber) {
                            add("الرقم المميز: ${before.serialNumber.ifBlank { "فارغ" }} ← ${after.serialNumber.ifBlank { "فارغ" }}")
                        }
                        if (before.subUnit != after.subUnit) {
                            add("الوحدة الفرعية: ${before.subUnit.ifBlank { "بدون وحدة" }} ← ${after.subUnit.ifBlank { "بدون وحدة" }}")
                        }
                        if (before.status != after.status) add("الحالة: ${before.status} ← ${after.status}")
                        if (before.statusDate != after.statusDate) add("تاريخ الحالة: ${before.statusDate.ifBlank { "غير محدد" }} ← ${after.statusDate.ifBlank { "غير محدد" }}")
                        if (before.fuelTypeOverride != after.fuelTypeOverride) {
                            add("نوع الوقود: ${before.fuelTypeOverride.ifBlank { "حسب الصنف" }} ← ${after.fuelTypeOverride.ifBlank { "حسب الصنف" }}")
                        }
                        if (before.fuelTankCapacityOverride != after.fuelTankCapacityOverride) {
                            add("سعة الخزان: ${before.fuelTankCapacityOverride?.toString() ?: "حسب الصنف"} ← ${after.fuelTankCapacityOverride?.toString() ?: "حسب الصنف"}")
                        }
                        if (before.notes != after.notes) {
                            add("الملاحظة: ${before.notes.ifBlank { "فارغة" }} ← ${after.notes.ifBlank { "فارغة" }}")
                        }
                        if (before.receiverNameOverride != after.receiverNameOverride) {
                            add("مستلم العهدة: ${before.receiverNameOverride.orEmpty().ifBlank { "فارغ" }} ← ${after.receiverNameOverride.orEmpty().ifBlank { "فارغ" }}")
                        }
                        if (before.exclusionDate != after.exclusionDate) {
                            add("تاريخ الاستبعاد: ${before.exclusionDate.ifBlank { "غير محدد" }} ← ${after.exclusionDate.ifBlank { "غير محدد" }}")
                        }
                        if (before.exclusionReason != after.exclusionReason) {
                            add("سبب الاستبعاد: ${before.exclusionReason.ifBlank { "فارغ" }} ← ${after.exclusionReason.ifBlank { "فارغ" }}")
                        }
                        if (before.exclusionAttachmentsJson != after.exclusionAttachmentsJson) {
                            add("مرفقات الاستبعاد: تم تحديث المرفقات")
                        }
                        if (before.isExcluded != after.isExcluded) {
                            add(if (after.isExcluded) "نقل الوحدة إلى المستبعدات" else "إعادة الوحدة إلى الفعلي")
                        }
                    }
                }
                val isExcludedUnit = after.isExcluded || before?.isExcluded == true
                val unitLabel = when {
                    isExcludedUnit && before != null && before.unitIndex != after.unitIndex ->
                        "الوحدة المستبعدة رقم ${before.unitIndex} ← ${after.unitIndex}"
                    isExcludedUnit -> "الوحدة المستبعدة رقم ${after.unitIndex}"
                    before == null -> "الوحدة رقم ${after.unitIndex}"
                    before.unitIndex != after.unitIndex -> "رقم الوحدة ${before.unitIndex} ← ${after.unitIndex}"
                    else -> "الوحدة رقم ${after.unitIndex}"
                }
                "${unitLabel}: ${changedFields.joinToString("؛ ").ifBlank { "تم تحديث بيانات الوحدة" }}"
            }
            "الصنف: $itemName | المخزن: $warehouseName\n$entries"
        }
        return (listOf(prefix) + sections).joinToString("\n")
    }

    suspend fun getAllSerialsForWarehouse(warehouseId: Long): List<ItemUnitSerialRecord> {
        return repository.getAllSerialsForWarehouse(warehouseId)
    }

    suspend fun getNonAmmunitionSerialsForWarehouse(warehouseId: Long): List<ItemUnitSerialRecord> =
        repository.getNonAmmunitionSerialsForWarehouse(warehouseId)

    private data class CoordinatorState(
        val role: DeviceRole,
        val mainHostUrl: String,
        val subToken: String,
        val permissions: DevicePermissions
    )

    /**
     * runCatching variant for suspend work: coroutine cancellation is control flow,
     * not an application failure, and must never be shown as "CancellationException".
     */
    private suspend fun <T> runCatchingCancellable(block: suspend () -> T): Result<T> {
        return try {
            Result.success(block())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
}

enum class DiagnosticStatus {
    PASS,
    INFO,
    WARNING,
    FAIL
}

data class DiagnosticCheckItem(
    val title: String,
    val passed: Boolean,
    val detail: String,
    val status: DiagnosticStatus = if (passed) DiagnosticStatus.PASS else DiagnosticStatus.WARNING
)

data class DiagnosticsReport(
    val checkedAtMillis: Long,
    val checks: List<DiagnosticCheckItem>
)

enum class DeviceAction {
    ADD_OR_MANAGE_CATALOG,
    INWARD,
    DISBURSE_OR_TRANSFER,
    DISBURSEMENT,
    TRANSFER,
    EDIT_OR_DELETE,
    EDIT_GENERAL_PUBLIC_DATA,
    EDIT_CATALOG_ITEMS,
    MANAGE_UNITS_AND_CATEGORIES,
    IMPORT_ITEM_UNITS,
    EDIT_INVENTORY,
    EDIT_SERIALS,
    EXCLUDE_SERIAL_UNITS,
    RESTORE_EXCLUDED_ITEMS,
    DELETE_EXCLUDED_ITEMS,
    RESTORE_DELETED_ROWS,
    DELETE_DELETED_ROWS,
    RESTORE_DELETED_EXCLUDED_ROWS,
    DELETE_DELETED_EXCLUDED_ROWS,
    ADD_ITEM_TO_WAREHOUSE,
    REMOVE_ITEM_FROM_WAREHOUSE,
    DELETE_ITEM,
    EDIT_ISSUE_VOUCHER,
    DELETE_ISSUE_VOUCHER,
    EDIT_SUPPLY_VOUCHER,
    DELETE_SUPPLY_VOUCHER,
    ADJUST_STOCK,
    DELETE_WAREHOUSE,
    ADD_PERSONNEL,
    EDIT_PERSONNEL,
    DELETE_PERSONNEL,
    EDIT_PERSONNEL_WITH_ARMING,
    EDIT_PERSONNEL_ARMING_ONLY,
    CORRECT_PERSONNEL_EXCEL,
    CORRECT_PERSONNEL_ARMING_EXCEL,
    CORRECT_PERSONNEL_EXCEL_WITH_ARMING,
    SAVE_PERSONNEL_REPORT,
    SAVE_PERSONNEL_ARMING_REPORT,
    VIEW_REPORTS,
    BACKUP_RESTORE
}

data class PendingConsentRequest(
    val intent: Intent,
    val email: String
)

sealed interface CloudBackupUiState {
    data object SignedOut : CloudBackupUiState
    data object Loading : CloudBackupUiState
    data class Ready(val backups: List<CloudBackupItem>) : CloudBackupUiState
    data class Error(val message: String) : CloudBackupUiState
}

class InventoryViewModelFactory(private val application: Application) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(InventoryViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return InventoryViewModel(application) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }

}
