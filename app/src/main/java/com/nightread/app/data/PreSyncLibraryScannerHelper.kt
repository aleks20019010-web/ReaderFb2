package com.nightread.app.data

import android.content.Context
import android.util.Log
import com.nightread.app.scanner.LibraryScanner
import com.nightread.app.scanner.ScannerPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/**
 * Ensures local books scattered across device folders are indexed in Room before sync
 * compares local vs. cloud files (preventing redundant re-downloads after a clean reinstall
 * or when new books were placed into arbitrary folders prior to tapping Sync).
 */
object PreSyncLibraryScannerHelper {

    private const val TAG = "PreSyncScanner"
    private const val EMPTY_DB_FULL_RESCAN_INTERVAL_MS = 15_000L
    private const val CANCEL_POLL_INTERVAL_MS = 200L

    internal fun shouldRunFullInitialScan(
        lastScanTime: Long,
        localBookCount: Int,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (lastScanTime <= 0L) return true
        if (localBookCount == 0 && (nowMs - lastScanTime) >= EMPTY_DB_FULL_RESCAN_INTERVAL_MS) {
            return true
        }
        return false
    }

    /**
     * Runs a silent local scan before cloud comparison when:
     * - No library scan has completed yet (fresh reinstall) or the local DB is empty -> full scan (`force = true`),
     *   which walks internal storage + secondary volumes + MediaStore across arbitrary folders.
     * - Otherwise (when not in `progressAndNotesOnly` mode) -> fast incremental scan (`force = false`) covering
     *   MediaStore, priority directories, custom folders, and folders where known library books reside.
     */
    suspend fun ensureLocalLibraryScanned(
        context: Context,
        bookDao: BookDao,
        progressAndNotesOnly: Boolean,
        onStatus: ((String) -> Unit)? = null
    ): Boolean {
        currentCoroutineContext().ensureActive()
        if (SyncCancellationManager.isCancelled()) {
            throw CancellationException("Синхронизация отменена")
        }

        val scannerPrefs = ScannerPreferences(context)
        val initialLastScan = scannerPrefs.getLastScanTime()
        val initialCount = runCatching { bookDao.getBooksCount() }.getOrDefault(0)
        var shouldForceFull = shouldRunFullInitialScan(initialLastScan, initialCount)

        if (!shouldForceFull && progressAndNotesOnly) {
            return false
        }

        val scanner = LibraryScanner.getInstance(context, bookDao)

        // If another scan is already running, wait for it cleanly first so we don't collide
        // or return prematurely if a full initial scan is still required afterward.
        if (scanner.isScanning) {
            onStatus?.invoke("Ожидание завершения сканирования библиотеки...")
            val activeJob = scanner.scanBooks(force = false, silent = true)
            awaitJobRespectingSyncCancel(activeJob, scanner = scanner, cancelScannerOnAbort = false)
            if (!shouldForceFull) {
                return true
            }
            val afterCount = runCatching { bookDao.getBooksCount() }.getOrDefault(0)
            val afterLastScan = scannerPrefs.getLastScanTime()
            shouldForceFull = shouldRunFullInitialScan(afterLastScan, afterCount)
            if (!shouldForceFull) {
                return true
            }
        }

        val statusLabel = if (shouldForceFull) {
            "Сканирование папок устройства..."
        } else {
            "Поиск новых локальных книг..."
        }
        onStatus?.invoke(statusLabel)
        Log.d(TAG, "Starting pre-sync library scan (force=$shouldForceFull, initialCount=$initialCount, lastScan=$initialLastScan)")

        val scanJob = scanner.scanBooks(force = shouldForceFull, silent = true)
        awaitJobRespectingSyncCancel(scanJob, scanner = scanner, cancelScannerOnAbort = true)

        val finalCount = runCatching { bookDao.getBooksCount() }.getOrDefault(initialCount)
        Log.d(TAG, "Pre-sync library scan finished (force=$shouldForceFull, booksBefore=$initialCount, booksAfter=$finalCount)")
        return true
    }

    private suspend fun awaitJobRespectingSyncCancel(
        job: Job,
        scanner: LibraryScanner,
        cancelScannerOnAbort: Boolean
    ) {
        try {
            while (job.isActive) {
                currentCoroutineContext().ensureActive()
                if (SyncCancellationManager.isCancelled()) {
                    if (cancelScannerOnAbort) {
                        scanner.cancelScanning()
                    }
                    throw CancellationException("Синхронизация отменена")
                }
                delay(CANCEL_POLL_INTERVAL_MS)
            }
            job.join()
        } catch (ce: CancellationException) {
            if (cancelScannerOnAbort) {
                scanner.cancelScanning()
            }
            throw ce
        }
    }
}
