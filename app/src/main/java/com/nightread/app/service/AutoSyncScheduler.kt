package com.nightread.app.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.nightread.app.data.GoogleDriveManager
import com.nightread.app.data.KaraDavManager
import com.nightread.app.data.OneDriveManager
import com.nightread.app.data.SettingsManager
import com.nightread.app.data.SyncProvider
import com.nightread.app.data.YandexDiskManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

object AutoSyncScheduler {
    private const val TAG = "AutoSyncScheduler"
    private const val SCHEDULE_PREFS = "auto_sync_schedule_prefs"
    private const val KEY_NEXT_RUN_PREFIX = "next_auto_sync_at_"
    private const val REQUEST_CODE_YANDEX = 4101
    private const val REQUEST_CODE_KARADAV = 4102
    private const val MISSED_WINDOW_MAX_AGE_MS = 18L * 60L * 60L * 1000L

    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun scheduleAutoSync(
        context: Context,
        forceReplace: Boolean = true,
        targetProvider: SyncProvider? = null,
        resetFromUserChange: Boolean = false
    ) {
        val appCtx = context.applicationContext
        try {
            if (targetProvider == null || targetProvider == SyncProvider.YANDEX_DISK) {
                scheduleProvider(
                    context = appCtx,
                    provider = SyncProvider.YANDEX_DISK,
                    enabled = SettingsManager.isAutoSyncEnabled(appCtx) && YandexDiskManager.isAuthorized(appCtx),
                    timeStr = SettingsManager.getAutoSyncStartTime(appCtx),
                    intervalDays = SettingsManager.getAutoSyncIntervalDays(appCtx),
                    lastSyncTimestamp = YandexDiskManager.getLastSyncTimestamp(appCtx),
                    forceReplace = forceReplace,
                    resetFromUserChange = resetFromUserChange,
                    afterRun = false
                )
            }

            if (targetProvider == null || targetProvider == SyncProvider.KARADAV) {
                scheduleProvider(
                    context = appCtx,
                    provider = SyncProvider.KARADAV,
                    enabled = SettingsManager.isKaraDavAutoSyncEnabled(appCtx) && KaraDavManager.isConfigured(appCtx),
                    timeStr = SettingsManager.getKaraDavAutoSyncStartTime(appCtx),
                    intervalDays = SettingsManager.getKaraDavAutoSyncIntervalDays(appCtx),
                    lastSyncTimestamp = KaraDavManager.getLastSyncTimestamp(appCtx),
                    forceReplace = forceReplace,
                    resetFromUserChange = resetFromUserChange,
                    afterRun = false
                )
            }

            if (targetProvider == null || targetProvider == SyncProvider.GOOGLE_DRIVE) {
                scheduleProvider(
                    context = appCtx,
                    provider = SyncProvider.GOOGLE_DRIVE,
                    enabled = SettingsManager.isGoogleDriveAutoSyncEnabled(appCtx) && GoogleDriveManager.isAuthorized(appCtx),
                    timeStr = SettingsManager.getGoogleDriveAutoSyncStartTime(appCtx),
                    intervalDays = SettingsManager.getGoogleDriveAutoSyncIntervalDays(appCtx),
                    lastSyncTimestamp = GoogleDriveManager.getLastSyncTimestamp(appCtx),
                    forceReplace = forceReplace,
                    resetFromUserChange = resetFromUserChange,
                    afterRun = false
                )
            }

            if (targetProvider == null || targetProvider == SyncProvider.ONEDRIVE) {
                scheduleProvider(
                    context = appCtx,
                    provider = SyncProvider.ONEDRIVE,
                    enabled = SettingsManager.isOneDriveAutoSyncEnabled(appCtx) && OneDriveManager.isAuthorized(appCtx),
                    timeStr = SettingsManager.getOneDriveAutoSyncStartTime(appCtx),
                    intervalDays = SettingsManager.getOneDriveAutoSyncIntervalDays(appCtx),
                    lastSyncTimestamp = OneDriveManager.getLastSyncTimestamp(appCtx),
                    forceReplace = forceReplace,
                    resetFromUserChange = resetFromUserChange,
                    afterRun = false
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error scheduling auto sync", e)
        }
    }

    /**
     * Вызывается из BroadcastReceiver по сигналу AlarmManager в заданное пользователем время.
     */
    fun triggerImmediateAutoSyncFromAlarm(context: Context, provider: SyncProvider) {
        val appCtx = context.applicationContext
        try {
            val isEnabledAndConfigured = when (provider) {
                SyncProvider.YANDEX_DISK ->
                    SettingsManager.isAutoSyncEnabled(appCtx) && YandexDiskManager.isAuthorized(appCtx)
                SyncProvider.KARADAV ->
                    SettingsManager.isKaraDavAutoSyncEnabled(appCtx) && KaraDavManager.isConfigured(appCtx)
                SyncProvider.GOOGLE_DRIVE ->
                    SettingsManager.isGoogleDriveAutoSyncEnabled(appCtx) && GoogleDriveManager.isAuthorized(appCtx)
                SyncProvider.ONEDRIVE ->
                    SettingsManager.isOneDriveAutoSyncEnabled(appCtx) && OneDriveManager.isAuthorized(appCtx)
            }
            if (!isEnabledAndConfigured) {
                cancelProviderAlarmAndWork(appCtx, provider)
                return
            }

            val workName = workNameFor(provider)
            val providerMode = providerModeFor(provider)
            val workManager = WorkManager.getInstance(appCtx)

            val isAlreadyRunning = runCatching {
                workManager.getWorkInfosForUniqueWork(workName).get().any {
                    it.state == WorkInfo.State.RUNNING
                }
            }.getOrDefault(false)

            if (isAlreadyRunning) {
                Log.d(TAG, "$workName already RUNNING when alarm fired; skipping duplicate enqueue")
                return
            }

            // Immediately arm the next scheduled alarm as safety net in case Worker doesn't complete
            val (timeStr, intervalDays) = when (provider) {
                SyncProvider.YANDEX_DISK ->
                    SettingsManager.getAutoSyncStartTime(appCtx) to SettingsManager.getAutoSyncIntervalDays(appCtx)
                SyncProvider.KARADAV ->
                    SettingsManager.getKaraDavAutoSyncStartTime(appCtx) to SettingsManager.getKaraDavAutoSyncIntervalDays(appCtx)
                SyncProvider.GOOGLE_DRIVE ->
                    SettingsManager.getGoogleDriveAutoSyncStartTime(appCtx) to SettingsManager.getGoogleDriveAutoSyncIntervalDays(appCtx)
                SyncProvider.ONEDRIVE ->
                    SettingsManager.getOneDriveAutoSyncStartTime(appCtx) to SettingsManager.getOneDriveAutoSyncIntervalDays(appCtx)
            }
            val nextScheduledAt = calculateNextScheduledOccurrence(
                timeStr = timeStr,
                intervalDays = intervalDays,
                nowMs = System.currentTimeMillis()
            )
            saveNextScheduledAt(appCtx, provider, nextScheduledAt)
            armAlarm(appCtx, provider, nextScheduledAt)

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val workRequest = OneTimeWorkRequestBuilder<AutoSyncWorker>()
                .setConstraints(constraints)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setInputData(workDataOf(SyncWorker.KEY_SYNC_PROVIDER to providerMode))
                .addTag(workName)
                .build()

            // Replace any old delayed backup worker with an immediate run
            workManager.enqueueUniqueWork(workName, ExistingWorkPolicy.REPLACE, workRequest)
            Log.d(TAG, "Immediate auto sync enqueued from alarm for ${provider.id}")
        } catch (e: Exception) {
            Log.e(TAG, "Failed triggering immediate auto sync from alarm for ${provider.id}", e)
        }
    }

    /**
     * Вызывается из AutoSyncWorker.finally для безопасного перепланирования следующего цикла
     * без отмены текущего завершающегося Worker'а.
     */
    fun onAutoSyncFinished(
        context: Context,
        providerMode: String,
        succeeded: Boolean
    ) {
        val appCtx = context.applicationContext
        val providers = when (providerMode) {
            SyncWorker.PROVIDER_YANDEX -> listOf(SyncProvider.YANDEX_DISK)
            SyncWorker.PROVIDER_KARADAV -> listOf(SyncProvider.KARADAV)
            SyncWorker.PROVIDER_GDRIVE -> listOf(SyncProvider.GOOGLE_DRIVE)
            SyncWorker.PROVIDER_ONEDRIVE -> listOf(SyncProvider.ONEDRIVE)
            else -> listOf(SyncProvider.YANDEX_DISK, SyncProvider.KARADAV, SyncProvider.GOOGLE_DRIVE, SyncProvider.ONEDRIVE)
        }

        val nowMs = System.currentTimeMillis()
        for (provider in providers) {
            val enabled = when (provider) {
                SyncProvider.YANDEX_DISK ->
                    SettingsManager.isAutoSyncEnabled(appCtx) && YandexDiskManager.isAuthorized(appCtx)
                SyncProvider.KARADAV ->
                    SettingsManager.isKaraDavAutoSyncEnabled(appCtx) && KaraDavManager.isConfigured(appCtx)
                SyncProvider.GOOGLE_DRIVE ->
                    SettingsManager.isGoogleDriveAutoSyncEnabled(appCtx) && GoogleDriveManager.isAuthorized(appCtx)
                SyncProvider.ONEDRIVE ->
                    SettingsManager.isOneDriveAutoSyncEnabled(appCtx) && OneDriveManager.isAuthorized(appCtx)
            }
            if (!enabled) {
                cancelProviderAlarmAndWork(appCtx, provider)
                continue
            }

            val timeStr = when (provider) {
                SyncProvider.YANDEX_DISK -> SettingsManager.getAutoSyncStartTime(appCtx)
                SyncProvider.KARADAV -> SettingsManager.getKaraDavAutoSyncStartTime(appCtx)
                SyncProvider.GOOGLE_DRIVE -> SettingsManager.getGoogleDriveAutoSyncStartTime(appCtx)
                SyncProvider.ONEDRIVE -> SettingsManager.getOneDriveAutoSyncStartTime(appCtx)
            }
            val intervalDays = when (provider) {
                SyncProvider.YANDEX_DISK -> SettingsManager.getAutoSyncIntervalDays(appCtx)
                SyncProvider.KARADAV -> SettingsManager.getKaraDavAutoSyncIntervalDays(appCtx)
                SyncProvider.GOOGLE_DRIVE -> SettingsManager.getGoogleDriveAutoSyncIntervalDays(appCtx)
                SyncProvider.ONEDRIVE -> SettingsManager.getOneDriveAutoSyncIntervalDays(appCtx)
            }

            val nextScheduledAt = calculateNextScheduledOccurrence(
                timeStr = timeStr,
                intervalDays = intervalDays,
                nowMs = nowMs
            )

            val triggerAt = if (succeeded) {
                saveNextScheduledAt(appCtx, provider, nextScheduledAt)
                nextScheduledAt
            } else {
                // Keep nextScheduledAt for the next scheduled clock occurrence,
                // or retry in 30 min if that's well before the next scheduled time.
                val retryAt = nowMs + TimeUnit.MINUTES.toMillis(30)
                if (retryAt + TimeUnit.MINUTES.toMillis(10) < nextScheduledAt) {
                    saveNextScheduledAt(appCtx, provider, nextScheduledAt)
                    retryAt
                } else {
                    saveNextScheduledAt(appCtx, provider, nextScheduledAt)
                    nextScheduledAt
                }
            }

            // Arm AlarmManager immediately (does not cancel running WorkManager worker)
            armAlarm(appCtx, provider, triggerAt)

            // Enqueue WorkManager backup strictly AFTER current worker leaves RUNNING state
            scheduleBackupWorkerAfterCompletion(appCtx, provider, triggerAt)
        }
    }

    fun scheduleRetryWhenBusy(context: Context, providerMode: String) {
        val appCtx = context.applicationContext
        val providers = when (providerMode) {
            SyncWorker.PROVIDER_YANDEX -> listOf(SyncProvider.YANDEX_DISK)
            SyncWorker.PROVIDER_KARADAV -> listOf(SyncProvider.KARADAV)
            SyncWorker.PROVIDER_GDRIVE -> listOf(SyncProvider.GOOGLE_DRIVE)
            SyncWorker.PROVIDER_ONEDRIVE -> listOf(SyncProvider.ONEDRIVE)
            else -> listOf(SyncProvider.YANDEX_DISK, SyncProvider.KARADAV, SyncProvider.GOOGLE_DRIVE, SyncProvider.ONEDRIVE)
        }
        val retryAt = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(15)
        for (provider in providers) {
            val enabled = when (provider) {
                SyncProvider.YANDEX_DISK ->
                    SettingsManager.isAutoSyncEnabled(appCtx) && YandexDiskManager.isAuthorized(appCtx)
                SyncProvider.KARADAV ->
                    SettingsManager.isKaraDavAutoSyncEnabled(appCtx) && KaraDavManager.isConfigured(appCtx)
                SyncProvider.GOOGLE_DRIVE ->
                    SettingsManager.isGoogleDriveAutoSyncEnabled(appCtx) && GoogleDriveManager.isAuthorized(appCtx)
                SyncProvider.ONEDRIVE ->
                    SettingsManager.isOneDriveAutoSyncEnabled(appCtx) && OneDriveManager.isAuthorized(appCtx)
            }
            if (enabled) {
                armAlarm(appCtx, provider, retryAt)
                scheduleBackupWorkerAfterCompletion(appCtx, provider, retryAt)
            }
        }
    }

    fun scheduleRetryAfterFailure(
        context: Context,
        targetProvider: SyncProvider? = null
    ) {
        val mode = when (targetProvider) {
            SyncProvider.YANDEX_DISK -> SyncWorker.PROVIDER_YANDEX
            SyncProvider.KARADAV -> SyncWorker.PROVIDER_KARADAV
            SyncProvider.GOOGLE_DRIVE -> SyncWorker.PROVIDER_GDRIVE
            SyncProvider.ONEDRIVE -> SyncWorker.PROVIDER_ONEDRIVE
            else -> SyncWorker.PROVIDER_ALL
        }
        onAutoSyncFinished(context, mode, succeeded = false)
    }

    fun formatNextSyncSummary(context: Context, provider: SyncProvider): String? {
        val appCtx = context.applicationContext
        val enabled = when (provider) {
            SyncProvider.YANDEX_DISK ->
                SettingsManager.isAutoSyncEnabled(appCtx) && YandexDiskManager.isAuthorized(appCtx)
            SyncProvider.KARADAV ->
                SettingsManager.isKaraDavAutoSyncEnabled(appCtx) && KaraDavManager.isConfigured(appCtx)
            SyncProvider.GOOGLE_DRIVE ->
                SettingsManager.isGoogleDriveAutoSyncEnabled(appCtx) && GoogleDriveManager.isAuthorized(appCtx)
            SyncProvider.ONEDRIVE ->
                SettingsManager.isOneDriveAutoSyncEnabled(appCtx) && OneDriveManager.isAuthorized(appCtx)
        }
        if (!enabled) return null

        val nextAt = getNextScheduledAt(appCtx, provider)
        if (nextAt <= 0L) return null
        val sdf = SimpleDateFormat("dd.MM в HH:mm", Locale.getDefault())
        return sdf.format(Date(nextAt))
    }

    private fun scheduleProvider(
        context: Context,
        provider: SyncProvider,
        enabled: Boolean,
        timeStr: String,
        intervalDays: Int,
        lastSyncTimestamp: Long,
        forceReplace: Boolean,
        resetFromUserChange: Boolean,
        afterRun: Boolean
    ) {
        if (!enabled) {
            cancelProviderAlarmAndWork(context, provider)
            return
        }

        val nowMs = System.currentTimeMillis()
        val savedNextAt = getNextScheduledAt(context, provider)
        val targetTimeMs = calculateTriggerTime(
            timeStr = timeStr,
            intervalDays = intervalDays,
            nowMs = nowMs,
            lastSyncTimestamp = lastSyncTimestamp,
            savedNextAt = savedNextAt,
            resetFromUserChange = resetFromUserChange,
            afterRun = afterRun
        )

        val persistedNext = if (targetTimeMs <= nowMs + 1000L) {
            calculateNextScheduledOccurrence(timeStr, intervalDays, nowMs)
        } else {
            targetTimeMs
        }
        saveNextScheduledAt(context, provider, persistedNext)
        armAlarm(context, provider, targetTimeMs)

        val workName = workNameFor(provider)
        val workManager = WorkManager.getInstance(context)
        val isRunningNow = runCatching {
            workManager.getWorkInfosForUniqueWork(workName).get().any {
                it.state == WorkInfo.State.RUNNING
            }
        }.getOrDefault(false)

        if (isRunningNow) {
            // Never cancel a running worker with REPLACE
            scheduleBackupWorkerAfterCompletion(context, provider, targetTimeMs)
            return
        }

        val delayMs = (targetTimeMs - nowMs).coerceAtLeast(0L)
        enqueueBackupWork(context, provider, delayMs, forceReplace = forceReplace || delayMs == 0L)
        Log.d(
            TAG,
            "Scheduled ${provider.id} auto sync in ${delayMs / 60_000}m (${Date(targetTimeMs)})"
        )
    }

    private fun scheduleBackupWorkerAfterCompletion(
        context: Context,
        provider: SyncProvider,
        triggerAtMs: Long
    ) {
        val workName = workNameFor(provider)
        backgroundScope.launch {
            val workManager = WorkManager.getInstance(context)
            for (attempt in 0 until 15) {
                val running = runCatching {
                    workManager.getWorkInfosForUniqueWork(workName).get().any {
                        it.state == WorkInfo.State.RUNNING
                    }
                }.getOrDefault(false)
                if (!running) break
                delay(400L)
            }
            val delayMs = (triggerAtMs - System.currentTimeMillis()).coerceAtLeast(0L)
            enqueueBackupWork(context, provider, delayMs, forceReplace = true)
        }
    }

    private fun enqueueBackupWork(
        context: Context,
        provider: SyncProvider,
        delayMs: Long,
        forceReplace: Boolean
    ) {
        val workName = workNameFor(provider)
        val providerMode = providerModeFor(provider)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val builder = OneTimeWorkRequestBuilder<AutoSyncWorker>()
            .setConstraints(constraints)
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf(SyncWorker.KEY_SYNC_PROVIDER to providerMode))
            .addTag(workName)

        if (delayMs == 0L) {
            builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        }

        val policy = if (forceReplace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        WorkManager.getInstance(context).enqueueUniqueWork(workName, policy, builder.build())
    }

    private fun cancelProviderAlarmAndWork(context: Context, provider: SyncProvider) {
        clearNextScheduledAt(context, provider)
        cancelAlarm(context, provider)
        WorkManager.getInstance(context).cancelUniqueWork(workNameFor(provider))
    }

    private fun armAlarm(context: Context, provider: SyncProvider, triggerAtMs: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = buildAlarmPendingIntent(context, provider)
        val safeTrigger = triggerAtMs.coerceAtLeast(System.currentTimeMillis() + 5_000L)

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (alarmManager.canScheduleExactAlarms()) {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, safeTrigger, pendingIntent)
                } else {
                    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, safeTrigger, pendingIntent)
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, safeTrigger, pendingIntent)
            } else {
                alarmManager.setExact(AlarmManager.RTC_WAKEUP, safeTrigger, pendingIntent)
            }
            Log.d(TAG, "AlarmManager armed for ${provider.id} at ${Date(safeTrigger)}")
        } catch (se: SecurityException) {
            Log.w(TAG, "Exact alarm permission denied, falling back to setAndAllowWhileIdle", se)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, safeTrigger, pendingIntent)
                } else {
                    alarmManager.set(AlarmManager.RTC_WAKEUP, safeTrigger, pendingIntent)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error setting AlarmManager for ${provider.id}", e)
        }
    }

    private fun cancelAlarm(context: Context, provider: SyncProvider) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        runCatching {
            alarmManager.cancel(buildAlarmPendingIntent(context, provider))
        }
    }

    private fun buildAlarmPendingIntent(context: Context, provider: SyncProvider): PendingIntent {
        val intent = Intent(context, AutoSyncAlarmReceiver::class.java).apply {
            putExtra(AutoSyncAlarmReceiver.EXTRA_PROVIDER_ID, provider.id)
        }
        val requestCode = when (provider) {
            SyncProvider.YANDEX_DISK -> REQUEST_CODE_YANDEX
            SyncProvider.KARADAV -> REQUEST_CODE_KARADAV
            SyncProvider.GOOGLE_DRIVE -> 4103
            SyncProvider.ONEDRIVE -> 4104
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        return PendingIntent.getBroadcast(context, requestCode, intent, flags)
    }

    private fun calculateTriggerTime(
        timeStr: String,
        intervalDays: Int,
        nowMs: Long,
        lastSyncTimestamp: Long,
        savedNextAt: Long,
        resetFromUserChange: Boolean,
        afterRun: Boolean
    ): Long {
        val (targetHour, targetMinute) = parseTime(timeStr)
        val todayTarget = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, targetHour)
            set(Calendar.MINUTE, targetMinute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        if (resetFromUserChange) {
            // User explicitly toggled auto-sync or edited time/interval in Settings:
            // schedule at the very next occurrence of HH:mm (today if still ahead, otherwise tomorrow).
            val target = todayTarget.clone() as Calendar
            if (target.timeInMillis <= nowMs + 2_000L) {
                target.add(Calendar.DAY_OF_YEAR, 1)
            }
            return target.timeInMillis
        }

        if (afterRun) {
            return calculateNextScheduledOccurrence(timeStr, intervalDays, nowMs)
        }

        // App startup / Boot / Time change: preserve valid future schedule
        if (savedNextAt > nowMs + 2_000L) {
            return savedNextAt
        }

        // Missed scheduled window while device was off or in deep Doze
        if (savedNextAt in 1L..nowMs) {
            val ageMs = nowMs - savedNextAt
            if (ageMs <= MISSED_WINDOW_MAX_AGE_MS && lastSyncTimestamp < savedNextAt) {
                return nowMs
            }
        }

        // First initialization without saved schedule
        val target = todayTarget.clone() as Calendar
        if (target.timeInMillis <= nowMs + 2_000L) {
            target.add(Calendar.DAY_OF_YEAR, 1)
        }
        return target.timeInMillis
    }

    private fun calculateNextScheduledOccurrence(
        timeStr: String,
        intervalDays: Int,
        nowMs: Long
    ): Long {
        val safeInterval = intervalDays.coerceAtLeast(1)
        val (targetHour, targetMinute) = parseTime(timeStr)
        val target = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, targetHour)
            set(Calendar.MINUTE, targetMinute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        // If today's target has passed OR is within the next 10 minutes (e.g. just finished running around HH:mm),
        // advance by the configured intervalDays.
        if (target.timeInMillis <= nowMs + TimeUnit.MINUTES.toMillis(10)) {
            target.add(Calendar.DAY_OF_YEAR, safeInterval)
        }
        while (target.timeInMillis <= nowMs + 2_000L) {
            target.add(Calendar.DAY_OF_YEAR, safeInterval)
        }
        return target.timeInMillis
    }

    private fun parseTime(timeStr: String): Pair<Int, Int> {
        val parts = timeStr.split(":")
        val hour = (parts.getOrNull(0)?.toIntOrNull() ?: 3).coerceIn(0, 23)
        val minute = (parts.getOrNull(1)?.toIntOrNull() ?: 0).coerceIn(0, 59)
        return hour to minute
    }

    private fun workNameFor(provider: SyncProvider): String = when (provider) {
        SyncProvider.YANDEX_DISK -> "YandexAutoSyncWork"
        SyncProvider.KARADAV -> "KaraDavAutoSyncWork"
        SyncProvider.GOOGLE_DRIVE -> "GoogleDriveAutoSyncWork"
        SyncProvider.ONEDRIVE -> "OneDriveAutoSyncWork"
    }

    private fun providerModeFor(provider: SyncProvider): String = when (provider) {
        SyncProvider.YANDEX_DISK -> SyncWorker.PROVIDER_YANDEX
        SyncProvider.KARADAV -> SyncWorker.PROVIDER_KARADAV
        SyncProvider.GOOGLE_DRIVE -> SyncWorker.PROVIDER_GDRIVE
        SyncProvider.ONEDRIVE -> SyncWorker.PROVIDER_ONEDRIVE
    }

    private fun getNextScheduledAt(context: Context, provider: SyncProvider): Long {
        val prefs = context.getSharedPreferences(SCHEDULE_PREFS, Context.MODE_PRIVATE)
        return prefs.getLong("$KEY_NEXT_RUN_PREFIX${provider.id}", 0L)
    }

    private fun saveNextScheduledAt(context: Context, provider: SyncProvider, timestamp: Long) {
        val prefs = context.getSharedPreferences(SCHEDULE_PREFS, Context.MODE_PRIVATE)
        prefs.edit().putLong("$KEY_NEXT_RUN_PREFIX${provider.id}", timestamp).apply()
    }

    private fun clearNextScheduledAt(context: Context, provider: SyncProvider) {
        val prefs = context.getSharedPreferences(SCHEDULE_PREFS, Context.MODE_PRIVATE)
        prefs.edit().remove("$KEY_NEXT_RUN_PREFIX${provider.id}").apply()
    }
}
