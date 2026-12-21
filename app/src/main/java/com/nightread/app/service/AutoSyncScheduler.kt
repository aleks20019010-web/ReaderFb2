package com.nightread.app.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkRequest
import androidx.work.workDataOf
import com.nightread.app.data.KaraDavManager
import com.nightread.app.data.SettingsManager
import com.nightread.app.data.SyncProvider
import com.nightread.app.data.YandexDiskManager
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

object AutoSyncScheduler {
    private const val TAG = "AutoSyncScheduler"
    private const val SCHEDULE_PREFS = "auto_sync_schedule_prefs"
    private const val KEY_NEXT_RUN_PREFIX = "next_auto_sync_at_"
    private const val KEY_LAST_RESULT_TS_PREFIX = "last_auto_sync_ts_"
    private const val KEY_LAST_RESULT_OK_PREFIX = "last_auto_sync_ok_"
    private const val KEY_LAST_RESULT_MSG_PREFIX = "last_auto_sync_msg_"
    private const val REQUEST_CODE_YANDEX = 4101
    private const val REQUEST_CODE_KARADAV = 4102
    private const val MISSED_WINDOW_MAX_AGE_MS = 24L * 60L * 60L * 1000L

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
        } catch (e: Exception) {
            Log.e(TAG, "Error scheduling auto sync", e)
        }
    }

    /**
     * Вызывается из BroadcastReceiver по сигналу AlarmManager в заданное пользователем время.
     * Работает на отдельном имени работы (immediateWorkNameFor), чтобы не отменять и не конфликтовать
     * с отложенным плановым заданием WorkManager.
     */
    fun triggerImmediateAutoSyncFromAlarm(context: Context, provider: SyncProvider) {
        val appCtx = context.applicationContext
        try {
            if (!isProviderEnabledAndConfigured(appCtx, provider)) {
                cancelProviderAlarmAndWork(appCtx, provider)
                return
            }

            val immediateName = immediateWorkNameFor(provider)
            val providerMode = providerModeFor(provider)
            val workManager = WorkManager.getInstance(appCtx)

            // Immediately arm the next scheduled occurrence as safety net
            val (timeStr, intervalDays) = getScheduleConfig(appCtx, provider)
            val nextScheduledAt = calculateNextScheduledOccurrence(
                timeStr = timeStr,
                intervalDays = intervalDays,
                nowMs = System.currentTimeMillis()
            )
            saveNextScheduledAt(appCtx, provider, nextScheduledAt)
            armAlarm(appCtx, provider, nextScheduledAt)
            enqueueScheduledFutureWork(
                context = appCtx,
                provider = provider,
                triggerAtMs = nextScheduledAt,
                forceReplace = true
            )

            val isImmediateActive = runCatching {
                workManager.getWorkInfosForUniqueWork(immediateName).get().any {
                    it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED
                }
            }.getOrDefault(false)

            if (isImmediateActive) {
                Log.d(TAG, "$immediateName already active when alarm fired; skipping duplicate enqueue")
                return
            }

            enqueueImmediateWork(appCtx, provider, providerMode)
            Log.d(TAG, "Immediate auto sync enqueued from alarm for ${provider.id}")
        } catch (e: Exception) {
            Log.e(TAG, "Failed triggering immediate auto sync from alarm for ${provider.id}", e)
        }
    }

    /**
     * Вызывается синхронно из AutoSyncWorker для безопасного перепланирования следующего цикла.
     * Использует отдельное имя для плановой будущей задачи (delay > 0), поэтому текущий завершающийся
     * Worker не отменяет сам себя и расписание сохраняется в SQLite WorkManager до выхода из doWork().
     */
    fun onAutoSyncFinished(
        context: Context,
        providerMode: String,
        succeeded: Boolean
    ) {
        val appCtx = context.applicationContext
        val providers = resolveProviders(providerMode)
        val nowMs = System.currentTimeMillis()

        for (provider in providers) {
            if (!isProviderEnabledAndConfigured(appCtx, provider)) {
                cancelProviderAlarmAndWork(appCtx, provider)
                continue
            }

            val (timeStr, intervalDays) = getScheduleConfig(appCtx, provider)
            val nextScheduledAt = calculateNextScheduledOccurrence(
                timeStr = timeStr,
                intervalDays = intervalDays,
                nowMs = nowMs
            )

            val triggerAt = if (succeeded) {
                nextScheduledAt
            } else {
                val retryAt = nowMs + TimeUnit.MINUTES.toMillis(30)
                if (retryAt + TimeUnit.MINUTES.toMillis(10) < nextScheduledAt) {
                    retryAt
                } else {
                    nextScheduledAt
                }
            }

            saveNextScheduledAt(appCtx, provider, triggerAt)
            armAlarm(appCtx, provider, triggerAt)
            enqueueScheduledFutureWork(
                context = appCtx,
                provider = provider,
                triggerAtMs = triggerAt,
                forceReplace = true
            )
        }
    }

    fun scheduleRetryWhenBusy(context: Context, providerMode: String) {
        val appCtx = context.applicationContext
        val providers = resolveProviders(providerMode)
        val retryAt = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(15)
        for (provider in providers) {
            if (isProviderEnabledAndConfigured(appCtx, provider)) {
                saveNextScheduledAt(appCtx, provider, retryAt)
                armAlarm(appCtx, provider, retryAt)
                enqueueScheduledFutureWork(
                    context = appCtx,
                    provider = provider,
                    triggerAtMs = retryAt,
                    forceReplace = true
                )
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
            else -> SyncWorker.PROVIDER_ALL
        }
        onAutoSyncFinished(context, mode, succeeded = false)
    }

    fun recordAutoSyncOutcome(
        context: Context,
        provider: SyncProvider,
        succeeded: Boolean,
        message: String,
        timestampMs: Long = System.currentTimeMillis()
    ) {
        val prefs = context.getSharedPreferences(SCHEDULE_PREFS, Context.MODE_PRIVATE)
        prefs.edit()
            .putLong("$KEY_LAST_RESULT_TS_PREFIX${provider.id}", timestampMs)
            .putBoolean("$KEY_LAST_RESULT_OK_PREFIX${provider.id}", succeeded)
            .putString("$KEY_LAST_RESULT_MSG_PREFIX${provider.id}", message.take(120))
            .apply()
    }

    fun formatNextSyncSummary(context: Context, provider: SyncProvider): String? {
        val appCtx = context.applicationContext
        if (!isProviderEnabledAndConfigured(appCtx, provider)) return null

        val nextAt = getNextScheduledAt(appCtx, provider)
        if (nextAt <= 0L) return null
        val sdf = SimpleDateFormat("dd.MM в HH:mm", Locale.getDefault())
        return sdf.format(Date(nextAt))
    }

    fun formatLastSyncSummary(context: Context, provider: SyncProvider): String? {
        val prefs = context.getSharedPreferences(SCHEDULE_PREFS, Context.MODE_PRIVATE)
        val ts = prefs.getLong("$KEY_LAST_RESULT_TS_PREFIX${provider.id}", 0L)
        if (ts <= 0L) return null
        val ok = prefs.getBoolean("$KEY_LAST_RESULT_OK_PREFIX${provider.id}", false)
        val msg = prefs.getString("$KEY_LAST_RESULT_MSG_PREFIX${provider.id}", "").orEmpty()
        val sdf = SimpleDateFormat("dd.MM в HH:mm", Locale.getDefault())
        val timeText = sdf.format(Date(ts))
        return if (ok) {
            if (msg.isNotBlank()) "Последний: $timeText ($msg)" else "Последний: $timeText"
        } else {
            if (msg.isNotBlank()) "Ошибка ($timeText): $msg" else "Ошибка: $timeText"
        }
    }

    fun isProviderEnabledAndConfigured(context: Context, provider: SyncProvider): Boolean {
        return when (provider) {
            SyncProvider.YANDEX_DISK ->
                SettingsManager.isAutoSyncEnabled(context) && YandexDiskManager.isAuthorized(context)
            SyncProvider.KARADAV ->
                SettingsManager.isKaraDavAutoSyncEnabled(context) && KaraDavManager.isConfigured(context)
        }
    }

    fun workNameFor(provider: SyncProvider): String = when (provider) {
        SyncProvider.YANDEX_DISK -> "YandexAutoSyncWork"
        SyncProvider.KARADAV -> "KaraDavAutoSyncWork"
    }

    fun immediateWorkNameFor(provider: SyncProvider): String = when (provider) {
        SyncProvider.YANDEX_DISK -> "YandexAutoSyncImmediateWork"
        SyncProvider.KARADAV -> "KaraDavAutoSyncImmediateWork"
    }

    private fun resolveProviders(providerMode: String): List<SyncProvider> = when (providerMode) {
        SyncWorker.PROVIDER_YANDEX -> listOf(SyncProvider.YANDEX_DISK)
        SyncWorker.PROVIDER_KARADAV -> listOf(SyncProvider.KARADAV)
        else -> listOf(SyncProvider.YANDEX_DISK, SyncProvider.KARADAV)
    }

    private fun getScheduleConfig(context: Context, provider: SyncProvider): Pair<String, Int> = when (provider) {
        SyncProvider.YANDEX_DISK ->
            SettingsManager.getAutoSyncStartTime(context) to SettingsManager.getAutoSyncIntervalDays(context)
        SyncProvider.KARADAV ->
            SettingsManager.getKaraDavAutoSyncStartTime(context) to SettingsManager.getKaraDavAutoSyncIntervalDays(context)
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

        val runNow = targetTimeMs <= nowMs + 2_000L
        val futureTriggerMs = if (runNow) {
            calculateNextScheduledOccurrence(timeStr, intervalDays, nowMs)
        } else {
            targetTimeMs
        }

        saveNextScheduledAt(context, provider, futureTriggerMs)
        // Always arm AlarmManager for the future scheduled occurrence (never now+5s, which raced with immediate work)
        armAlarm(context, provider, futureTriggerMs)
        enqueueScheduledFutureWork(
            context = context,
            provider = provider,
            triggerAtMs = futureTriggerMs,
            forceReplace = forceReplace
        )

        if (runNow) {
            enqueueImmediateWork(context, provider, providerModeFor(provider))
            Log.d(TAG, "Missed window detected for ${provider.id}; running immediate auto sync now, next=${Date(futureTriggerMs)}")
        } else {
            val delayMin = ((futureTriggerMs - nowMs).coerceAtLeast(0L)) / 60_000L
            Log.d(TAG, "Scheduled ${provider.id} auto sync in ${delayMin}m (${Date(futureTriggerMs)})")
        }
    }

    private fun enqueueImmediateWork(
        context: Context,
        provider: SyncProvider,
        providerMode: String
    ) {
        val immediateName = immediateWorkNameFor(provider)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<AutoSyncWorker>()
            .setConstraints(constraints)
            .setInputData(workDataOf(SyncWorker.KEY_SYNC_PROVIDER to providerMode))
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                WorkRequest.MIN_BACKOFF_MILLIS,
                TimeUnit.MILLISECONDS
            )
            .addTag(immediateName)
            .build()

        // KEEP ensures duplicate alarms or startup checks never cancel an active/queued immediate run
        WorkManager.getInstance(context).enqueueUniqueWork(immediateName, ExistingWorkPolicy.KEEP, request)
    }

    private fun enqueueScheduledFutureWork(
        context: Context,
        provider: SyncProvider,
        triggerAtMs: Long,
        forceReplace: Boolean
    ) {
        val workName = workNameFor(provider)
        val providerMode = providerModeFor(provider)
        val delayMs = (triggerAtMs - System.currentTimeMillis()).coerceAtLeast(TimeUnit.MINUTES.toMillis(1))

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<AutoSyncWorker>()
            .setConstraints(constraints)
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf(SyncWorker.KEY_SYNC_PROVIDER to providerMode))
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                WorkRequest.MIN_BACKOFF_MILLIS,
                TimeUnit.MILLISECONDS
            )
            .addTag(workName)
            .build()

        val policy = if (forceReplace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        WorkManager.getInstance(context).enqueueUniqueWork(workName, policy, request)
    }

    private fun cancelProviderAlarmAndWork(context: Context, provider: SyncProvider) {
        clearNextScheduledAt(context, provider)
        cancelAlarm(context, provider)
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(workNameFor(provider))
        wm.cancelUniqueWork(immediateWorkNameFor(provider))
    }

    private fun armAlarm(context: Context, provider: SyncProvider, triggerAtMs: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = buildAlarmPendingIntent(context, provider)
        val safeTrigger = triggerAtMs.coerceAtLeast(System.currentTimeMillis() + 15_000L)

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
            val target = todayTarget.clone() as Calendar
            if (target.timeInMillis <= nowMs + 2_000L) {
                target.add(Calendar.DAY_OF_YEAR, 1)
            }
            return target.timeInMillis
        }

        if (afterRun) {
            return calculateNextScheduledOccurrence(timeStr, intervalDays, nowMs)
        }

        // Preserve valid future schedule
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

    private fun providerModeFor(provider: SyncProvider): String = when (provider) {
        SyncProvider.YANDEX_DISK -> SyncWorker.PROVIDER_YANDEX
        SyncProvider.KARADAV -> SyncWorker.PROVIDER_KARADAV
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
