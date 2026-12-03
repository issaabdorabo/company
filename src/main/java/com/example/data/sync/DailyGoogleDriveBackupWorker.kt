package com.example.data.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.InventoryApp
import com.example.data.cloud.DeviceRole
import com.example.data.cloud.GoogleOAuthHelper
import com.example.data.cloud.OAuthTokenResult
import kotlinx.coroutines.flow.first
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Uploads one encrypted/private app-data backup every 24 hours on the owner's device.
 * Drive authorization is requested in the foreground only; a background worker never
 * attempts to launch a consent screen.
 */
class DailyGoogleDriveBackupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? InventoryApp ?: return Result.failure()
        val preferences = app.preferencesManager

        return try {
            if (preferences.deviceRoleFlow.first() != DeviceRole.MAIN) return Result.success()

            val email = preferences.verifiedGoogleEmailFlow.first().trim()
            if (email.isBlank()) return Result.success()

            val lastBackupAt = preferences.lastCloudBackupAtFlow.first()
            if (lastBackupAt > 0L && System.currentTimeMillis() - lastBackupAt < TimeUnit.HOURS.toMillis(24)) {
                return Result.success()
            }

            when (val auth = GoogleOAuthHelper.fetchAccessToken(applicationContext, email)) {
                is OAuthTokenResult.Success -> {
                    try {
                        val now = System.currentTimeMillis()
                        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date(now))
                        val backupName = "نسخة_تلقائية_" + stamp
                        val snapshot = app.repository.buildCloudBackupSnapshot(backupName, email)
                        val organizationName = preferences.orgNameFlow.first()
                        val created = app.cloudBackupRepository.createCloudBackup(
                            accessToken = auth.accessToken,
                            userEmail = email,
                            name = backupName,
                            orgName = organizationName,
                            warehouseCount = snapshot.warehouseCount,
                            itemCount = snapshot.itemCount,
                            voucherCount = snapshot.voucherCount,
                            backupJson = snapshot.backupJson
                        ).getOrThrow()

                        preferences.recordCloudBackupSuccess(
                            email = email,
                            backupName = created.name.ifBlank { backupName },
                            timestampMillis = created.createdAtMillis.takeIf { it > 0L } ?: now
                        )

                        // Retention failure must not erase the successfully uploaded backup.
                        app.cloudBackupRepository.retainLatestCloudBackups(
                            accessToken = auth.accessToken,
                            accountEmail = email,
                            keepCount = 5
                        )
                        preferences.setAutoBackupNeedsConsent(false)
                        Result.success()
                    } finally {
                        GoogleOAuthHelper.clearToken(applicationContext, auth.accessToken)
                    }
                }
                is OAuthTokenResult.NeedsConsent -> {
                    preferences.setAutoBackupNeedsConsent(true)
                    Result.success()
                }
                is OAuthTokenResult.Error -> {
                    val status = (auth.cause as? com.example.data.cloud.GoogleApiHttpException)?.statusCode
                    if (status == 401 || status == 403) {
                        preferences.setAutoBackupNeedsConsent(true)
                        Result.success()
                    } else {
                        if (runAttemptCount < 5) Result.retry() else Result.failure()
                    }
                }
            }
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (_: Exception) {
            if (runAttemptCount < 5) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val PERIODIC_WORK_NAME = "smart_inventory_daily_google_drive_backup"
        private const val IMMEDIATE_WORK_NAME = "smart_inventory_daily_google_drive_backup_now"

        fun schedule(context: Context) {
            val network = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val periodic = PeriodicWorkRequestBuilder<DailyGoogleDriveBackupWorker>(24, TimeUnit.HOURS)
                .setConstraints(network)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                periodic
            )
            requestImmediate(context)
        }

        fun requestImmediate(context: Context) {
            val request = OneTimeWorkRequestBuilder<DailyGoogleDriveBackupWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                IMMEDIATE_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request
            )
        }
    }
}
