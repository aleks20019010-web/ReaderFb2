package com.nightread.app.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nightread.app.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
            else -> SyncBackendFactory.getConfiguredBackends(context).filter { backend ->
                when (backend.provider) {
                    SyncProvider.YANDEX_DISK -> SettingsManager.isAutoSyncEnabled(context)
                    SyncProvider.KARADAV -> SettingsManager.isKaraDavAutoSyncEnabled(context)
                }
            }
        }
    }

    companion object {
        private const val MAX_TRANSIENT_RETRIES = 3
        private const val IN_WORKER_RETRY_DELAY_MS = 4_000L
    }

    override suspend fun doWork(): Result {
        val context = applicationContext
        val providerMode = inputData.getString(SyncWorker.KEY_SYNC_PROVIDER) ?: SyncWorker.PROVIDER_ALL
        Log.d("AUTO_SYNC_WORKER", "AutoSyncWorker: Начало выполнения фоновой авто-синхронизации ($providerMode, attempt=$runAttemptCount)")

        if (SyncSettingsManager.isSyncing(context) || YandexSyncState.state.value.isRunning) {
            val manualRunning = runCatching {
                WorkManager.getInstance(context)
                    .getWorkInfosForUniqueWork("YandexSyncUniqueWork")
                    .get()
                    .any { it.state == WorkInfo.State.RUNNING }
            }.getOrDefault(false)

            if (manualRunning) {
                Log.d("AUTO_SYNC_WORKER", "AutoSyncWorker: Ручная синхронизация уже выполняется, откладываем авто-синхронизацию")
                AutoSyncScheduler.scheduleRetryWhenBusy(context, providerMode)
                return Result.success()
            } else {
                Log.w("AUTO_SYNC_WORKER", "AutoSyncWorker: Сброс зависшего флага isSyncing перед запуском авто-синхронизации")
                SyncSettingsManager.setSyncing(context, false)
                YandexSyncState.reset()
                SyncCancellationManager.reset()
            }
        }

        val backends = resolveTargetBackends(context, providerMode)
        if (backends.isEmpty()) {
            Log.d("AUTO_SYNC_WORKER", "AutoSyncWorker: Нет настроенных или включенных провайдеров для режима $providerMode")
            return Result.success()
        }

        // Promote to foreground dataSync service (matching manual SyncWorker) so Doze/VPN/battery saver
        // does not restrict DNS resolution or kill background network requests.
        createNotificationChannel(context)
        try {
            setForeground(getForegroundInfo())
        } catch (e: Throwable) {
            Log.w("AUTO_SYNC_WORKER", "Не удалось перевести AutoSyncWorker в foreground режим", e)
        }

        var reachableBackends = backends.filter { it.hasNetworkConnection(context) }
        if (reachableBackends.isEmpty()) {
            // Brief wait in case radio/VPN is still waking up from Doze
            delay(3_000L)
            reachableBackends = backends.filter { it.hasNetworkConnection(context) }
        }
        if (reachableBackends.isEmpty()) {
            val canRetry = runAttemptCount < MAX_TRANSIENT_RETRIES
            Log.e("AUTO_SYNC_WORKER", "AutoSyncWorker: Нет сетевого подключения (canRetry=$canRetry)")
            for (backend in backends) {
                val msg = if (backend.provider == SyncProvider.KARADAV) {
                    if (canRetry) "ожидание Wi-Fi / LAN (повтор)" else "нет Wi-Fi / LAN"
                } else {
                    if (canRetry) "ожидание сети (повтор)" else "нет сети"
                }
                AutoSyncScheduler.recordAutoSyncOutcome(context, backend.provider, false, msg)
            }
            if (canRetry) {
                return Result.retry()
            }
            AutoSyncScheduler.onAutoSyncFinished(context, providerMode, succeeded = false)
            return Result.success()
        }

        val fileManager = SyncFileManager(context)
        val stateRepo = SyncStateRepository(context)
        var workerSucceeded = false
        var willRetryWithWorkManager = false

        try {
            SyncCancellationManager.reset()
            stateRepo.updateState(true, "STARTED", 0)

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
                            val stats = try {
                                orch.syncInternal(
                                    finalizeUiState = false,
                                    priorUploaded = totalUploaded,
                                    priorDownloaded = totalDownloaded
                                )
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (firstErr: Exception) {
                                if (!SyncErrorHandler.isTransientNetworkError(firstErr) || SyncCancellationManager.isCancelled()) {
                                    throw firstErr
                                }
                                Log.w("AUTO_SYNC_WORKER", "Transient network/DNS error for ${backend.displayName}, retrying in ${IN_WORKER_RETRY_DELAY_MS}ms: ${firstErr.message}")
                                delay(IN_WORKER_RETRY_DELAY_MS)
                                orch.syncInternal(
                                    finalizeUiState = false,
                                    priorUploaded = totalUploaded,
                                    priorDownloaded = totalDownloaded
                                )
                            }
                            val deltaUp = (stats.uploadedCount - totalUploaded).coerceAtLeast(0)
                            val deltaDown = (stats.downloadedCount - totalDownloaded).coerceAtLeast(0)
                            totalUploaded = stats.uploadedCount
                            totalDownloaded = stats.downloadedCount
                            anySucceeded = true
                            val okMsg = if (deltaUp > 0 || deltaDown > 0) {
                                "скачано $deltaDown, загружено $deltaUp"
                            } else {
                                "всё актуально"
                            }
                            AutoSyncScheduler.recordAutoSyncOutcome(context, backend.provider, true, okMsg)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            val isTransient = SyncErrorHandler.isTransientNetworkError(e)
                            val willRetry = isTransient && runAttemptCount < MAX_TRANSIENT_RETRIES
                            val friendly = SyncErrorHandler.getUserFriendlyMessage(e)
                            Log.w("AUTO_SYNC_WORKER", "Auto-sync skipped/failed for ${backend.displayName} (transient=$isTransient, retry=$willRetry): $friendly")
                            val statusMsg = if (willRetry) {
                                "Ожидание сети/DNS — повтор (${runAttemptCount + 1}/$MAX_TRANSIENT_RETRIES)"
                            } else {
                                friendly
                            }
                            AutoSyncScheduler.recordAutoSyncOutcome(context, backend.provider, false, statusMsg)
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
                    val summaryMsg = when {
                        totalUploaded > 0 || totalDownloaded > 0 ->
                            "Скачано: $totalDownloaded, загружено: $totalUploaded"
                        progressAndNotesOnly ->
                            "Прогресс и заметки обновлены"
                        else -> "Книги актуальны"
                    }
                    postQuietResultNotification(
                        context = context,
                        title = "Авто-синхронизация завершена",
                        text = summaryMsg
                    )

                    Result.success()
                } catch (e: CancellationException) {
                    Log.d("AUTO_SYNC_WORKER", "AutoSyncWorker cancelled", e)
                    stateRepo.updateState(false, "CANCELLED", 0)
                    Result.failure()
                } catch (e: Throwable) {
                    val isTransient = SyncErrorHandler.isTransientNetworkError(e)
                    if (isTransient && runAttemptCount < MAX_TRANSIENT_RETRIES) {
                        willRetryWithWorkManager = true
                        Log.w("AUTO_SYNC_WORKER", "Transient error in AutoSyncWorker, scheduling WorkManager retry #${runAttemptCount + 1}", e)
                        stateRepo.updateState(false, "RETRY", 0, "Повтор после ошибки сети/DNS")
                        Result.retry()
                    } else {
                        SyncErrorHandler.logError("AutoSyncWorker", e, false)
                        val friendly = SyncErrorHandler.getUserFriendlyMessage(e)
                        stateRepo.updateState(false, "ERROR", 0, friendly)
                        postQuietResultNotification(
                            context = context,
                            title = "Ошибка авто-синхронизации",
                            text = friendly
                        )
                        Result.failure()
                    }
                } finally {
                    progressTracker?.stop()
                    SyncSettingsManager.setSyncing(context, false)
                    SyncCancellationManager.reset()
                    fileManager.cleanup()
                    if (!willRetryWithWorkManager) {
                        AutoSyncScheduler.onAutoSyncFinished(context, providerMode, succeeded = workerSucceeded)
                    }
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

    private fun postQuietResultNotification(context: Context, title: String, text: String) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) return
            }
            val notification = NotificationCompat.Builder(context, "yandex_auto_sync_channel")
                .setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build()
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
            nm?.notify(2004, notification)
        } catch (e: Exception) {
            Log.w("AUTO_SYNC_WORKER", "Could not post auto-sync result notification", e)
        }
    }
}
