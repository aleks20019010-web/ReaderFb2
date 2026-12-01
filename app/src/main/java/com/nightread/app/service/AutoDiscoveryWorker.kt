package com.nightread.app.service

import android.content.Context
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.nightread.app.data.AppDatabase
import com.nightread.app.util.StoragePermissionHelper
import java.util.concurrent.TimeUnit

class AutoDiscoveryWorker(
    private val context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        val isContentTrigger = inputData.getBoolean(KEY_RESCHEDULE_CONTENT_TRIGGER, false)
        Log.d(TAG, "Starting background auto-discovery scan (contentTrigger=$isContentTrigger)")
        try {
            if (!StoragePermissionHelper.hasStoragePermission(context)) {
                Log.d(TAG, "Storage permission not granted, skipping background discovery")
                return Result.success()
            }

            val bookDao = AppDatabase.getDatabase(context).bookDao()
            val scanner = com.nightread.app.scanner.LibraryScanner.getInstance(context, bookDao)
            if (scanner.isScanning) {
                Log.d(TAG, "Scan already in progress, skipping background worker run")
                return Result.success()
            }

            val initialCount = try { bookDao.getBooksCount() } catch (_: Throwable) { 0 }
            scanner.scanBooks(force = false, silent = true).join()
            val newCount = try { bookDao.getBooksCount() } catch (_: Throwable) { initialCount }

            val added = newCount - initialCount
            Log.d(TAG, "Finished background auto-discovery scan (added=$added)")
            return Result.success()
        } catch (e: Throwable) {
            Log.e(TAG, "Error in auto-discovery scan", e)
            return Result.retry()
        } finally {
            if (isContentTrigger) {
                scheduleContentTriggered(context)
            }
        }
    }

    companion object {
        private const val TAG = "AutoDiscoveryWorker"
        private const val WORK_NAME = "AutoDiscoveryWorker"
        private const val CONTENT_TRIGGER_WORK_NAME = "AutoDiscoveryContentTrigger"
        private const val KEY_RESCHEDULE_CONTENT_TRIGGER = "reschedule_content_trigger"

        /**
         * Periodic background incremental scan every 1 hour (only imports new books).
         */
        fun schedule(context: Context) {
            try {
                val workRequest = PeriodicWorkRequestBuilder<AutoDiscoveryWorker>(
                    1, TimeUnit.HOURS
                ).build()

                WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                    WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    workRequest
                )
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to schedule periodic auto-discovery", e)
            }
        }

        /**
         * Zero-battery Android MediaStore watcher: wakes up automatically in the background
         * shortly after any new file is added to external storage (browser, Telegram, etc.).
         */
        fun scheduleContentTriggered(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
            try {
                val constraints = Constraints.Builder()
                    .addContentUriTrigger(MediaStore.Files.getContentUri("external"), true)
                    .setTriggerContentUpdateDelay(4, TimeUnit.SECONDS)
                    .setTriggerContentMaxDelay(15, TimeUnit.SECONDS)
                    .build()

                val workRequest = OneTimeWorkRequestBuilder<AutoDiscoveryWorker>()
                    .setConstraints(constraints)
                    .setInputData(workDataOf(KEY_RESCHEDULE_CONTENT_TRIGGER to true))
                    .addTag(CONTENT_TRIGGER_WORK_NAME)
                    .build()

                WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                    CONTENT_TRIGGER_WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    workRequest
                )
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to schedule content-triggered auto-discovery", e)
            }
        }

        fun runOnce(context: Context) {
            val workRequest = OneTimeWorkRequestBuilder<AutoDiscoveryWorker>()
                .addTag("AutoDiscoveryOnce")
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                "AutoDiscoveryOnce",
                ExistingWorkPolicy.KEEP,
                workRequest
            )
        }

        fun cancel(context: Context) {
            val wm = WorkManager.getInstance(context.applicationContext)
            wm.cancelUniqueWork(WORK_NAME)
            wm.cancelUniqueWork(CONTENT_TRIGGER_WORK_NAME)
        }
    }
}
