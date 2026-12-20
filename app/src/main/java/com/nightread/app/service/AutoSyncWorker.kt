package com.nightread.app.service

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nightread.app.data.*
import com.nightread.app.ui.CustomToast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext

/**
 * WorkManager для тихой фоновой авто-синхронизации со всеми настроенными источниками (Яндекс Диск и/или KaraDAV).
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
            SyncWorker.PROVIDER_GDRIVE -> listOf(GoogleDriveSyncBackend(context)).filter {
                it.isConfigured(context) && SettingsManager.isGoogleDriveAutoSyncEnabled(context)
            }
            SyncWorker.PROVIDER_ONEDRIVE -> listOf(OneDriveSyncBackend(context)).filter {
                it.isConfigured(context) && SettingsManager.isOneDriveAutoSyncEnabled(context)
            }
            else -> SyncBackendFactory.getConfiguredBackends(context).filter { backend ->
                when (backend.provider) {
                    SyncProvider.YANDEX_DISK -> SettingsManager.isAutoSyncEnabled(context)
                    SyncProvider.KARADAV -> SettingsManager.isKaraDavAutoSyncEnabled(context)
                    SyncProvider.GOOGLE_DRIVE -> SettingsManager.isGoogleDriveAutoSyncEnabled(context)
                    SyncProvider.ONEDRIVE -> SettingsManager.isOneDriveAutoSyncEnabled(context)
                }
            }
        }
    }

    override suspend fun doWork(): Result {
        val context = applicationContext
        val providerMode = inputData.getString(SyncWorker.KEY_SYNC_PROVIDER) ?: SyncWorker.PROVIDER_ALL
        Log.d("AUTO_SYNC_WORKER", "AutoSyncWorker: Начало выполнения фоновой авто-синхронизации ($providerMode)")

        if (SyncSettingsManager.isSyncing(context) || YandexSyncState.state.value.isRunning) {
            val manualRunning = runCatching {
                WorkManager.getInstance(context)
                    .getWorkInfosForUniqueWork("YandexSyncUniqueWork")
                    .get()
                    .any { it.state == WorkInfo.State.RUNNING }
            }.getOrDefault(false)

            if (manualRunning || YandexSyncState.state.value.isRunning) {
                Log.d("AUTO_SYNC_WORKER", "AutoSyncWorker: Ручная синхронизация уже выполняется, откладываем авто-синхронизацию")
                AutoSyncScheduler.scheduleRetryWhenBusy(context, providerMode)
                return Result.success()
            } else {
                Log.w("AUTO_SYNC_WORKER", "AutoSyncWorker: Сброс зависшего флага isSyncing перед запуском авто-синхронизации")
                SyncSettingsManager.setSyncing(context, false)
                SyncCancellationManager.reset()
            }
        }

        val backends = resolveTargetBackends(context, providerMode)
        if (backends.isEmpty()) {
            Log.d("AUTO_SYNC_WORKER", "AutoSyncWorker: Нет настроенных или включенных провайдеров для режима $providerMode")
            return Result.success()
        }

        val reachableBackends = backends.filter { it.hasNetworkConnection(context) }
        if (reachableBackends.isEmpty()) {
            Log.e("AUTO_SYNC_WORKER", "AutoSyncWorker: Нет сетевого подключения, авто-синхронизация перенесена")
            AutoSyncScheduler.onAutoSyncFinished(context, providerMode, succeeded = false)
            return Result.failure()
        }

        val fileManager = SyncFileManager(context)
        val stateRepo = SyncStateRepository(context)
        var workerSucceeded = false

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

                    workerSucceeded = true
                    stateRepo.updateState(false, "COMPLETED", 100)

                    val progressAndNotesOnly = SyncSettingsManager.isSyncProgressAndNotesOnly(context)
                    val toastMsg = when {
                        totalUploaded > 0 || totalDownloaded > 0 ->
                            "Автосинхронизация: скачано $totalDownloaded, загружено $totalUploaded"
                        progressAndNotesOnly ->
                            "Автосинхронизация: прогресс и заметки обновлены"
                        else -> null
                    }
                    if (toastMsg != null) {
                        Handler(Looper.getMainLooper()).post {
                            runCatching { CustomToast.show(context, toastMsg) }
                        }
                    }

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
                    AutoSyncScheduler.onAutoSyncFinished(context, providerMode, succeeded = workerSucceeded)
                }
            }
        } catch (e: CancellationException) {
            Log.d("AUTO_SYNC_WORKER", "AutoSyncWorker outer cancelled", e)
            SyncSettingsManager.setSyncing(context, false)
            SyncCancellationManager.reset()
            AutoSyncScheduler.onAutoSyncFinished(context, providerMode, succeeded = false)
            return Result.failure()
        } catch (e: Throwable) {
            SyncErrorHandler.logError("AutoSyncWorker Fatal", e, false)
            try {
                SyncSettingsManager.setSyncing(context, false)
                SyncCancellationManager.reset()
                AutoSyncScheduler.onAutoSyncFinished(context, providerMode, succeeded = false)
            } catch (ex: Throwable) {
                Log.e("AUTO_SYNC_WORKER", "Failed to reset syncing flag on fatal error", ex)
            }
            return Result.failure()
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
