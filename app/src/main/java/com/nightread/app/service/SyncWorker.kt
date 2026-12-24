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
 * WorkManager для фоновой синхронизации с Яндекс Диском и/или KaraDAV.
 */
class SyncWorker(
    context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    companion object {
        const val KEY_SYNC_PROVIDER = "SYNC_PROVIDER"
        const val PROVIDER_YANDEX = "YANDEX_DISK"
        const val PROVIDER_KARADAV = "KARADAV"
        const val PROVIDER_ALL = "ALL"
        private const val TAG = "SYNC_WORKER"
    }

    private fun createNotificationChannel(context: Context) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            try {
                val name = "Синхронизация"
                val descriptionText = "Уведомления о процессе синхронизации книг"
                val importance = android.app.NotificationManager.IMPORTANCE_LOW
                val channel = android.app.NotificationChannel("yandex_sync_channel", name, importance).apply {
                    description = descriptionText
                }
                val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                notificationManager.createNotificationChannel(channel)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to create notification channel", e)
            }
        }
    }

    private fun resolveBackends(context: Context, mode: String): List<SyncBackend> {
        return when (mode) {
            PROVIDER_YANDEX -> listOf(YandexSyncBackend(context)).filter { it.isConfigured(context) }
            PROVIDER_KARADAV -> listOf(KaraDavSyncBackend(context)).filter { it.isConfigured(context) }
            else -> SyncBackendFactory.getConfiguredBackends(context)
        }
    }

    override suspend fun doWork(): Result {
        Log.d(TAG, "SyncWorker: Начало выполнения фоновой синхронизации")
        val context = applicationContext
        val providerMode = inputData.getString(KEY_SYNC_PROVIDER) ?: PROVIDER_ALL

        val isAuto = inputData.getBoolean("is_auto", false)
        if (isAuto) {
            val workManager = androidx.work.WorkManager.getInstance(context)
            val manualWorkInfos = try {
                workManager.getWorkInfosForUniqueWork("YandexSyncUniqueWork").get()
            } catch (_: Exception) {
                emptyList()
            }
            val isManualRunning = manualWorkInfos.any { it.state == androidx.work.WorkInfo.State.RUNNING }
            if (isManualRunning || SyncSettingsManager.isSyncing(context)) {
                Log.d(TAG, "SyncWorker: Ручная синхронизация уже выполняется, пропускаем")
                return Result.success()
            }

            val db = AppDatabase.getDatabase(context)
            val hasBooks = try {
                db.bookDao().getAllSha1s().isNotEmpty()
            } catch (_: Exception) {
                false
            }
            if (!hasBooks) {
                Log.d(TAG, "SyncWorker: В базе данных нет книг, пропускаем авто-синхронизацию")
                return Result.success()
            }
        }

        val backends = resolveBackends(context, providerMode)
        if (backends.isEmpty()) {
            val err = when (providerMode) {
                PROVIDER_KARADAV -> "Ошибка: Настройте подключение к KaraDAV"
                PROVIDER_YANDEX -> "Ошибка: Авторизуйтесь на Яндекс Диске"
                else -> "Нет настроенных источников синхронизации"
            }
            Log.e(TAG, "SyncWorker: $err")
            YandexSyncState.update {
                it.copy(
                    isRunning = false,
                    stage = YandexSyncState.Stage.ERROR,
                    statusText = err,
                    finished = true,
                    success = false,
                    error = err
                )
            }
            return Result.failure()
        }

        val reachableBackends = backends.filter { it.hasNetworkConnection(context) }
        if (reachableBackends.isEmpty()) {
            val err = if (backends.size == 1 && backends.first().provider == SyncProvider.KARADAV) {
                "Нет подключения к домашней сети (Wi-Fi / LAN)"
            } else {
                "Отсутствует подключение к сети"
            }
            Log.e(TAG, "SyncWorker: $err")
            YandexSyncState.update {
                it.copy(
                    isRunning = false,
                    stage = YandexSyncState.Stage.ERROR,
                    statusText = err,
                    finished = true,
                    success = false,
                    error = err
                )
            }
            return Result.failure()
        }

        val combinedTitle = backends.joinToString(" и ") { it.displayName }
        val fileManager = SyncFileManager(context)
        val stateRepo = SyncStateRepository(context)

        try {
            SyncCancellationManager.reset()
            stateRepo.updateState(true, "STARTED", 0)
            YandexSyncState.update {
                it.copy(
                    isRunning = true,
                    stage = YandexSyncState.Stage.PREPARING,
                    statusText = "Подготовка к синхронизации ($combinedTitle)...",
                    finished = false,
                    error = null,
                    providerTitle = combinedTitle
                )
            }

            createNotificationChannel(context)
            try {
                setForeground(getForegroundInfo())
            } catch (e: Throwable) {
                Log.w(TAG, "Не удалось запустить foreground режим для WorkManager", e)
            }

            return withContext(Dispatchers.IO) {
                var progressTracker: SyncProgressTracker? = null
                var terminalUiFinalized = false
                try {
                    SyncSettingsManager.setSyncing(context, true)

                    val cloudService = CloudFileService(context)
                    val sha1Extractor = Sha1Extractor()
                    val db = AppDatabase.getDatabase(context)
                    val cacheManager = SyncCacheManager(db.cloudFileDao())

                    var totalUploaded = 0
                    var totalDownloaded = 0
                    val job = coroutineContext[Job]
                    job?.invokeOnCompletion { cause ->
                        if (cause != null) {
                            SyncCancellationManager.setCancelled(true)
                        }
                    }

                    val isMulti = reachableBackends.size > 1
                    val succeededProviders = mutableListOf<String>()
                    val failedErrors = mutableListOf<String>()
                    var lastFailure: Throwable? = null

                    for (backend in reachableBackends) {
                        if (SyncCancellationManager.isCancelled()) {
                            throw CancellationException("Синхронизация отменена")
                        }
                        progressTracker?.stop()
                        val tracker = SyncProgressTracker(context, backend.displayName)
                        progressTracker = tracker
                        tracker.startStage("Подготовка", 0, "Подключение к ${backend.displayName}...")

                        val orch = SyncOrchestrator(
                            context = context,
                            cloudService = cloudService,
                            sha1Extractor = sha1Extractor,
                            cacheManager = cacheManager,
                            progressTracker = tracker,
                            backend = backend
                        )

                        if (!isMulti) {
                            try {
                                val stats = orch.syncInternal(
                                    finalizeUiState = true,
                                    priorUploaded = totalUploaded,
                                    priorDownloaded = totalDownloaded
                                )
                                terminalUiFinalized = true
                                val deltaUp = (stats.uploadedCount - totalUploaded).coerceAtLeast(0)
                                val deltaDown = (stats.downloadedCount - totalDownloaded).coerceAtLeast(0)
                                totalUploaded = stats.uploadedCount
                                totalDownloaded = stats.downloadedCount
                                succeededProviders.add(backend.displayName)
                                if (AutoSyncScheduler.isProviderEnabledAndConfigured(context, backend.provider)) {
                                    val msg = if (deltaUp > 0 || deltaDown > 0) {
                                        "вручную: скачано $deltaDown, загружено $deltaUp"
                                    } else {
                                        "вручную: всё актуально"
                                    }
                                    AutoSyncScheduler.recordAutoSyncOutcome(context, backend.provider, true, msg)
                                }
                            } catch (ce: CancellationException) {
                                terminalUiFinalized = !YandexSyncState.state.value.isRunning
                                throw ce
                            } catch (t: Throwable) {
                                terminalUiFinalized = !YandexSyncState.state.value.isRunning
                                throw t
                            }
                        } else {
                            try {
                                val stats = orch.syncInternal(
                                    finalizeUiState = false,
                                    priorUploaded = totalUploaded,
                                    priorDownloaded = totalDownloaded
                                )
                                val deltaUp = (stats.uploadedCount - totalUploaded).coerceAtLeast(0)
                                val deltaDown = (stats.downloadedCount - totalDownloaded).coerceAtLeast(0)
                                totalUploaded = stats.uploadedCount
                                totalDownloaded = stats.downloadedCount
                                succeededProviders.add(backend.displayName)
                                if (AutoSyncScheduler.isProviderEnabledAndConfigured(context, backend.provider)) {
                                    val msg = if (deltaUp > 0 || deltaDown > 0) {
                                        "вручную: скачано $deltaDown, загружено $deltaUp"
                                    } else {
                                        "вручную: всё актуально"
                                    }
                                    AutoSyncScheduler.recordAutoSyncOutcome(context, backend.provider, true, msg)
                                }
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (t: Throwable) {
                                SyncErrorHandler.logError("SyncWorker (${backend.displayName})", t, true)
                                lastFailure = t
                                val friendly = SyncErrorHandler.getUserFriendlyMessage(t)
                                failedErrors.add("${backend.displayName}: $friendly")
                            }
                        }
                    }

                    if (SyncCancellationManager.isCancelled()) {
                        throw CancellationException("Синхронизация отменена")
                    }

                    if (isMulti) {
                        if (succeededProviders.isEmpty() && lastFailure != null) {
                            val combinedErr = failedErrors.joinToString("\n")
                            progressTracker?.finishStage("Ошибка", combinedErr)
                            progressTracker?.showFinalNotification("Синхронизация прервана", combinedErr, false)
                            YandexSyncState.update {
                                it.copy(
                                    isRunning = false,
                                    stage = YandexSyncState.Stage.ERROR,
                                    statusText = combinedErr,
                                    finished = true,
                                    success = false,
                                    error = combinedErr,
                                    downloadedCount = totalDownloaded,
                                    uploadedCount = totalUploaded,
                                    providerTitle = combinedTitle
                                )
                            }
                            terminalUiFinalized = true
                            throw Exception(combinedErr, lastFailure)
                        } else if (failedErrors.isNotEmpty()) {
                            val partialMsg = "Готово (${succeededProviders.joinToString(", ")}), но с ошибками:\n" +
                                failedErrors.joinToString("\n")
                            progressTracker?.finishStage("Завершено с ошибками", partialMsg)
                            progressTracker?.showFinalNotification("Синхронизация завершена с ошибками", partialMsg, false)
                            stateRepo.updateState(false, "ERROR", 100, partialMsg)
                            YandexSyncState.update {
                                it.copy(
                                    isRunning = false,
                                    stage = YandexSyncState.Stage.ERROR,
                                    statusText = partialMsg,
                                    finished = true,
                                    success = false,
                                    error = partialMsg,
                                    downloadedCount = totalDownloaded,
                                    uploadedCount = totalUploaded,
                                    providerTitle = combinedTitle
                                )
                            }
                            terminalUiFinalized = true
                            return@withContext Result.failure()
                        } else {
                            val progressOnly = SyncSettingsManager.isSyncProgressAndNotesOnly(context)
                            val finishMsg = if (progressOnly) {
                                "Прогресс чтения и заметки ($combinedTitle) синхронизированы!"
                            } else {
                                "Синхронизация завершена! Загружено: $totalUploaded, скачано: $totalDownloaded"
                            }
                            progressTracker?.finishStage("Завершено", finishMsg)
                            progressTracker?.showFinalNotification("Синхронизация завершена", finishMsg, true)
                            YandexSyncState.update {
                                it.copy(
                                    isRunning = false,
                                    stage = YandexSyncState.Stage.COMPLETED,
                                    statusText = finishMsg,
                                    finished = true,
                                    success = true,
                                    downloadedCount = totalDownloaded,
                                    uploadedCount = totalUploaded,
                                    providerTitle = combinedTitle
                                )
                            }
                            terminalUiFinalized = true
                        }
                    }

                    stateRepo.updateState(false, "COMPLETED", 100)
                    Result.success()
                } catch (e: CancellationException) {
                    Log.d(TAG, "SyncWorker cancelled", e)
                    if (!terminalUiFinalized) {
                        progressTracker?.finishStage("Отмена", "Синхронизация отменена пользователем")
                        progressTracker?.showFinalNotification("Синхронизация отменена", "Операция была отменена пользователем.", false)
                        YandexSyncState.update {
                            it.copy(
                                isRunning = false,
                                stage = YandexSyncState.Stage.IDLE,
                                statusText = "Синхронизация отменена",
                                finished = true,
                                success = false,
                                error = "Синхронизация отменена"
                            )
                        }
                    }
                    stateRepo.updateState(false, "CANCELLED", 0)
                    Result.failure()
                } catch (e: Throwable) {
                    SyncErrorHandler.logError("SyncWorker", e, false)
                    val errMsg = SyncErrorHandler.getUserFriendlyMessage(e)
                    if (!terminalUiFinalized) {
                        val tracker = progressTracker
                        if (tracker != null) {
                            tracker.showFinalNotification("Ошибка синхронизации", errMsg, false)
                        } else {
                            runCatching {
                                (context.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager)?.cancel(2002)
                            }
                        }
                        YandexSyncState.update {
                            it.copy(
                                isRunning = false,
                                stage = YandexSyncState.Stage.ERROR,
                                statusText = errMsg,
                                finished = true,
                                success = false,
                                error = errMsg
                            )
                        }
                    }
                    stateRepo.updateState(false, "ERROR", 0, errMsg)
                    Result.failure()
                } finally {
                    progressTracker?.stop()
                    SyncSettingsManager.setSyncing(context, false)
                    SyncCancellationManager.reset()
                    fileManager.cleanup()
                }
            }
        } catch (e: CancellationException) {
            Log.d(TAG, "SyncWorker cancelled before completion", e)
            runCatching {
                (context.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager)?.cancel(2002)
            }
            stateRepo.updateState(false, "CANCELLED", 0)
            YandexSyncState.update {
                it.copy(
                    isRunning = false,
                    stage = YandexSyncState.Stage.IDLE,
                    statusText = "Синхронизация отменена",
                    finished = true,
                    success = false,
                    error = "Синхронизация отменена"
                )
            }
            SyncSettingsManager.setSyncing(context, false)
            SyncCancellationManager.reset()
            return Result.failure()
        } catch (e: Throwable) {
            SyncErrorHandler.logError("SyncWorker Fatal", e, false)
            val errMsg = e.localizedMessage ?: "Критическая ошибка синхронизации"
            YandexSyncState.update {
                it.copy(
                    isRunning = false,
                    stage = YandexSyncState.Stage.ERROR,
                    statusText = errMsg,
                    finished = true,
                    success = false,
                    error = errMsg
                )
            }
            try {
                SyncSettingsManager.setSyncing(context, false)
                SyncCancellationManager.reset()
            } catch (ex: Throwable) {
                Log.e(TAG, "Failed to reset syncing flag on fatal error", ex)
            }
            return Result.failure()
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val context = applicationContext
        createNotificationChannel(context)

        val notification = NotificationCompat.Builder(context, "yandex_sync_channel")
            .setContentTitle("Синхронизация книг")
            .setContentText("Запуск фоновой синхронизации...")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, 0, true)
            .build()

        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            ForegroundInfo(2002, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(2002, notification)
        }
    }
}
