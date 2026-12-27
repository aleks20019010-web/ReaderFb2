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
import com.nightread.app.data.AutoSyncStatus
import com.nightread.app.data.CloudProgressSyncHelper
import com.nightread.app.data.KaraDavManager
import com.nightread.app.data.SyncBackendFactory
import com.nightread.app.data.SyncCancellationManager
import com.nightread.app.data.SyncOutboxManager
import com.nightread.app.data.SyncSettingsManager
import com.nightread.app.data.YandexDiskManager
import java.util.concurrent.TimeUnit

/**
 * Lightweight background worker that drains the durable offline outbox of reading progress
 * and dirty notes when closing a book, minimizing the app, or regaining connectivity.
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

        val backends = SyncBackendFactory.getConfiguredBackends(ctx)
        if (backends.isEmpty()) {
            Log.d(TAG, "No sync providers configured, skipping progress push")
            SyncSettingsManager.setAutoSyncStatus(ctx, AutoSyncStatus.IDLE)
            return Result.success()
        }

        if (SyncSettingsManager.isSyncing(ctx)) {
            Log.d(TAG, "Full sync is currently active; retrying outbox drain later")
            SyncSettingsManager.setAutoSyncStatus(ctx, AutoSyncStatus.DEFERRED)
            return Result.retry()
        }

        if (SyncCancellationManager.isCancelled()) {
            // Stale cancel flag from a previously finished manual sync must not block OkHttp here.
            SyncCancellationManager.reset()
        }

        // Seed outbox with inputData fallback if invoked with legacy single-book parameters
        val inputSha1 = inputData.getString(KEY_BOOK_SHA1)
        val inputOffset = inputData.getInt(KEY_CHAR_OFFSET, -1)
        val inputTs = inputData.getLong(KEY_TIMESTAMP, 0L)
        if (!inputSha1.isNullOrBlank() && inputOffset > 0 &&
            SyncSettingsManager.hasUnsyncedProgress(ctx, inputSha1, inputOffset, inputTs)
        ) {
            SyncOutboxManager.enqueueProgress(ctx, inputSha1, inputOffset, inputTs)
        }

        val pendingEntries = SyncOutboxManager.getPendingProgressEntries(ctx)
        val dirtyMetaBookIds = SyncOutboxManager.getDirtyMetaBookIds(ctx)
        val notesDirty = SyncOutboxManager.isNotesDirty(ctx)
        val bookmarksDirty = SyncOutboxManager.isBookmarksDirty(ctx)
        val profileDirty = SyncOutboxManager.isProfileDirty(ctx)
        val flagsDirty = SyncOutboxManager.isLibraryFlagsDirty(ctx)
        val bookMetaDirty = SyncOutboxManager.isBookMetadataDirty(ctx)
        val ttsDirty = SyncOutboxManager.isTtsDictionaryDirty(ctx)
        val statsDirty = SyncOutboxManager.isReadingStatsDirty(ctx)
        if (!SyncOutboxManager.hasPending(ctx)) {
            Log.d(TAG, "Outbox is empty, nothing to push")
            return Result.success()
        }

        Log.d(
            TAG,
            "Draining sync outbox: progressEntries=${pendingEntries.size}, metaBooks=${dirtyMetaBookIds.size}, " +
                "notesDirty=$notesDirty, bookmarksDirty=$bookmarksDirty, profile=$profileDirty, flags=$flagsDirty, bookMeta=$bookMetaDirty, tts=$ttsDirty, stats=$statsDirty"
        )
        SyncSettingsManager.setAutoSyncStatus(ctx, AutoSyncStatus.SYNCING)

        var anySuccess = false
        var anyFailure = false

        try {
            for (entry in pendingEntries) {
                if (!SyncSettingsManager.hasUnsyncedProgress(ctx, entry.sha1, entry.charOffset, entry.timestamp)) {
                    SyncOutboxManager.markProgressUploaded(ctx, entry.sha1, entry.charOffset, entry.timestamp)
                    continue
                }
                try {
                    val uploaded = CloudProgressSyncHelper.pushProgressToConfiguredBackends(
                        context = ctx,
                        sha1 = entry.sha1,
                        progressChar = entry.charOffset,
                        respectGlobalCancel = false
                    )
                    if (uploaded) {
                        SyncSettingsManager.markProgressPushed(ctx, entry.sha1, entry.charOffset, entry.timestamp)
                        SyncOutboxManager.markProgressUploaded(ctx, entry.sha1, entry.charOffset, entry.timestamp)
                        anySuccess = true
                        Log.d(TAG, "Uploaded queued progress for SHA1=${entry.sha1} (offset=${entry.charOffset})")
                    } else {
                        SyncOutboxManager.recordAttemptFailure(ctx, entry.sha1, "No reachable backend")
                        anyFailure = true
                        Log.d(TAG, "Deferred queued progress (no reachable backend) for SHA1=${entry.sha1}")
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    SyncOutboxManager.recordAttemptFailure(ctx, entry.sha1, e.message)
                    anyFailure = true
                    Log.e(TAG, "Error uploading queued progress for SHA1=${entry.sha1}", e)
                }
            }

            if (notesDirty || bookmarksDirty || dirtyMetaBookIds.isNotEmpty()) {
                val metaSyncStartedAt = System.currentTimeMillis()
                var allGlobalMetaOk = true
                val bookMetaOkMap = HashMap<String, Boolean>(dirtyMetaBookIds.size)
                for (bookId in dirtyMetaBookIds) {
                    bookMetaOkMap[bookId] = true
                }
                var metaSucceededAny = false

                for (backend in backends) {
                    if (!backend.isConfigured(ctx) || !backend.hasNetworkConnection(ctx)) {
                        allGlobalMetaOk = false
                        for (bookId in dirtyMetaBookIds) {
                            bookMetaOkMap[bookId] = false
                        }
                        continue
                    }
                    try {
                        if (dirtyMetaBookIds.isNotEmpty()) {
                            for (bookId in dirtyMetaBookIds) {
                                var healthy = false
                                CloudProgressSyncHelper.syncBookMetaWithBackend(
                                    context = ctx,
                                    backend = backend,
                                    targetBookSha1 = bookId,
                                    clearDirtyFlags = false,
                                    onHealthResult = { healthy = it }
                                )
                                if (healthy) {
                                    metaSucceededAny = true
                                } else {
                                    bookMetaOkMap[bookId] = false
                                }
                            }
                        } else {
                            var healthy = false
                            CloudProgressSyncHelper.syncBookMetaWithBackend(
                                context = ctx,
                                backend = backend,
                                clearDirtyFlags = false,
                                onHealthResult = { healthy = it }
                            )
                            if (healthy) {
                                metaSucceededAny = true
                            } else {
                                allGlobalMetaOk = false
                            }
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        allGlobalMetaOk = false
                        for (bookId in dirtyMetaBookIds) {
                            bookMetaOkMap[bookId] = false
                        }
                        Log.w(TAG, "Failed syncing dirty book meta to ${backend.displayName}: ${e.message}")
                    }
                }

                if (dirtyMetaBookIds.isNotEmpty()) {
                    for ((bookId, ok) in bookMetaOkMap) {
                        if (ok) {
                            SyncOutboxManager.markBookMetaSynced(ctx, bookId, metaSyncStartedAt)
                        }
                    }
                } else if (allGlobalMetaOk) {
                    if (notesDirty) SyncOutboxManager.markNotesSynced(ctx, metaSyncStartedAt)
                    if (bookmarksDirty) SyncOutboxManager.markBookmarksSynced(ctx, metaSyncStartedAt)
                }

                val stillMetaDirty = SyncOutboxManager.isNotesDirty(ctx) ||
                    SyncOutboxManager.isBookmarksDirty(ctx) ||
                    SyncOutboxManager.getDirtyMetaBookIds(ctx).isNotEmpty()
                if (metaSucceededAny) {
                    anySuccess = true
                }
                if (stillMetaDirty) {
                    anyFailure = true
                }
            }

            if (profileDirty || flagsDirty || bookMetaDirty || ttsDirty || statsDirty) {
                val profileSyncStartedAt = System.currentTimeMillis()
                var allProfileOk = true
                var allFlagsOk = true
                var allBookMetaOk = true
                var allTtsOk = true
                var allStatsOk = true
                var profileSyncedAny = false
                for (backend in backends) {
                    if (!backend.isConfigured(ctx) || !backend.hasNetworkConnection(ctx)) {
                        if (profileDirty) allProfileOk = false
                        if (flagsDirty) allFlagsOk = false
                        if (bookMetaDirty) allBookMetaOk = false
                        if (ttsDirty) allTtsOk = false
                        if (statsDirty) allStatsOk = false
                        continue
                    }
                    try {
                        val res = com.nightread.app.data.CloudProfileSyncHelper.syncDirtyProfileItemsDetailed(
                            context = ctx,
                            backend = backend,
                            forceProfile = profileDirty,
                            forceFlags = flagsDirty,
                            forceTts = ttsDirty,
                            forceStats = statsDirty,
                            forceBookMetadata = bookMetaDirty,
                            clearDirtyFlags = false
                        )
                        if (res.anySucceeded) profileSyncedAny = true
                        if (!res.profileOk) allProfileOk = false
                        if (!res.flagsOk) allFlagsOk = false
                        if (!res.bookMetaOk) allBookMetaOk = false
                        if (!res.ttsOk) allTtsOk = false
                        if (!res.statsOk) allStatsOk = false
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (profileDirty) allProfileOk = false
                        if (flagsDirty) allFlagsOk = false
                        if (bookMetaDirty) allBookMetaOk = false
                        if (ttsDirty) allTtsOk = false
                        if (statsDirty) allStatsOk = false
                        Log.w(TAG, "Failed syncing dirty profile data to ${backend.displayName}: ${e.message}")
                    }
                }
                if (profileDirty && allProfileOk) SyncOutboxManager.markProfileSynced(ctx, profileSyncStartedAt)
                if (flagsDirty && allFlagsOk) SyncOutboxManager.markLibraryFlagsSynced(ctx, profileSyncStartedAt)
                if (bookMetaDirty && allBookMetaOk) SyncOutboxManager.markBookMetadataSynced(ctx, profileSyncStartedAt)
                if (ttsDirty && allTtsOk) SyncOutboxManager.markTtsDictionarySynced(ctx, profileSyncStartedAt)
                if (statsDirty && allStatsOk) SyncOutboxManager.markReadingStatsSynced(ctx, profileSyncStartedAt)

                val stillProfileDirty = SyncOutboxManager.isProfileDirty(ctx) ||
                    SyncOutboxManager.isLibraryFlagsDirty(ctx) ||
                    SyncOutboxManager.isBookMetadataDirty(ctx) ||
                    SyncOutboxManager.isTtsDictionaryDirty(ctx) ||
                    SyncOutboxManager.isReadingStatsDirty(ctx)
                if (profileSyncedAny) {
                    anySuccess = true
                }
                if (stillProfileDirty) {
                    anyFailure = true
                }
            }

            SyncOutboxManager.refreshPendingCount(ctx)
            val stillPending = SyncOutboxManager.hasPending(ctx)

            return if (!stillPending && !anyFailure) {
                SyncSettingsManager.setAutoSyncStatus(ctx, AutoSyncStatus.SUCCESS)
                Result.success()
            } else {
                // Keep failed entries safely inside SyncOutboxManager — never silently drop them.
                SyncSettingsManager.setAutoSyncStatus(
                    ctx,
                    if (anySuccess) AutoSyncStatus.PENDING else AutoSyncStatus.DEFERRED
                )
                if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.success()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            SyncOutboxManager.refreshPendingCount(ctx)
            SyncSettingsManager.setAutoSyncStatus(ctx, AutoSyncStatus.DEFERRED)
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error draining sync outbox (attempt=$runAttemptCount)", e)
            SyncOutboxManager.refreshPendingCount(ctx)
            SyncSettingsManager.setAutoSyncStatus(ctx, AutoSyncStatus.DEFERRED)
            return if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.success()
        }
    }

    companion object {
        private const val TAG = "ProgressSyncWorker"
        private const val WORK_TAG = "AutoProgressSyncWork"
        private const val UNIQUE_OUTBOX_WORK = "ProgressSync_Outbox"
        private const val KEY_BOOK_SHA1 = "BOOK_SHA1"
        private const val KEY_CHAR_OFFSET = "CHAR_OFFSET"
        private const val KEY_TIMESTAMP = "LOCAL_TIMESTAMP"
        private const val MAX_RETRIES = 3

        private fun hasAnyConfiguredProvider(context: Context): Boolean {
            return YandexDiskManager.isAuthorized(context) || KaraDavManager.isConfigured(context)
        }

        private fun enqueueOutboxDrain(context: Context, delaySeconds: Long) {
            val appCtx = context.applicationContext
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val workRequest = OneTimeWorkRequestBuilder<ProgressSyncWorker>()
                .setConstraints(constraints)
                .setInitialDelay(delaySeconds.coerceAtLeast(0L), TimeUnit.SECONDS)
                .addTag(WORK_TAG)
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    WorkRequest.MIN_BACKOFF_MILLIS,
                    TimeUnit.MILLISECONDS
                )
                .build()

            WorkManager.getInstance(appCtx).enqueueUniqueWork(
                UNIQUE_OUTBOX_WORK,
                ExistingWorkPolicy.REPLACE,
                workRequest
            )
            SyncSettingsManager.setAutoSyncStatus(appCtx, AutoSyncStatus.PENDING)
        }

        /**
         * Persists the book's reading progress into the durable offline outbox and enqueues
         * a lightweight background drain task with NetworkType.CONNECTED constraint.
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

            val effectiveTs = if (timestamp > 0L) timestamp else System.currentTimeMillis()
            if (!SyncSettingsManager.hasUnsyncedProgress(appCtx, sha1, charOffset, effectiveTs)) {
                return
            }

            // Always persist to the durable outbox so switching books offline never loses Book A.
            SyncOutboxManager.enqueueProgress(appCtx, sha1, charOffset, effectiveTs)

            if (!SyncSettingsManager.isAutoProgressPushEnabled(appCtx)) return
            if (!hasAnyConfiguredProvider(appCtx)) return

            enqueueOutboxDrain(appCtx, delaySeconds)
            Log.d(TAG, "Enqueued outbox drain for SHA1=$sha1, offset=$charOffset, delay=${delaySeconds}s")
        }

        /**
         * Checks the durable outbox (plus the most recently read book for legacy fallback)
         * and schedules a background drain whenever unsynced progress or dirty notes exist.
         */
        fun schedulePendingSync(context: Context, delaySeconds: Long = 3L) {
            val appCtx = context.applicationContext

            val lastSha1 = SyncSettingsManager.getLastReadBookSha1(appCtx)
            if (lastSha1 != null) {
                val sp = appCtx.getSharedPreferences("reader_prefs", Context.MODE_PRIVATE)
                val offset = sp.getInt("book_char_offset_$lastSha1", -1)
                val timestamp = sp.getLong("book_last_timestamp_$lastSha1", 0L)
                if (offset > 0 && SyncSettingsManager.hasUnsyncedProgress(appCtx, lastSha1, offset, timestamp)) {
                    SyncOutboxManager.enqueueProgress(appCtx, lastSha1, offset, timestamp)
                }
            }

            SyncOutboxManager.refreshPendingCount(appCtx)
            if (!SyncOutboxManager.hasPending(appCtx)) return
            if (!SyncSettingsManager.isAutoProgressPushEnabled(appCtx)) return
            if (!hasAnyConfiguredProvider(appCtx)) return

            enqueueOutboxDrain(appCtx, delaySeconds)
            Log.d(TAG, "Scheduled pending outbox drain (count=${SyncOutboxManager.getPendingCount(appCtx)})")
        }
    }
}
