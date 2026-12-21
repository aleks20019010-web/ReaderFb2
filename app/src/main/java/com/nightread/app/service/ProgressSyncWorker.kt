package com.nightread.app.service

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkRequest
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.nightread.app.data.AutoSyncStatus
import com.nightread.app.data.CloudProgressSyncHelper
import com.nightread.app.data.KaraDavManager
import com.nightread.app.data.SyncBackendFactory
import com.nightread.app.data.SyncCancellationManager
import com.nightread.app.data.SyncSettingsManager
import com.nightread.app.data.YandexDiskManager
import java.util.concurrent.TimeUnit

/**
 * Lightweight background worker that uploads reading progress when closing a book
 * or minimizing the app, constrained to active network connectivity.
 */
class ProgressSyncWorker(
    context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        if (!SyncSettingsManager.isAutoProgressPushEnabled(ctx)) {
            Log.d(TAG, "Auto progress push disabled by user, skipping")
            SyncSettingsManager.setAutoSyncStatus(ctx, AutoSyncStatus.DISABLED)
            return Result.success()
        }

        val sha1 = inputData.getString(KEY_BOOK_SHA1) ?: return Result.failure()
        val charOffset = inputData.getInt(KEY_CHAR_OFFSET, -1)
        val localTimestamp = inputData.getLong(KEY_TIMESTAMP, 0L)
        if (charOffset <= 0) return Result.success()

        if (SyncBackendFactory.getConfiguredBackends(ctx).isEmpty()) {
            Log.d(TAG, "No sync providers configured, skipping progress push")
            SyncSettingsManager.setAutoSyncStatus(ctx, AutoSyncStatus.IDLE)
            return Result.success()
        }

        if (SyncSettingsManager.isSyncing(ctx)) {
            Log.d(TAG, "Full sync is currently active; retrying progress push later for SHA1=$sha1")
            SyncSettingsManager.setAutoSyncStatus(ctx, AutoSyncStatus.DEFERRED)
            return Result.retry()
        }

        if (SyncCancellationManager.isCancelled()) {
            // Stale cancel flag from a previously finished manual sync must not block OkHttp here.
            SyncCancellationManager.reset()
        }

        if (!SyncSettingsManager.hasUnsyncedProgress(ctx, sha1, charOffset, localTimestamp)) {
            Log.d(TAG, "Progress already pushed for SHA1=$sha1 (offset=$charOffset), skipping")
            return Result.success()
        }

        Log.d(TAG, "Starting background progress sync for book: SHA1=$sha1, offset=$charOffset")
        SyncSettingsManager.setAutoSyncStatus(ctx, AutoSyncStatus.SYNCING)
        return try {
            val uploaded = CloudProgressSyncHelper.pushProgressToConfiguredBackends(
                context = ctx,
                sha1 = sha1,
                progressChar = charOffset,
                respectGlobalCancel = false
            )
            if (uploaded) {
                SyncSettingsManager.markProgressPushed(ctx, sha1, charOffset, localTimestamp)
                SyncSettingsManager.setAutoSyncStatus(ctx, AutoSyncStatus.SUCCESS)
                Log.d(TAG, "Background progress sync completed for SHA1=$sha1 (offset=$charOffset)")
                Result.success()
            } else {
                Log.d(TAG, "Background progress sync deferred (no reachable backend) for SHA1=$sha1")
                SyncSettingsManager.setAutoSyncStatus(ctx, AutoSyncStatus.DEFERRED)
                if (runAttemptCount >= MAX_RETRIES) Result.success() else Result.retry()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            SyncSettingsManager.setAutoSyncStatus(ctx, AutoSyncStatus.DEFERRED)
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Error uploading progress in background for SHA1=$sha1 (attempt=$runAttemptCount)", e)
            SyncSettingsManager.setAutoSyncStatus(ctx, AutoSyncStatus.DEFERRED)
            if (runAttemptCount >= MAX_RETRIES) Result.failure() else Result.retry()
        }
    }

    companion object {
        private const val TAG = "ProgressSyncWorker"
        private const val WORK_TAG = "AutoProgressSyncWork"
        private const val KEY_BOOK_SHA1 = "BOOK_SHA1"
        private const val KEY_CHAR_OFFSET = "CHAR_OFFSET"
        private const val KEY_TIMESTAMP = "LOCAL_TIMESTAMP"
        private const val MAX_RETRIES = 3

        private fun hasAnyConfiguredProvider(context: Context): Boolean {
            return YandexDiskManager.isAuthorized(context) || KaraDavManager.isConfigured(context)
        }

        /**
         * Enqueues a lightweight progress upload task with NetworkType.CONNECTED constraint,
         * short coalescing delay, and exponential backoff.
         */
        fun scheduleProgressSync(
            context: Context,
            sha1: String,
            charOffset: Int,
            timestamp: Long = 0L,
            delaySeconds: Long = 2L
        ) {
            val appCtx = context.applicationContext
            if (sha1.isBlank() || charOffset <= 0) return
            if (!SyncSettingsManager.isAutoProgressPushEnabled(appCtx)) return
            if (!hasAnyConfiguredProvider(appCtx)) return

            val effectiveTs = if (timestamp > 0L) timestamp else System.currentTimeMillis()
            if (!SyncSettingsManager.hasUnsyncedProgress(appCtx, sha1, charOffset, effectiveTs)) {
                return
            }

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val data = workDataOf(
                KEY_BOOK_SHA1 to sha1,
                KEY_CHAR_OFFSET to charOffset,
                KEY_TIMESTAMP to effectiveTs
            )

            val workRequest = OneTimeWorkRequestBuilder<ProgressSyncWorker>()
                .setConstraints(constraints)
                .setInputData(data)
                .setInitialDelay(delaySeconds.coerceAtLeast(0L), TimeUnit.SECONDS)
                .addTag(WORK_TAG)
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    WorkRequest.MIN_BACKOFF_MILLIS,
                    TimeUnit.MILLISECONDS
                )
                .build()

            WorkManager.getInstance(appCtx).enqueueUniqueWork(
                "ProgressSync_$sha1",
                ExistingWorkPolicy.REPLACE,
                workRequest
            )
            SyncSettingsManager.setAutoSyncStatus(appCtx, AutoSyncStatus.PENDING)
            Log.d(TAG, "Enqueued background progress sync for SHA1=$sha1, offset=$charOffset, delay=${delaySeconds}s")
        }

        /**
         * Checks the most recently read book and schedules a background progress push
         * if there are unsynced local changes (e.g., when the user minimizes the app).
         */
        fun schedulePendingSync(context: Context, delaySeconds: Long = 3L) {
            val appCtx = context.applicationContext
            if (!SyncSettingsManager.isAutoProgressPushEnabled(appCtx)) return
            if (!hasAnyConfiguredProvider(appCtx)) return

            val lastSha1 = SyncSettingsManager.getLastReadBookSha1(appCtx) ?: return
            val sp = appCtx.getSharedPreferences("reader_prefs", Context.MODE_PRIVATE)
            val offset = sp.getInt("book_char_offset_$lastSha1", -1)
            val timestamp = sp.getLong("book_last_timestamp_$lastSha1", 0L)
            if (offset > 0 && SyncSettingsManager.hasUnsyncedProgress(appCtx, lastSha1, offset, timestamp)) {
                scheduleProgressSync(appCtx, lastSha1, offset, timestamp, delaySeconds)
            }
        }
    }
}
