package com.example

import android.app.Application
import android.os.Build
import android.util.Log
import com.example.data.cloud.SupabaseAuthClient
import com.example.data.cloud.DeviceRole
import kotlinx.coroutines.flow.first
import com.example.data.cloud.CloudBackupRepository
import com.example.data.cloud.SupabaseOperationRepository
import com.example.data.database.AppDatabase
import com.example.data.preferences.UserPreferencesManager
import com.example.data.repository.InventoryRepository
import com.example.data.sync.FirebaseCloudSyncEngine
import com.example.data.sync.CloudSyncWorker
import com.example.data.sync.SupabaseSyncEngine
import com.example.data.sync.SupabaseSyncWorker
import com.example.data.sync.DailyGoogleDriveBackupWorker
import com.example.util.AppDiagnostics
import com.example.util.AppNotificationManager
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class InventoryApp : Application() {
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database by lazy { AppDatabase.getDatabase(this) }
    val repository by lazy { InventoryRepository(database, this) }
    val preferencesManager by lazy { UserPreferencesManager(this) }
    val cloudBackupRepository by lazy { CloudBackupRepository(this) }
    val cloudOperationRepository by lazy { SupabaseOperationRepository() }
    val cloudSyncEngine by lazy { FirebaseCloudSyncEngine(this, repository, preferencesManager) }
    val supabaseSyncEngine by lazy { SupabaseSyncEngine(this, repository, preferencesManager, cloudOperationRepository) }
    private val pushTokenRegistrationMutex = Mutex()

    /**
     * Register this installation with the workspace's server-side push router.
     * This runs independently so local inventory work never waits for FCM.
     */
    fun registerPushTokenAsync(tokenOverride: String? = null) {
        applicationScope.launch {
            pushTokenRegistrationMutex.withLock {
                runCatching {
                    if (!preferencesManager.hasCompletedLocalDatabaseStartupPreparation()) return@withLock
                    SupabaseAuthClient.awaitInitialization()
                    val userId = SupabaseAuthClient.currentUserIdOrNull() ?: return@withLock
                    val workspaceId = preferencesManager.getSupabaseWorkspaceId()
                    val deviceId = preferencesManager.getSupabaseDeviceId()
                    if (workspaceId.isBlank() || deviceId.isBlank()) return@withLock

                    val token = tokenOverride?.takeIf { it.isNotBlank() }
                        ?: FirebaseMessaging.getInstance().token.await()
                    if (token.isBlank()) return@withLock

                    val registrationKey = listOf(userId, workspaceId, deviceId, token).joinToString("|")
                    val registrationPrefs = getSharedPreferences("push_token_registration", MODE_PRIVATE)
                    if (registrationPrefs.getString("registered_key", null) == registrationKey) return@withLock

                    cloudOperationRepository.registerDevicePushToken(
                        workspaceId = workspaceId,
                        deviceId = deviceId,
                        fcmToken = token
                    )
                    registrationPrefs.edit().putString("registered_key", registrationKey).apply()
                }.onFailure { error ->
                    Log.w("InventoryApp", "تعذر تسجيل رمز إشعارات الجهاز؛ ستتم إعادة المحاولة مع المزامنة", error)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        AppDiagnostics.initialize(this)
        AppNotificationManager(this).ensureChannelsCreated()
        // Remove only the known test stock data once on each installation. Master
        // records and Google Drive backups are deliberately preserved. Run cleanup
        // before scheduling cloud sync so deleted demo vouchers cannot be re-uploaded.
        applicationScope.launch {
            // Finish all local database preparation before enabling any cloud sync.
            // A foreground sync can start as soon as MainActivity creates its ViewModel.
            try {
                val cleanupCompleted = preferencesManager.hasCompletedDemoInventoryCleanup()
                if (!cleanupCompleted) {
                    repository.clearDemonstrationInventoryData()
                }
                repository.ensureDefaultLookupRecords()
                if (!cleanupCompleted) {
                    preferencesManager.markDemoInventoryCleanupCompleted()
                }
                // This key is versioned separately from the older demo-cleanup marker;
                // existing installations must pass DB preparation before any cloud worker runs.
                preferencesManager.markLocalDatabaseStartupPreparationCompleted()
            } catch (error: Exception) {
                Log.e("InventoryApp", "Local database startup preparation failed; cloud sync remains paused", error)
                return@launch
            }

            // Restore the Supabase workspace/device identity for an already signed-in
            // main device. Firestore collaboration sync is disabled; Supabase is the only collaboration transport.
            runCatching {
                SupabaseAuthClient.awaitInitialization()
                val currentUserId = SupabaseAuthClient.currentUserIdOrNull()
                if (currentUserId != null &&
                    preferencesManager.deviceRoleFlow.first() == DeviceRole.MAIN
                ) {
                    // Re-register only when the signed-in account changed or its local
                    // workspace/device identity is incomplete. Repeating the two cloud
                    // identity RPCs on every cold start added avoidable owner-only work.
                    val savedUserId = preferencesManager.getSupabaseUserId()
                    val savedWorkspaceId = preferencesManager.getSupabaseWorkspaceId()
                    val savedDeviceId = preferencesManager.getSupabaseDeviceId()
                    val identityNeedsRepair =
                        savedUserId != currentUserId ||
                            savedWorkspaceId.isBlank() ||
                            savedDeviceId.isBlank()
                    if (identityNeedsRepair) {
                        cloudOperationRepository.ensureMainDeviceIdentity(
                            preferences = preferencesManager,
                            workspaceName = preferencesManager.orgNameFlow.first(),
                            deviceName = listOf(Build.MANUFACTURER, Build.MODEL)
                                .filter { it.isNotBlank() }
                                .joinToString(" ")
                                .ifBlank { "Android Main Device" }
                        )
                    }
                }
            }.onFailure { error ->
                Log.w("InventoryApp", "Supabase identity initialization deferred", error)
            }
            // Existing paired devices register now. Newly paired devices register
            // on their first sync once their workspace identity becomes available.
            registerPushTokenAsync()

            runCatching {
                AppDiagnostics.flushPending(
                    context = this@InventoryApp,
                    cloud = cloudOperationRepository,
                    preferences = preferencesManager
                )
            }.onFailure { error ->
                Log.w("InventoryApp", "Deferred diagnostics upload failed", error)
            }

            CloudSyncWorker.cancelScheduled(this@InventoryApp)
            SupabaseSyncWorker.schedule(this@InventoryApp)
            DailyGoogleDriveBackupWorker.schedule(this@InventoryApp)
        }
    }
}
