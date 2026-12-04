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
 * Uploads one backup to the owner's private Google Drive app-data folder every 24 hours.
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

            when (val auth = GoogleOAuthHelper.fetchAccessToken(applicationContext, email)) {
                is OAuthTokenResult.Success -> {
                    try {
                        // Reconcile retention on every run, including days when a new
                        // upload is not due. A retry can therefore finish cleanup without
                        // creating another backup.
                        app.cloudBackupRepository.retainLatestCloudBackups(
                            accessToken = auth.accessToken,
                            accountEmail = email,
                            keepCount = 5
                        ).getOrThrow()

                        val lastBackupAt = preferences.lastCloudBackupAtFlow.first()
                        if (lastBackupAt > 0L &&
                            System.currentTimeMillis() - lastBackupAt < TimeUnit.HOURS.toMillis(24)
                        ) {
                            return Result.success()
                        }

                        val now = System.currentTimeMillis()
                        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date(now))
                        val backupName = "نسخة_تلقائية_" + stamp
                        val parts = app.repository.buildCloudBackupParts(backupName, email)
                        val organizationName = preferences.orgNameFlow.first()
                        val uploadedParts = mutableListOf<com.example.data.cloud.CloudBackupItem>()
                        try {
                            for (part in parts) {
                                val meta = org.json.JSONObject(part.backupJson)
                                val createdPart = app.cloudBackupRepository.createCloudBackup(
                                    accessToken = auth.accessToken,
                                    userEmail = email,
                                    name = part.name,
                                    orgName = organizationName,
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
                                ).getOrThrow()
                                uploadedParts.add(createdPart)
                            }
                        } catch (uploadError: Exception) {
                            uploadedParts.forEach { createdPart ->
                                runCatching {
                                    app.cloudBackupRepository.deleteCloudBackup(auth.accessToken, createdPart.id)
                                }
                            }
                            throw uploadError
                        }
                        val lastUploadedPart = uploadedParts.lastOrNull()
                            ?: throw IllegalStateException("لم يتم إنشاء أي جزء من النسخة التلقائية")

                        preferences.recordCloudBackupSuccess(
                            email = email,
                            backupName = lastUploadedPart.name.ifBlank { backupName },
                            timestampMillis = lastUploadedPart.backupSetTimestamp.takeIf { it > 0L }
                                ?: lastUploadedPart.createdAtMillis.takeIf { it > 0L } ?: now
                        )

                        // Reconcile again after uploading, so the set never intentionally
                        // remains above five copies. On a failure, retry starts with cleanup
                        // before the 24-hour guard and will not upload a duplicate.
                        app.cloudBackupRepository.retainLatestCloudBackups(
                            accessToken = auth.accessToken,
                            accountEmail = email,
                            keepCount = 5
                        ).getOrThrow()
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
