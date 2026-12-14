package com.nightread.app.service

import android.content.Context
import androidx.work.*
import com.nightread.app.data.KaraDavManager
import com.nightread.app.data.SettingsManager
import com.nightread.app.data.SyncProvider
import com.nightread.app.data.YandexDiskManager
import java.util.Calendar
import java.util.concurrent.TimeUnit

object AutoSyncScheduler {
    fun scheduleAutoSync(
        context: Context,
        forceReplace: Boolean = true,
        targetProvider: SyncProvider? = null
    ) {
        try {
            val workManager = WorkManager.getInstance(context)

            // 1. Yandex Disk Auto-Sync
            if (targetProvider == null || targetProvider == SyncProvider.YANDEX_DISK) {
                if (SettingsManager.isAutoSyncEnabled(context) && YandexDiskManager.isAuthorized(context)) {
                    val days = SettingsManager.getAutoSyncIntervalDays(context)
                    val startTime = SettingsManager.getAutoSyncStartTime(context)
                    val constraints = Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                    val initialDelayMs = calculateInitialDelay(startTime, days, YandexDiskManager.getLastSyncTimestamp(context))

                    val workRequest = OneTimeWorkRequestBuilder<AutoSyncWorker>()
                        .setConstraints(constraints)
                        .setInitialDelay(initialDelayMs, TimeUnit.MILLISECONDS)
                        .setInputData(workDataOf(SyncWorker.KEY_SYNC_PROVIDER to SyncWorker.PROVIDER_YANDEX))
                        .addTag("YandexAutoSyncWork")
                        .build()

                    val policy = if (forceReplace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
                    workManager.enqueueUniqueWork("YandexAutoSyncWork", policy, workRequest)
                    android.util.Log.d("AutoSyncScheduler", "Yandex auto sync scheduled in ${initialDelayMs / 1000 / 60} minutes")
                } else {
                    workManager.cancelUniqueWork("YandexAutoSyncWork")
                }
            }

            // 2. KaraDAV Auto-Sync
            if (targetProvider == null || targetProvider == SyncProvider.KARADAV) {
                if (SettingsManager.isKaraDavAutoSyncEnabled(context) && KaraDavManager.isConfigured(context)) {
                    val days = SettingsManager.getKaraDavAutoSyncIntervalDays(context)
                    val startTime = SettingsManager.getKaraDavAutoSyncStartTime(context)
                    val constraints = Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                    val initialDelayMs = calculateInitialDelay(startTime, days, KaraDavManager.getLastSyncTimestamp(context))

                    val workRequest = OneTimeWorkRequestBuilder<AutoSyncWorker>()
                        .setConstraints(constraints)
                        .setInitialDelay(initialDelayMs, TimeUnit.MILLISECONDS)
                        .setInputData(workDataOf(SyncWorker.KEY_SYNC_PROVIDER to SyncWorker.PROVIDER_KARADAV))
                        .addTag("KaraDavAutoSyncWork")
                        .build()

                    val policy = if (forceReplace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
                    workManager.enqueueUniqueWork("KaraDavAutoSyncWork", policy, workRequest)
                    android.util.Log.d("AutoSyncScheduler", "KaraDAV auto sync scheduled in ${initialDelayMs / 1000 / 60} minutes")
                } else {
                    workManager.cancelUniqueWork("KaraDavAutoSyncWork")
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("AutoSyncScheduler", "Error scheduling auto sync", e)
        }
    }

    fun scheduleRetryAfterFailure(
        context: Context,
        targetProvider: SyncProvider? = null
    ) {
        try {
            val workManager = WorkManager.getInstance(context)
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            if ((targetProvider == null || targetProvider == SyncProvider.YANDEX_DISK) &&
                SettingsManager.isAutoSyncEnabled(context) &&
                YandexDiskManager.isAuthorized(context)
            ) {
                val workRequest = OneTimeWorkRequestBuilder<AutoSyncWorker>()
                    .setConstraints(constraints)
                    .setInitialDelay(30, TimeUnit.MINUTES)
                    .setInputData(workDataOf(SyncWorker.KEY_SYNC_PROVIDER to SyncWorker.PROVIDER_YANDEX))
                    .addTag("YandexAutoSyncWork")
                    .build()
                workManager.enqueueUniqueWork("YandexAutoSyncWork", ExistingWorkPolicy.REPLACE, workRequest)
            }

            if ((targetProvider == null || targetProvider == SyncProvider.KARADAV) &&
                SettingsManager.isKaraDavAutoSyncEnabled(context) &&
                KaraDavManager.isConfigured(context)
            ) {
                val workRequest = OneTimeWorkRequestBuilder<AutoSyncWorker>()
                    .setConstraints(constraints)
                    .setInitialDelay(30, TimeUnit.MINUTES)
                    .setInputData(workDataOf(SyncWorker.KEY_SYNC_PROVIDER to SyncWorker.PROVIDER_KARADAV))
                    .addTag("KaraDavAutoSyncWork")
                    .build()
                workManager.enqueueUniqueWork("KaraDavAutoSyncWork", ExistingWorkPolicy.REPLACE, workRequest)
            }
        } catch (e: Exception) {
            android.util.Log.e("AutoSyncScheduler", "Error scheduling auto sync retry", e)
        }
    }

    private fun calculateInitialDelay(timeStr: String, intervalDays: Int, lastSyncTimestamp: Long): Long {
        try {
            val parts = timeStr.split(":")
            if (parts.size != 2) return 0L
            val targetHour = parts[0].toIntOrNull() ?: 3
            val targetMinute = parts[1].toIntOrNull() ?: 0

            val now = Calendar.getInstance()
            val nowMs = now.timeInMillis
            val intervalMs = intervalDays * 24 * 60 * 60 * 1000L

            if (lastSyncTimestamp == 0L || (nowMs - lastSyncTimestamp) >= intervalMs) {
                return 0L
            }

            val target = Calendar.getInstance()
            target.timeInMillis = lastSyncTimestamp
            target.add(Calendar.DAY_OF_YEAR, intervalDays)
            target.set(Calendar.HOUR_OF_DAY, targetHour)
            target.set(Calendar.MINUTE, targetMinute)
            target.set(Calendar.SECOND, 0)
            target.set(Calendar.MILLISECOND, 0)

            while (target.before(now)) {
                target.add(Calendar.DAY_OF_YEAR, 1)
            }

            val delay = target.timeInMillis - nowMs
            return if (delay < 0L) 0L else delay
        } catch (e: Exception) {
            return 0L
        }
    }
}
