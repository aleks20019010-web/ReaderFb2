package com.nightread.app.service

import android.content.Context
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.nightread.app.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext

/**
 * WorkManager для фоновой авто-синхронизации со всеми настроенными источниками (Яндекс Диск и/или KaraDAV).
 */
class AutoSyncWorker(
    context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    private fun createNotificationChannel(context: Context) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            try {
                val name = "Авто-синхронизация"
                val descriptionText = "Уведомления о процессе авто-синхронизации книг"
                val importance = android.app.NotificationManager.IMPORTANCE_LOW
                val channel = android.app.NotificationChannel("yandex_auto_sync_channel", name, importance).apply {
                    description = descriptionText
                }
                val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                notificationManager.createNotificationChannel(channel)
            } catch (e: Exception) {
                Log.e("AUTO_SYNC_WORKER", "Failed to create notification channel", e)
            }
        }
    }

    private fun resolveTargetBackends(context: Context, providerMode: String): List<SyncBackend> {
        return when (providerMode) {
            SyncWorker.PROVIDER_YANDEX -> listOf(YandexSyncBackend(context)).filter {
                it.isConfigured(context) && SettingsManager.isAutoSyncEnabled(context)
            }
            SyncWorker.PROVIDER_KARADAV -> listOf(KaraDavSyncBackend(context)).filter {
                it.isConfigured(context) && SettingsManager.isKaraDavAutoSyncEnabled(context)
            }
            else -> SyncBackendFactory.getConfiguredBackends(context).filter { backend ->
                when (backend.provider) {
                    SyncProvider.YANDEX_DISK -> SettingsManager.isAutoSyncEnabled(context)
                    SyncProvider.KARADAV -> SettingsManager.isKaraDavAutoSyncEnabled(context)
                }
            }
        }
    }

    override suspend fun doWork(): Result {
        val context = applicationContext
        val providerMode = inputData.getString(SyncWorker.KEY_SYNC_PROVIDER) ?: SyncWorker.PROVIDER_ALL
        Log.d("AUTO_SYNC_WORKER", "AutoSyncWorker: Начало выполнения фоновой авто-синхронизации ($providerMode)")

        if (SyncSettingsManager.isSyncing(context)) {
            Log.d("AUTO_SYNC_WORKER", "AutoSyncWorker: Синхронизация уже выполняется, пропускаем")
            return Result.success()
        }

        val backends = resolveTargetBackends(context, providerMode)
        if (backends.isEmpty()) {
            Log.d("AUTO_SYNC_WORKER", "AutoSyncWorker: Нет настроенных или включенных провайдеров для режима $providerMode")
            return Result.success()
        }

        val reachableBackends = backends.filter { it.hasNetworkConnection(context) }
        if (reachableBackends.isEmpty()) {
            Log.e("AUTO_SYNC_WORKER", "AutoSyncWorker: Нет сетевого подключения, авто-синхронизация прервана")
            rescheduleAfterRun(context, providerMode)
            return Result.failure()
        }

        val fileManager = SyncFileManager(context)
        val stateRepo = SyncStateRepository(context)

        try {
            SyncCancellationManager.reset()
            stateRepo.updateState(true, "STARTED", 0)
            createNotificationChannel(context)

            return withContext(Dispatchers.IO) {
                var progressTracker: SyncProgressTracker? = null
                try {
                    SyncSettingsManager.setSyncing(context, true)

                    val cloudService = CloudFileService(context)
                    val sha1Extractor = Sha1Extractor()
                    val db = AppDatabase.getDatabase(context)
                    val cacheManager = SyncCacheManager(db.cloudFileDao())

                    var anySucceeded = false
                    var lastError: Throwable? = null
                    var totalUploaded = 0
                    var totalDownloaded = 0
                    val job = coroutineContext[Job]
                    job?.invokeOnCompletion { cause ->
                        if (cause != null) {
                            SyncCancellationManager.setCancelled(true)
                        }
                    }

                    for (backend in reachableBackends) {
                        if (SyncCancellationManager.isCancelled()) {
                            throw CancellationException("Авто-синхронизация отменена")
                        }

                        progressTracker?.stop()
                        val tracker = SyncProgressTracker(context, backend.displayName, silent = true)
                        progressTracker = tracker

                        val orch = SyncOrchestrator(
                            context = context,
                            cloudService = cloudService,
                            sha1Extractor = sha1Extractor,
                            cacheManager = cacheManager,
                            progressTracker = tracker,
                            backend = backend
                        )

                        try {
                            val stats = orch.syncInternal(
                                finalizeUiState = false,
                                priorUploaded = totalUploaded,
                                priorDownloaded = totalDownloaded
                            )
                            totalUploaded = stats.uploadedCount
                            totalDownloaded = stats.downloadedCount
                            anySucceeded = true
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            Log.w("AUTO_SYNC_WORKER", "Auto-sync skipped/failed for ${backend.displayName}: ${e.message}")
                            lastError = e
                        }
                    }

                    if (SyncCancellationManager.isCancelled()) {
                        throw CancellationException("Авто-синхронизация отменена")
                    }

                    if (!anySucceeded && lastError != null) {
                        throw lastError
                    }

                    stateRepo.updateState(false, "COMPLETED", 100)
                    Result.success()
                } catch (e: CancellationException) {
                    Log.d("AUTO_SYNC_WORKER", "AutoSyncWorker cancelled", e)
                    stateRepo.updateState(false, "CANCELLED", 0)
                    Result.failure()
                } catch (e: Throwable) {
                    SyncErrorHandler.logError("AutoSyncWorker", e, false)
                    stateRepo.updateState(false, "ERROR", 0, SyncErrorHandler.getUserFriendlyMessage(e))
                    Result.failure()
                } finally {
                    progressTracker?.stop()
                    SyncSettingsManager.setSyncing(context, false)
                    SyncCancellationManager.reset()
                    fileManager.cleanup()
                    rescheduleAfterRun(context, providerMode)
                }
            }
        } catch (e: CancellationException) {
            Log.d("AUTO_SYNC_WORKER", "AutoSyncWorker outer cancelled", e)
            SyncSettingsManager.setSyncing(context, false)
            SyncCancellationManager.reset()
            rescheduleAfterRun(context, providerMode)
            return Result.failure()
        } catch (e: Throwable) {
            SyncErrorHandler.logError("AutoSyncWorker Fatal", e, false)
            try {
                SyncSettingsManager.setSyncing(context, false)
                SyncCancellationManager.reset()
                rescheduleAfterRun(context, providerMode)
            } catch (ex: Throwable) {
                Log.e("AUTO_SYNC_WORKER", "Failed to reset syncing flag on fatal error", ex)
            }
            return Result.failure()
        }
    }

    private fun rescheduleAfterRun(context: Context, providerMode: String) {
        val now = System.currentTimeMillis()
        if ((providerMode == SyncWorker.PROVIDER_YANDEX || providerMode == SyncWorker.PROVIDER_ALL) &&
            SettingsManager.isAutoSyncEnabled(context) &&
            YandexDiskManager.isAuthorized(context)
        ) {
            val lastSync = YandexDiskManager.getLastSyncTimestamp(context)
            val intervalMs = SettingsManager.getAutoSyncIntervalDays(context) * 24 * 60 * 60 * 1000L
            val isOverdue = lastSync == 0L || (now - lastSync) >= intervalMs
            if (isOverdue) {
                AutoSyncScheduler.scheduleRetryAfterFailure(context, SyncProvider.YANDEX_DISK)
            } else {
                AutoSyncScheduler.scheduleAutoSync(context, forceReplace = true, targetProvider = SyncProvider.YANDEX_DISK)
            }
        }
        if ((providerMode == SyncWorker.PROVIDER_KARADAV || providerMode == SyncWorker.PROVIDER_ALL) &&
            SettingsManager.isKaraDavAutoSyncEnabled(context) &&
            KaraDavManager.isConfigured(context)
        ) {
            val lastSync = KaraDavManager.getLastSyncTimestamp(context)
            val intervalMs = SettingsManager.getKaraDavAutoSyncIntervalDays(context) * 24 * 60 * 60 * 1000L
            val isOverdue = lastSync == 0L || (now - lastSync) >= intervalMs
            if (isOverdue) {
                AutoSyncScheduler.scheduleRetryAfterFailure(context, SyncProvider.KARADAV)
            } else {
                AutoSyncScheduler.scheduleAutoSync(context, forceReplace = true, targetProvider = SyncProvider.KARADAV)
            }
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val context = applicationContext
        createNotificationChannel(context)

        val notification = NotificationCompat.Builder(context, "yandex_auto_sync_channel")
            .setContentTitle("Авто-синхронизация книг")
            .setContentText("Выполняется автоматическая синхронизация книг...")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, 0, true)
            .build()

        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            ForegroundInfo(2003, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(2003, notification)
        }
    }
}
