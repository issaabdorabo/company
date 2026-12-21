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
import com.example.data.cloud.SupabaseAuthClient
import java.util.concurrent.TimeUnit

class SupabaseSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as InventoryApp
        // Gate Auth initialization too: restored WorkManager jobs must not race Room startup.
        if (!app.preferencesManager.hasCompletedLocalDatabaseStartupPreparation()) return Result.retry()
        return runCatching {
            SupabaseAuthClient.awaitInitialization()
            if (SupabaseAuthClient.currentUserIdOrNull().isNullOrBlank()) return Result.success()
            // Re-check immediately before touching the database through the sync engine.
            if (!app.preferencesManager.hasCompletedLocalDatabaseStartupPreparation()) return Result.retry()
            app.supabaseSyncEngine.syncOnce()
        }.fold(
            onSuccess = { Result.success() },
            onFailure = { if (runAttemptCount < 8) Result.retry() else Result.failure() }
        )
    }

    companion object {
        private const val PERIODIC = "smart_inventory_supabase_operation_sync"
        private const val IMMEDIATE = "smart_inventory_supabase_operation_sync_now"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val periodic = PeriodicWorkRequestBuilder<SupabaseSyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC, ExistingPeriodicWorkPolicy.KEEP, periodic
            )
            requestImmediate(context)
        }

        fun requestImmediate(context: Context) {
            val request = OneTimeWorkRequestBuilder<SupabaseSyncWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            // Do not cancel/restart an already queued sync for every new local mutation.
            // The worker reads the durable outbox when it starts, while foreground sync
            // attempts cover mutations queued during an active worker run.
            WorkManager.getInstance(context).enqueueUniqueWork(IMMEDIATE, ExistingWorkPolicy.KEEP, request)
        }
    }
}
