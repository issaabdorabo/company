package com.example.util

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Process
import com.example.BuildConfig
import com.google.firebase.crashlytics.FirebaseCrashlytics
import kotlinx.coroutines.CancellationException
import com.example.data.cloud.SupabaseOperationRepository
import com.example.data.preferences.UserPreferencesManager
import org.json.JSONArray
import org.json.JSONObject

/**
 * Crash collection is handled by Crashlytics. A small, privacy-safe local queue
 * mirrors only the event type, exception class, and timestamp to the owner's
 * Supabase health dashboard after the next authenticated launch.
 *
 * Never add auth tokens, emails, serial numbers, request bodies, or stack traces here.
 */
object AppDiagnostics {
    private const val PREFS_NAME = "app_diagnostics"
    private const val QUEUE_KEY = "pending_events"
    private const val MAX_PENDING_EVENTS = 12

    data class PendingEvent(
        val eventType: String,
        val severity: String,
        val summary: String,
        val occurredAt: Long
    )

    fun initialize(application: Application) {
        runCatching {
            val crashlytics = FirebaseCrashlytics.getInstance()
            crashlytics.setCustomKey("app_id", BuildConfig.APPLICATION_ID)
            crashlytics.setCustomKey("app_version", BuildConfig.VERSION_NAME)
            crashlytics.setCustomKey("android_sdk", Build.VERSION.SDK_INT)
            crashlytics.setCustomKey("manufacturer", Build.MANUFACTURER.take(80))
            crashlytics.setCustomKey("device_model", Build.MODEL.take(80))

            // Keep Crashlytics' existing exception handler in the chain.
            val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                queueEvent(
                    application,
                    eventType = "APP_CRASH",
                    severity = "CRITICAL",
                    summary = throwable.javaClass.simpleName.ifBlank { "UncaughtException" }
                )
                runCatching {
                    crashlytics.log("Uncaught exception on thread: ${thread.name.take(80)}")
                }
                if (previousHandler != null) {
                    previousHandler.uncaughtException(thread, throwable)
                } else {
                    Process.killProcess(Process.myPid())
                    kotlin.system.exitProcess(10)
                }
            }

            collectPreviousAnr(application)
        }.onFailure {
            // Diagnostics must never prevent the inventory app from starting.
        }
    }

    fun recordNonFatal(
        context: Context,
        eventType: String,
        throwable: Throwable,
        severity: String = "WARNING"
    ) {
        // Coroutine cancellation is expected lifecycle/control flow, not a crash.
        if (throwable is CancellationException) return
        val safeType = eventType.uppercase().take(40).ifBlank { "CLIENT_EXCEPTION" }
        val safeClass = throwable.javaClass.simpleName.take(100).ifBlank { "Exception" }
        runCatching {
            FirebaseCrashlytics.getInstance().log("Non-fatal app event: $safeType")
            val safeReport = RuntimeException("$safeType: $safeClass").apply {
                stackTrace = throwable.stackTrace.take(32).toTypedArray()
            }
            FirebaseCrashlytics.getInstance().recordException(safeReport)
        }
        queueEvent(context, safeType, severity, safeClass)
    }

    fun queueEvent(
        context: Context,
        eventType: String,
        severity: String,
        summary: String
    ) {
        runCatching {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val events = JSONArray(prefs.getString(QUEUE_KEY, "[]") ?: "[]")
            val safeEvent = JSONObject()
                .put("event_type", eventType.uppercase().take(40))
                .put("severity", severity.uppercase().take(16))
                .put("summary", summary.take(160))
                .put("occurred_at", System.currentTimeMillis())
            events.put(safeEvent)
            while (events.length() > MAX_PENDING_EVENTS) events.remove(0)
            prefs.edit().putString(QUEUE_KEY, events.toString()).apply()
        }
    }

    fun pendingEvents(context: Context): List<PendingEvent> = runCatching {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val array = JSONArray(prefs.getString(QUEUE_KEY, "[]") ?: "[]")
        buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                add(
                    PendingEvent(
                        eventType = item.optString("event_type", "CLIENT_EXCEPTION"),
                        severity = item.optString("severity", "WARNING"),
                        summary = item.optString("summary", "App health event").take(160),
                        occurredAt = item.optLong("occurred_at", System.currentTimeMillis())
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    fun removePendingEvents(context: Context, count: Int) {
        runCatching {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val array = JSONArray(prefs.getString(QUEUE_KEY, "[]") ?: "[]")
            val remaining = JSONArray()
            for (index in count.coerceAtLeast(0) until array.length()) {
                remaining.put(array.getJSONObject(index))
            }
            prefs.edit().putString(QUEUE_KEY, remaining.toString()).apply()
        }
    }

    suspend fun flushPending(
        context: Context,
        cloud: SupabaseOperationRepository,
        preferences: UserPreferencesManager
    ) {
        val queued = pendingEvents(context)
        if (queued.isEmpty()) return
        var uploaded = 0
        for (event in queued) {
            val sent = try {
                cloud.reportAppSecurityEvent(
                    preferences = preferences,
                    eventType = event.eventType,
                    severity = event.severity,
                    summary = event.summary,
                    occurredAtMillis = event.occurredAt
                )
            } catch (cancelled: CancellationException) {
                // Cancellation is normal coroutine lifecycle control flow.
                // Do not swallow it or report it as a failed health event.
                throw cancelled
            } catch (_: Exception) {
                false
            }
            if (!sent) break
            uploaded++
        }
        if (uploaded > 0) removePendingEvents(context, uploaded)
    }

    private fun collectPreviousAnr(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        runCatching {
            val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
            val latest = activityManager.getHistoricalProcessExitReasons(context.packageName, 0, 8)
                .filter {
                    it.reason == ApplicationExitInfo.REASON_ANR ||
                        it.reason == ApplicationExitInfo.REASON_CRASH ||
                        it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
                        it.reason == ApplicationExitInfo.REASON_LOW_MEMORY
                }
                .maxByOrNull { it.timestamp }
                ?: return
            val type = when (latest.reason) {
                ApplicationExitInfo.REASON_ANR -> "APP_ANR"
                ApplicationExitInfo.REASON_CRASH_NATIVE -> "NATIVE_CRASH"
                else -> "APP_CRASH"
            }
            val marker = "last_reported_exit_${latest.timestamp}"
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(marker, false)) {
                queueEvent(
                    context,
                    eventType = type,
                    severity = "CRITICAL",
                    summary = when (latest.reason) {
                        ApplicationExitInfo.REASON_LOW_MEMORY -> "Android stopped the app because the device was low on memory"
                        ApplicationExitInfo.REASON_ANR -> "Android stopped the app after it became unresponsive"
                        ApplicationExitInfo.REASON_CRASH_NATIVE -> "Android reported a native app crash"
                        else -> "Android process exit reason ${latest.reason}"
                    }
                )
                prefs.edit().putBoolean(marker, true).apply()
            }
        }
    }
}
