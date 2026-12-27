package com.nightread.app.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class ProfileSyncTimestamps(
    val profileUpdatedAt: Long = 0L,
    val libraryFlagsUpdatedAt: Long = 0L,
    val ttsDictionaryUpdatedAt: Long = 0L,
    val readingStatsUpdatedAt: Long = 0L,
    val bookMetadataUpdatedAt: Long = 0L
)

internal data class DirtyProfileSyncResult(
    val profileOk: Boolean = true,
    val flagsOk: Boolean = true,
    val bookMetaOk: Boolean = true,
    val ttsOk: Boolean = true,
    val statsOk: Boolean = true,
    val anySucceeded: Boolean = false
) {
    val allOk: Boolean
        get() = profileOk && flagsOk && bookMetaOk && ttsOk && statsOk
}

/**
 * Syncs cross-device reader profile settings, library flags (Favorite / Want-to-Read),
 * book metadata/covers/shelves, TTS pronunciation dictionary, and monotonic reading statistics
 * via Profile JSON files on both Yandex Disk and KaraDAV.
 */
object CloudProfileSyncHelper {
    private const val TAG = "CloudProfileSyncHelper"
    private const val PROFILE_STEP_TIMEOUT_MS = 12_000L
    private const val BOOK_META_STEP_TIMEOUT_MS = 30_000L

    private const val PROFILE_RETRY_DELAY_MS = 500L

    private fun unwrapCause(error: Throwable): Throwable {
        var cur: Throwable = error
        var depth = 0
        while (depth < 12) {
            if (cur is java.net.ConnectException ||
                cur is javax.net.ssl.SSLException ||
                cur is java.net.UnknownHostException ||
                cur is java.net.SocketTimeoutException ||
                cur is java.io.InterruptedIOException ||
                cur is java.io.EOFException ||
                cur is java.net.ProtocolException ||
                cur is java.net.SocketException ||
                cur is retrofit2.HttpException
            ) {
                return cur
            }
            val next = cur.cause ?: break
            if (next === cur) break
            cur = next
            depth++
        }
        return cur
    }

    internal fun isFatalAuthOrHostFailure(error: Throwable): Boolean {
        val root = unwrapCause(error)
        return root is java.net.ConnectException ||
            root is java.net.UnknownHostException ||
            root is javax.net.ssl.SSLException ||
            (root is retrofit2.HttpException && (root.code() == 401 || root.code() == 403)) ||
            root.message?.contains("HTTP 401", ignoreCase = true) == true ||
            root.message?.contains("HTTP 403", ignoreCase = true) == true ||
            error.message?.contains("HTTP 401", ignoreCase = true) == true ||
            error.message?.contains("HTTP 403", ignoreCase = true) == true
    }

    private class TransientProfileUploadException(message: String) : java.io.IOException(message)

    internal fun isTransientTransferError(error: Throwable): Boolean {
        val root = unwrapCause(error)
        return root is TransientProfileUploadException ||
            root is java.net.SocketTimeoutException ||
            root is java.io.InterruptedIOException ||
            root is java.io.EOFException ||
            root is java.net.ProtocolException ||
            root is java.net.SocketException ||
            (root is retrofit2.HttpException && root.code() in listOf(408, 429, 500, 502, 503, 504)) ||
            root.message?.contains("unexpected end of stream", ignoreCase = true) == true ||
            root.message?.contains("timeout", ignoreCase = true) == true ||
            error.message?.contains("unexpected end of stream", ignoreCase = true) == true
    }

    internal fun isConnectivityOrAuthFailure(error: Throwable): Boolean {
        return isFatalAuthOrHostFailure(error) || isTransientTransferError(error)
    }

    private suspend fun runProfileStep(
        context: Context,
        backend: SyncBackend,
        stepName: String,
        fallbackTs: Long,
        onAbortRemaining: () -> Unit,
        timeoutMs: Long = PROFILE_STEP_TIMEOUT_MS,
        block: suspend () -> Long
    ): Long {
        val backendName = backend.displayName
        val started = System.currentTimeMillis()
        Log.d(TAG, "[$backendName] Starting $stepName")
        for (attempt in 0..1) {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) {
                throw CancellationException("Синхронизация отменена")
            }
            if (!backend.hasNetworkConnection(context)) {
                Log.w(TAG, "[$backendName] $stepName skipped: network unavailable")
                onAbortRemaining()
                return fallbackTs
            }
            try {
                val result = withTimeoutOrNull(timeoutMs) {
                    block()
                }
                val elapsed = System.currentTimeMillis() - started
                if (result != null) {
                    Log.d(TAG, "[$backendName] Finished $stepName in ${elapsed}ms")
                    return result
                }
                if (attempt == 0 && backend.hasNetworkConnection(context)) {
                    Log.w(TAG, "[$backendName] $stepName timed out after ${elapsed}ms; retrying once")
                    kotlinx.coroutines.delay(PROFILE_RETRY_DELAY_MS)
                    continue
                }
                Log.w(TAG, "[$backendName] $stepName timed out after ${elapsed}ms; continuing other profile steps")
                if (!backend.hasNetworkConnection(context)) {
                    onAbortRemaining()
                }
                return fallbackTs
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                if (SyncCancellationManager.isCancelled()) throw e
                if (attempt == 0 && backend.hasNetworkConnection(context)) {
                    Log.w(TAG, "[$backendName] $stepName cancelled unexpectedly (${e.message}); retrying once")
                    kotlinx.coroutines.delay(PROFILE_RETRY_DELAY_MS)
                    continue
                }
                Log.w(TAG, "[$backendName] $stepName cancelled unexpectedly: ${e.message}")
                return fallbackTs
            } catch (t: Throwable) {
                if (isFatalAuthOrHostFailure(t)) {
                    Log.w(TAG, "[$backendName] $stepName fatal auth/host error: ${t.javaClass.simpleName}: ${t.message}", t)
                    onAbortRemaining()
                    return fallbackTs
                }
                if (attempt == 0 && isTransientTransferError(t) && backend.hasNetworkConnection(context)) {
                    Log.w(TAG, "[$backendName] $stepName transient error (${t.javaClass.simpleName}: ${t.message}); retrying once")
                    kotlinx.coroutines.delay(PROFILE_RETRY_DELAY_MS)
                    continue
                }
                Log.w(TAG, "[$backendName] $stepName failed: ${t.javaClass.simpleName}: ${t.message}", t)
                if (!backend.hasNetworkConnection(context)) {
                    onAbortRemaining()
                }
                return fallbackTs
            }
        }
        return fallbackTs
    }

    private suspend fun ensureProfileDirectorySafe(
        context: Context,
        backend: SyncBackend,
        folder: String,
        profileFolder: String
    ): Boolean {
        for (attempt in 0..1) {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) {
                throw CancellationException("Синхронизация отменена")
            }
            if (!backend.hasNetworkConnection(context)) return false
            try {
                val ok = withTimeoutOrNull(PROFILE_STEP_TIMEOUT_MS) {
                    backend.ensureDirectory(context, folder)
                    backend.ensureDirectory(context, profileFolder)
                    true
                }
                if (ok == true) return true
                if (attempt == 0 && backend.hasNetworkConnection(context)) {
                    Log.w(TAG, "[${backend.displayName}] ensureDirectory($profileFolder) timed out; retrying once")
                    kotlinx.coroutines.delay(PROFILE_RETRY_DELAY_MS)
                    continue
                }
                Log.w(TAG, "[${backend.displayName}] ensureDirectory($profileFolder) timed out after ${PROFILE_STEP_TIMEOUT_MS}ms")
                return false
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                if (SyncCancellationManager.isCancelled()) throw e
                Log.w(TAG, "[${backend.displayName}] ensureDirectory cancelled unexpectedly: ${e.message}")
                return false
            } catch (e: Exception) {
                if (attempt == 0 && !isFatalAuthOrHostFailure(e) && isTransientTransferError(e) && backend.hasNetworkConnection(context)) {
                    Log.w(TAG, "[${backend.displayName}] ensureDirectory transient error (${e.message}); retrying once")
                    kotlinx.coroutines.delay(PROFILE_RETRY_DELAY_MS)
                    continue
                }
                Log.w(TAG, "[${backend.displayName}] ensureDirectory failed for $profileFolder: ${e.message}")
                return false
            }
        }
        return false
    }

    suspend fun syncAllProfileData(
        context: Context,
        backend: SyncBackend,
        resolvedFolder: String? = null,
        knownManifest: SyncManifestPayload? = null,
        onProgress: ((step: Int, total: Int, label: String) -> Unit)? = null
    ): ProfileSyncTimestamps = withContext(Dispatchers.IO) {
        if (!backend.isConfigured(context) || !backend.hasNetworkConnection(context)) {
            return@withContext currentLocalTimestamps(context, knownManifest)
        }
        currentCoroutineContext().ensureActive()
        if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")

        val syncProfileAndTts = SyncSettingsManager.isSyncProfileAndTtsEnabled(context)
        val syncStats = SyncSettingsManager.isSyncReadingStatsEnabled(context)

        val totalSteps = 2 + (if (syncProfileAndTts) 2 else 0) + (if (syncStats) 1 else 0)
        var completedSteps = 0
        val initialLabel = if (syncProfileAndTts) "Настройки читалки" else "Избранное и списки книг"
        onProgress?.invoke(completedSteps, totalSteps, initialLabel)

        val folder = resolvedFolder ?: backend.resolveSyncFolder(context)
        val profileFolder = backend.normalizePath("$folder/Profile")
        var ensuredDir = false
        var backendUnreachable = false

        suspend fun ensureDirIfNeeded(): Boolean {
            if (backendUnreachable) return false
            if (!ensuredDir) {
                ensuredDir = ensureProfileDirectorySafe(context, backend, folder, profileFolder)
                if (!ensuredDir) {
                    backendUnreachable = true
                }
            }
            return ensuredDir
        }

        var outProfileTs = maxOf(
            runCatching { SettingsManager.getProfileModifiedAt(context) }.getOrDefault(0L),
            knownManifest?.profileUpdatedAt ?: 0L
        )
        var outFlagsTs = maxOf(
            runCatching { LibraryFlagsSyncStore.getLastUpdatedAt(context) }.getOrDefault(0L),
            knownManifest?.libraryFlagsUpdatedAt ?: 0L
        )
        var outBookMetaTs = maxOf(
            runCatching { BookMetadataSyncStore.getLastUpdatedAt(context) }.getOrDefault(0L),
            knownManifest?.bookMetadataUpdatedAt ?: 0L
        )
        var outTtsTs = maxOf(
            runCatching { TtsPronunciationManager.getLastUpdatedAt(context) }.getOrDefault(0L),
            knownManifest?.ttsDictionaryUpdatedAt ?: 0L
        )
        var outStatsTs = maxOf(
            runCatching { ReadingStatsManager.getLastUpdatedAt(context) }.getOrDefault(0L),
            knownManifest?.readingStatsUpdatedAt ?: 0L
        )

        if (syncProfileAndTts && !backendUnreachable) {
            onProgress?.invoke(completedSteps, totalSteps, "Настройки читалки")
            outProfileTs = runProfileStep(
                context = context,
                backend = backend,
                stepName = "syncReaderProfile",
                fallbackTs = outProfileTs,
                onAbortRemaining = { backendUnreachable = true }
            ) {
                syncReaderProfile(
                    context = context,
                    backend = backend,
                    profileFolder = profileFolder,
                    knownRemoteTs = knownManifest?.profileUpdatedAt ?: 0L,
                    onNetworkFailure = { backendUnreachable = true },
                    ensureDir = { ensureDirIfNeeded() }
                )
            }
            completedSteps++
            onProgress?.invoke(completedSteps, totalSteps, "Настройки читалки")
            currentCoroutineContext().ensureActive()
        } else if (syncProfileAndTts) {
            completedSteps++
        }

        if (!backendUnreachable) {
            onProgress?.invoke(completedSteps, totalSteps, "Избранное и списки книг")
            outFlagsTs = runProfileStep(
                context = context,
                backend = backend,
                stepName = "syncLibraryFlags",
                fallbackTs = outFlagsTs,
                onAbortRemaining = { backendUnreachable = true }
            ) {
                syncLibraryFlags(
                    context = context,
                    backend = backend,
                    profileFolder = profileFolder,
                    knownRemoteTs = knownManifest?.libraryFlagsUpdatedAt ?: 0L,
                    onNetworkFailure = { backendUnreachable = true },
                    ensureDir = { ensureDirIfNeeded() }
                )
            }
            completedSteps++
            onProgress?.invoke(completedSteps, totalSteps, "Избранное и списки книг")
            currentCoroutineContext().ensureActive()
        } else {
            completedSteps++
        }

        if (!backendUnreachable) {
            onProgress?.invoke(completedSteps, totalSteps, "Метаданные, полки и обложки")
            outBookMetaTs = runProfileStep(
                context = context,
                backend = backend,
                stepName = "syncBookMetadata",
                fallbackTs = outBookMetaTs,
                onAbortRemaining = { backendUnreachable = true },
                timeoutMs = BOOK_META_STEP_TIMEOUT_MS
            ) {
                syncBookMetadata(
                    context = context,
                    backend = backend,
                    profileFolder = profileFolder,
                    knownRemoteTs = knownManifest?.bookMetadataUpdatedAt ?: 0L,
                    onNetworkFailure = { backendUnreachable = true },
                    ensureDir = { ensureDirIfNeeded() }
                )
            }
            completedSteps++
            onProgress?.invoke(completedSteps, totalSteps, "Метаданные, полки и обложки")
            currentCoroutineContext().ensureActive()
        } else {
            completedSteps++
        }

        if (syncProfileAndTts && !backendUnreachable) {
            onProgress?.invoke(completedSteps, totalSteps, "Словарь произношения TTS")
            outTtsTs = runProfileStep(
                context = context,
                backend = backend,
                stepName = "syncTtsDictionary",
                fallbackTs = outTtsTs,
                onAbortRemaining = { backendUnreachable = true }
            ) {
                syncTtsDictionary(
                    context = context,
                    backend = backend,
                    profileFolder = profileFolder,
                    knownRemoteTs = knownManifest?.ttsDictionaryUpdatedAt ?: 0L,
                    onNetworkFailure = { backendUnreachable = true },
                    ensureDir = { ensureDirIfNeeded() }
                )
            }
            completedSteps++
            onProgress?.invoke(completedSteps, totalSteps, "Словарь произношения TTS")
            currentCoroutineContext().ensureActive()
        } else if (syncProfileAndTts) {
            completedSteps++
        }

        if (syncStats && !backendUnreachable) {
            onProgress?.invoke(completedSteps, totalSteps, "Статистика чтения")
            outStatsTs = runProfileStep(
                context = context,
                backend = backend,
                stepName = "syncReadingStats",
                fallbackTs = outStatsTs,
                onAbortRemaining = { backendUnreachable = true }
            ) {
                syncReadingStats(
                    context = context,
                    backend = backend,
                    profileFolder = profileFolder,
                    knownRemoteTs = knownManifest?.readingStatsUpdatedAt ?: 0L,
                    onNetworkFailure = { backendUnreachable = true },
                    ensureDir = { ensureDirIfNeeded() }
                )
            }
            completedSteps++
            onProgress?.invoke(completedSteps, totalSteps, "Статистика чтения")
        } else if (syncStats) {
            completedSteps++
            onProgress?.invoke(completedSteps, totalSteps, "Профиль: пропуск (нет ответа)")
        }

        ProfileSyncTimestamps(
            profileUpdatedAt = outProfileTs,
            libraryFlagsUpdatedAt = outFlagsTs,
            ttsDictionaryUpdatedAt = outTtsTs,
            readingStatsUpdatedAt = outStatsTs,
            bookMetadataUpdatedAt = outBookMetaTs
        )
    }

    suspend fun syncDirtyProfileItems(
        context: Context,
        backend: SyncBackend,
        resolvedFolder: String? = null,
        forceProfile: Boolean = false,
        forceFlags: Boolean = false,
        forceTts: Boolean = false,
        forceStats: Boolean = false,
        forceBookMetadata: Boolean = false,
        clearDirtyFlags: Boolean = true
    ): Boolean = syncDirtyProfileItemsDetailed(
        context = context,
        backend = backend,
        resolvedFolder = resolvedFolder,
        forceProfile = forceProfile,
        forceFlags = forceFlags,
        forceTts = forceTts,
        forceStats = forceStats,
        forceBookMetadata = forceBookMetadata,
        clearDirtyFlags = clearDirtyFlags
    ).allOk

    internal suspend fun syncDirtyProfileItemsDetailed(
        context: Context,
        backend: SyncBackend,
        resolvedFolder: String? = null,
        forceProfile: Boolean = false,
        forceFlags: Boolean = false,
        forceTts: Boolean = false,
        forceStats: Boolean = false,
        forceBookMetadata: Boolean = false,
        clearDirtyFlags: Boolean = true
    ): DirtyProfileSyncResult = withContext(Dispatchers.IO) {
        val syncProfileAndTts = SyncSettingsManager.isSyncProfileAndTtsEnabled(context)
        val syncStats = SyncSettingsManager.isSyncReadingStatsEnabled(context)
        val now = System.currentTimeMillis()

        if (!syncProfileAndTts) {
            if (SyncOutboxManager.isProfileDirty(context)) SyncOutboxManager.markProfileSynced(context, now)
            if (SyncOutboxManager.isTtsDictionaryDirty(context)) SyncOutboxManager.markTtsDictionarySynced(context, now)
        }
        if (!syncStats && SyncOutboxManager.isReadingStatsDirty(context)) {
            SyncOutboxManager.markReadingStatsSynced(context, now)
        }

        val needProfile = syncProfileAndTts && (forceProfile || SyncOutboxManager.isProfileDirty(context))
        val needFlags = forceFlags || SyncOutboxManager.isLibraryFlagsDirty(context)
        val needBookMetadata = forceBookMetadata || SyncOutboxManager.isBookMetadataDirty(context)
        val needTts = syncProfileAndTts && (forceTts || SyncOutboxManager.isTtsDictionaryDirty(context))
        val needStats = syncStats && (forceStats || SyncOutboxManager.isReadingStatsDirty(context))

        if (!needProfile && !needFlags && !needBookMetadata && !needTts && !needStats) {
            return@withContext DirtyProfileSyncResult()
        }

        if (!backend.isConfigured(context) || !backend.hasNetworkConnection(context)) {
            return@withContext DirtyProfileSyncResult(
                profileOk = !needProfile,
                flagsOk = !needFlags,
                bookMetaOk = !needBookMetadata,
                ttsOk = !needTts,
                statsOk = !needStats,
                anySucceeded = false
            )
        }

        val folder = resolvedFolder ?: backend.resolveSyncFolder(context)
        val profileFolder = backend.normalizePath("$folder/Profile")
        var ensuredDir = false

        suspend fun ensureDirIfNeeded() {
            if (!ensuredDir) {
                ensuredDir = ensureProfileDirectorySafe(context, backend, folder, profileFolder)
            }
        }

        suspend fun runDirtyStep(
            stepName: String,
            timeoutMs: Long = PROFILE_STEP_TIMEOUT_MS,
            block: suspend () -> Long
        ): Boolean {
            for (attempt in 0..1) {
                currentCoroutineContext().ensureActive()
                if (SyncCancellationManager.isCancelled()) {
                    throw CancellationException("Синхронизация отменена")
                }
                if (!backend.hasNetworkConnection(context)) return false
                try {
                    val res = withTimeoutOrNull(timeoutMs) { block() }
                    if (res != null) return true
                    if (attempt == 0 && backend.hasNetworkConnection(context)) {
                        Log.w(TAG, "[${backend.displayName}] $stepName (dirty) timed out; retrying once")
                        kotlinx.coroutines.delay(PROFILE_RETRY_DELAY_MS)
                        continue
                    }
                    Log.w(TAG, "[${backend.displayName}] $stepName (dirty) timed out after ${timeoutMs}ms")
                    return false
                } catch (e: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    if (SyncCancellationManager.isCancelled()) throw e
                    Log.w(TAG, "[${backend.displayName}] $stepName (dirty) cancelled unexpectedly: ${e.message}")
                    return false
                } catch (t: Throwable) {
                    if (attempt == 0 && !isFatalAuthOrHostFailure(t) && isTransientTransferError(t) && backend.hasNetworkConnection(context)) {
                        Log.w(TAG, "[${backend.displayName}] $stepName (dirty) transient error (${t.message}); retrying once")
                        kotlinx.coroutines.delay(PROFILE_RETRY_DELAY_MS)
                        continue
                    }
                    Log.w(TAG, "[${backend.displayName}] $stepName (dirty) failed: ${t.javaClass.simpleName}: ${t.message}", t)
                    return false
                }
            }
            return false
        }

        var profileOk = true
        var flagsOk = true
        var bookMetaOk = true
        var ttsOk = true
        var statsOk = true
        var anySucceeded = false

        if (needProfile) {
            profileOk = runDirtyStep("syncReaderProfile") {
                syncReaderProfile(
                    context, backend, profileFolder, 0L,
                    forceUpload = needProfile,
                    clearDirtyFlags = clearDirtyFlags
                ) { ensureDirIfNeeded() }
            }
            if (profileOk) anySucceeded = true
        }
        if (needFlags) {
            flagsOk = runDirtyStep("syncLibraryFlags") {
                syncLibraryFlags(
                    context, backend, profileFolder, 0L,
                    forceUpload = needFlags,
                    clearDirtyFlags = clearDirtyFlags
                ) { ensureDirIfNeeded() }
            }
            if (flagsOk) anySucceeded = true
        }
        if (needBookMetadata) {
            bookMetaOk = runDirtyStep("syncBookMetadata", timeoutMs = BOOK_META_STEP_TIMEOUT_MS) {
                syncBookMetadata(
                    context, backend, profileFolder, 0L,
                    forceUpload = needBookMetadata,
                    clearDirtyFlags = clearDirtyFlags
                ) { ensureDirIfNeeded() }
            }
            if (bookMetaOk) anySucceeded = true
        }
        if (needTts) {
            ttsOk = runDirtyStep("syncTtsDictionary") {
                syncTtsDictionary(
                    context, backend, profileFolder, 0L,
                    forceUpload = needTts,
                    clearDirtyFlags = clearDirtyFlags
                ) { ensureDirIfNeeded() }
            }
            if (ttsOk) anySucceeded = true
        }
        if (needStats) {
            statsOk = runDirtyStep("syncReadingStats") {
                syncReadingStats(
                    context, backend, profileFolder, 0L,
                    forceUpload = needStats,
                    clearDirtyFlags = clearDirtyFlags
                ) { ensureDirIfNeeded() }
            }
            if (statsOk) anySucceeded = true
        }
        DirtyProfileSyncResult(
            profileOk = profileOk,
            flagsOk = flagsOk,
            bookMetaOk = bookMetaOk,
            ttsOk = ttsOk,
            statsOk = statsOk,
            anySucceeded = anySucceeded
        )
    }

    private suspend fun syncReaderProfile(
        context: Context,
        backend: SyncBackend,
        profileFolder: String,
        knownRemoteTs: Long,
        forceUpload: Boolean = false,
        clearDirtyFlags: Boolean = true,
        onNetworkFailure: (() -> Unit)? = null,
        ensureDir: suspend () -> Unit
    ): Long {
        val syncStartedAt = System.currentTimeMillis()
        val localTs = SettingsManager.getProfileModifiedAt(context)
        val isDirty = forceUpload || SyncOutboxManager.isProfileDirty(context)

        // Always fetch reader_settings.json (small JSON): ProgressSyncWorker uploads it
        // without refreshing sync_index.json, so knownRemoteTs can be stale.
        val adapter = YandexDiskManager.moshi.adapter(ProfileSettingsSyncPayload::class.java)
        val remotePath = backend.normalizePath("$profileFolder/reader_settings.json")
        return when (val res = backend.downloadTextDetailed(context, remotePath)) {
            is CloudTextResult.Found -> {
                val remote = runCatching { adapter.fromJson(res.text) }.getOrNull()
                if (remote == null) {
                    if (localTs > 0L || isDirty) {
                        ensureDir()
                        val payload = SettingsManager.exportProfileSyncPayload(context)
                        if (backend.uploadJson(context, remotePath, adapter.toJson(payload))) {
                            if (clearDirtyFlags) SyncOutboxManager.markProfileSynced(context, syncStartedAt)
                            return payload.updatedAt
                        }
                        throw TransientProfileUploadException("Failed uploading reader_settings.json to ${backend.displayName}")
                    }
                    return localTs
                }
                when {
                    remote.updatedAt > localTs -> {
                        SettingsManager.applyRemoteProfileSyncPayload(context, remote)
                        if (clearDirtyFlags) SyncOutboxManager.markProfileSynced(context, syncStartedAt)
                        remote.updatedAt
                    }
                    localTs > remote.updatedAt || isDirty -> {
                        ensureDir()
                        val payload = SettingsManager.exportProfileSyncPayload(context)
                        if (backend.uploadJson(context, remotePath, adapter.toJson(payload))) {
                            if (clearDirtyFlags) SyncOutboxManager.markProfileSynced(context, syncStartedAt)
                            payload.updatedAt
                        } else {
                            throw TransientProfileUploadException("Failed uploading reader_settings.json to ${backend.displayName}")
                        }
                    }
                    else -> {
                        if (clearDirtyFlags) SyncOutboxManager.markProfileSynced(context, syncStartedAt)
                        remote.updatedAt
                    }
                }
            }
            is CloudTextResult.NotFound -> {
                ensureDir()
                val payload = SettingsManager.exportProfileSyncPayload(context)
                if (backend.uploadJson(context, remotePath, adapter.toJson(payload))) {
                    if (clearDirtyFlags) SyncOutboxManager.markProfileSynced(context, syncStartedAt)
                    payload.updatedAt
                } else {
                    throw TransientProfileUploadException("Failed creating reader_settings.json on ${backend.displayName}")
                }
            }
            is CloudTextResult.Error -> {
                Log.w(TAG, "[${backend.displayName}] Profile download failed: ${res.error.message}")
                if (isFatalAuthOrHostFailure(res.error)) onNetworkFailure?.invoke()
                throw res.error
            }
        }
    }

    private suspend fun syncLibraryFlags(
        context: Context,
        backend: SyncBackend,
        profileFolder: String,
        knownRemoteTs: Long,
        forceUpload: Boolean = false,
        clearDirtyFlags: Boolean = true,
        onNetworkFailure: (() -> Unit)? = null,
        ensureDir: suspend () -> Unit
    ): Long {
        val syncStartedAt = System.currentTimeMillis()
        val localTs = LibraryFlagsSyncStore.getLastUpdatedAt(context)
        val isDirty = forceUpload || SyncOutboxManager.isLibraryFlagsDirty(context)

        // Always fetch library_flags.json (small JSON file): ProgressSyncWorker uploads it
        // without refreshing sync_index.json, so knownRemoteTs can be stale and hide remote updates.
        val bookDao = AppDatabase.getDatabase(context).bookDao()
        val adapter = YandexDiskManager.moshi.adapter(SyncLibraryFlagsBundlePayload::class.java)
        val remotePath = backend.normalizePath("$profileFolder/library_flags.json")

        return when (val res = backend.downloadTextDetailed(context, remotePath)) {
            is CloudTextResult.Found -> {
                val remote = runCatching { adapter.fromJson(res.text) }.getOrNull()
                if (remote == null) {
                    val books = runCatching { bookDao.getAllBooksSync() }.getOrDefault(emptyList())
                    val bundle = LibraryFlagsSyncStore.exportSyncBundle(context, books)
                    if (bundle.items.isNotEmpty() || isDirty) {
                        ensureDir()
                        if (backend.uploadJson(context, remotePath, adapter.toJson(bundle))) {
                            if (clearDirtyFlags) SyncOutboxManager.markLibraryFlagsSynced(context, syncStartedAt)
                            return bundle.lastUpdated
                        }
                        throw TransientProfileUploadException("Failed uploading library_flags.json to ${backend.displayName}")
                    }
                    return localTs
                }
                val (_, remoteNeedsUpload) = LibraryFlagsSyncStore.mergeRemoteBundle(context, remote, bookDao)
                if (remoteNeedsUpload || isDirty) {
                    ensureDir()
                    val books = runCatching { bookDao.getAllBooksSync() }.getOrDefault(emptyList())
                    val bundle = LibraryFlagsSyncStore.exportSyncBundle(context, books)
                    if (backend.uploadJson(context, remotePath, adapter.toJson(bundle))) {
                        if (clearDirtyFlags) SyncOutboxManager.markLibraryFlagsSynced(context, syncStartedAt)
                        maxOf(LibraryFlagsSyncStore.getLastUpdatedAt(context), bundle.lastUpdated, remote.lastUpdated)
                    } else {
                        throw TransientProfileUploadException("Failed uploading library_flags.json to ${backend.displayName}")
                    }
                } else {
                    if (clearDirtyFlags) SyncOutboxManager.markLibraryFlagsSynced(context, syncStartedAt)
                    maxOf(LibraryFlagsSyncStore.getLastUpdatedAt(context), remote.lastUpdated)
                }
            }
            is CloudTextResult.NotFound -> {
                val books = runCatching { bookDao.getAllBooksSync() }.getOrDefault(emptyList())
                val bundle = LibraryFlagsSyncStore.exportSyncBundle(context, books)
                if (bundle.items.isNotEmpty() || isDirty) {
                    ensureDir()
                    if (backend.uploadJson(context, remotePath, adapter.toJson(bundle))) {
                        if (clearDirtyFlags) SyncOutboxManager.markLibraryFlagsSynced(context, syncStartedAt)
                        bundle.lastUpdated
                    } else {
                        throw TransientProfileUploadException("Failed creating library_flags.json on ${backend.displayName}")
                    }
                } else {
                    if (clearDirtyFlags) SyncOutboxManager.markLibraryFlagsSynced(context, syncStartedAt)
                    localTs
                }
            }
            is CloudTextResult.Error -> {
                Log.w(TAG, "[${backend.displayName}] Library flags download failed: ${res.error.message}")
                if (isFatalAuthOrHostFailure(res.error)) onNetworkFailure?.invoke()
                throw res.error
            }
        }
    }

    private suspend fun syncTtsDictionary(
        context: Context,
        backend: SyncBackend,
        profileFolder: String,
        knownRemoteTs: Long,
        forceUpload: Boolean = false,
        clearDirtyFlags: Boolean = true,
        onNetworkFailure: (() -> Unit)? = null,
        ensureDir: suspend () -> Unit
    ): Long {
        val syncStartedAt = System.currentTimeMillis()
        val localTs = TtsPronunciationManager.getLastUpdatedAt(context)
        val isDirty = forceUpload || SyncOutboxManager.isTtsDictionaryDirty(context)

        // Always fetch tts_dictionary.json (small JSON): ProgressSyncWorker uploads it
        // without refreshing sync_index.json, so knownRemoteTs can be stale.
        val adapter = YandexDiskManager.moshi.adapter(SyncTtsDictionaryBundlePayload::class.java)
        val remotePath = backend.normalizePath("$profileFolder/tts_dictionary.json")

        return when (val res = backend.downloadTextDetailed(context, remotePath)) {
            is CloudTextResult.Found -> {
                val remote = runCatching { adapter.fromJson(res.text) }.getOrNull()
                if (remote == null) {
                    val bundle = TtsPronunciationManager.exportSyncBundle(context)
                    if (bundle.rules.isNotEmpty() || isDirty) {
                        ensureDir()
                        if (backend.uploadJson(context, remotePath, adapter.toJson(bundle))) {
                            if (clearDirtyFlags) SyncOutboxManager.markTtsDictionarySynced(context, syncStartedAt)
                            return bundle.lastUpdated
                        }
                        throw TransientProfileUploadException("Failed uploading tts_dictionary.json to ${backend.displayName}")
                    }
                    return localTs
                }
                val (_, remoteNeedsUpload) = TtsPronunciationManager.mergeRemoteBundle(context, remote)
                if (remoteNeedsUpload || isDirty) {
                    ensureDir()
                    val bundle = TtsPronunciationManager.exportSyncBundle(context)
                    if (backend.uploadJson(context, remotePath, adapter.toJson(bundle))) {
                        if (clearDirtyFlags) SyncOutboxManager.markTtsDictionarySynced(context, syncStartedAt)
                        maxOf(TtsPronunciationManager.getLastUpdatedAt(context), bundle.lastUpdated, remote.lastUpdated)
                    } else {
                        throw TransientProfileUploadException("Failed uploading tts_dictionary.json to ${backend.displayName}")
                    }
                } else {
                    if (clearDirtyFlags) SyncOutboxManager.markTtsDictionarySynced(context, syncStartedAt)
                    maxOf(TtsPronunciationManager.getLastUpdatedAt(context), remote.lastUpdated)
                }
            }
            is CloudTextResult.NotFound -> {
                val bundle = TtsPronunciationManager.exportSyncBundle(context)
                if (bundle.rules.isNotEmpty() || isDirty) {
                    ensureDir()
                    if (backend.uploadJson(context, remotePath, adapter.toJson(bundle))) {
                        if (clearDirtyFlags) SyncOutboxManager.markTtsDictionarySynced(context, syncStartedAt)
                        bundle.lastUpdated
                    } else {
                        throw TransientProfileUploadException("Failed creating tts_dictionary.json on ${backend.displayName}")
                    }
                } else {
                    if (clearDirtyFlags) SyncOutboxManager.markTtsDictionarySynced(context, syncStartedAt)
                    localTs
                }
            }
            is CloudTextResult.Error -> {
                Log.w(TAG, "[${backend.displayName}] TTS dictionary download failed: ${res.error.message}")
                if (isFatalAuthOrHostFailure(res.error)) onNetworkFailure?.invoke()
                throw res.error
            }
        }
    }

    private suspend fun syncReadingStats(
        context: Context,
        backend: SyncBackend,
        profileFolder: String,
        knownRemoteTs: Long,
        forceUpload: Boolean = false,
        clearDirtyFlags: Boolean = true,
        onNetworkFailure: (() -> Unit)? = null,
        ensureDir: suspend () -> Unit
    ): Long {
        val syncStartedAt = System.currentTimeMillis()
        val localTs = ReadingStatsManager.getLastUpdatedAt(context)
        val isDirty = forceUpload || SyncOutboxManager.isReadingStatsDirty(context)

        // Always fetch reading_stats.json (small JSON): ProgressSyncWorker uploads it
        // without refreshing sync_index.json, so knownRemoteTs can be stale.
        val adapter = YandexDiskManager.moshi.adapter(SyncReadingStatsPayload::class.java)
        val remotePath = backend.normalizePath("$profileFolder/reading_stats.json")

        return when (val res = backend.downloadTextDetailed(context, remotePath)) {
            is CloudTextResult.Found -> {
                val remote = runCatching { adapter.fromJson(res.text) }.getOrNull()
                if (remote == null) {
                    val payload = ReadingStatsManager.exportSyncPayload(context)
                    if (payload.daySeconds.isNotEmpty() || payload.activeDays.isNotEmpty() || isDirty) {
                        ensureDir()
                        if (backend.uploadJson(context, remotePath, adapter.toJson(payload))) {
                            if (clearDirtyFlags) SyncOutboxManager.markReadingStatsSynced(context, syncStartedAt)
                            return payload.lastUpdated
                        }
                        throw TransientProfileUploadException("Failed uploading reading_stats.json to ${backend.displayName}")
                    }
                    return localTs
                }
                val (_, remoteNeedsUpload) = ReadingStatsManager.mergeRemotePayload(context, remote)
                if (remoteNeedsUpload || isDirty) {
                    ensureDir()
                    val payload = ReadingStatsManager.exportSyncPayload(context)
                    if (backend.uploadJson(context, remotePath, adapter.toJson(payload))) {
                        if (clearDirtyFlags) SyncOutboxManager.markReadingStatsSynced(context, syncStartedAt)
                        maxOf(ReadingStatsManager.getLastUpdatedAt(context), payload.lastUpdated, remote.lastUpdated)
                    } else {
                        throw TransientProfileUploadException("Failed uploading reading_stats.json to ${backend.displayName}")
                    }
                } else {
                    if (clearDirtyFlags) SyncOutboxManager.markReadingStatsSynced(context, syncStartedAt)
                    maxOf(ReadingStatsManager.getLastUpdatedAt(context), remote.lastUpdated)
                }
            }
            is CloudTextResult.NotFound -> {
                val payload = ReadingStatsManager.exportSyncPayload(context)
                if (payload.daySeconds.isNotEmpty() || payload.activeDays.isNotEmpty() || payload.lastUpdated > 0L || isDirty) {
                    ensureDir()
                    if (backend.uploadJson(context, remotePath, adapter.toJson(payload))) {
                        if (clearDirtyFlags) SyncOutboxManager.markReadingStatsSynced(context, syncStartedAt)
                        payload.lastUpdated
                    } else {
                        throw TransientProfileUploadException("Failed creating reading_stats.json on ${backend.displayName}")
                    }
                } else {
                    if (clearDirtyFlags) SyncOutboxManager.markReadingStatsSynced(context, syncStartedAt)
                    localTs
                }
            }
            is CloudTextResult.Error -> {
                Log.w(TAG, "[${backend.displayName}] Reading stats download failed: ${res.error.message}")
                if (isFatalAuthOrHostFailure(res.error)) onNetworkFailure?.invoke()
                throw res.error
            }
        }
    }

    private suspend fun syncBookMetadata(
        context: Context,
        backend: SyncBackend,
        profileFolder: String,
        knownRemoteTs: Long,
        forceUpload: Boolean = false,
        clearDirtyFlags: Boolean = true,
        onNetworkFailure: (() -> Unit)? = null,
        ensureDir: suspend () -> Unit
    ): Long {
        val syncStartedAt = System.currentTimeMillis()
        val localTs = BookMetadataSyncStore.getLastUpdatedAt(context)
        val isDirty = forceUpload || SyncOutboxManager.isBookMetadataDirty(context)
        val bookDao = AppDatabase.getDatabase(context).bookDao()

        // Always fetch book_metadata.json (small JSON): ProgressSyncWorker uploads it
        // without refreshing sync_index.json, so knownRemoteTs can be stale.
        val adapter = YandexDiskManager.moshi.adapter(SyncBookMetadataBundlePayload::class.java)
        val remotePath = backend.normalizePath("$profileFolder/book_metadata.json")

        return when (val res = backend.downloadTextDetailed(context, remotePath)) {
            is CloudTextResult.Found -> {
                val remote = runCatching { adapter.fromJson(res.text) }.getOrNull()
                if (remote == null) {
                    val books = runCatching { bookDao.getAllBooksSync() }.getOrDefault(emptyList())
                    val bundle = BookMetadataSyncStore.exportSyncBundle(context, books)
                    if (bundle.items.isNotEmpty() || isDirty) {
                        ensureDir()
                        val coversOk = uploadPendingCustomCovers(context, backend, profileFolder, books, ensureDir)
                        if (backend.uploadJson(context, remotePath, adapter.toJson(bundle)) && coversOk) {
                            if (clearDirtyFlags) SyncOutboxManager.markBookMetadataSynced(context, syncStartedAt)
                            return bundle.lastUpdated
                        }
                        throw TransientProfileUploadException("Failed uploading book_metadata.json to ${backend.displayName}")
                    }
                    return localTs
                }

                val mergeResult = BookMetadataSyncStore.mergeRemoteBundle(context, remote, bookDao)
                if (mergeResult.neededCoverDownloads.isNotEmpty()) {
                    downloadNeededCovers(
                        context = context,
                        backend = backend,
                        profileFolder = profileFolder,
                        needed = mergeResult.neededCoverDownloads,
                        bookDao = bookDao
                    )
                }

                val books = runCatching { bookDao.getAllBooksSync() }.getOrDefault(emptyList())
                val hasPendingCovers = BookMetadataSyncStore.collectCoversToUpload(context, books, backend.displayName).isNotEmpty()
                if (mergeResult.remoteNeedsUpload || isDirty || hasPendingCovers) {
                    ensureDir()
                    val coversOk = uploadPendingCustomCovers(context, backend, profileFolder, books, ensureDir)
                    val bundle = BookMetadataSyncStore.exportSyncBundle(context, books)
                    if (backend.uploadJson(context, remotePath, adapter.toJson(bundle)) && coversOk) {
                        if (clearDirtyFlags) SyncOutboxManager.markBookMetadataSynced(context, syncStartedAt)
                        maxOf(BookMetadataSyncStore.getLastUpdatedAt(context), bundle.lastUpdated, remote.lastUpdated)
                    } else {
                        throw TransientProfileUploadException("Failed uploading book_metadata.json to ${backend.displayName}")
                    }
                } else {
                    if (clearDirtyFlags) SyncOutboxManager.markBookMetadataSynced(context, syncStartedAt)
                    maxOf(BookMetadataSyncStore.getLastUpdatedAt(context), remote.lastUpdated)
                }
            }
            is CloudTextResult.NotFound -> {
                val books = runCatching { bookDao.getAllBooksSync() }.getOrDefault(emptyList())
                val bundle = BookMetadataSyncStore.exportSyncBundle(context, books)
                if (bundle.items.isNotEmpty() || isDirty) {
                    ensureDir()
                    val coversOk = uploadPendingCustomCovers(context, backend, profileFolder, books, ensureDir)
                    if (backend.uploadJson(context, remotePath, adapter.toJson(bundle)) && coversOk) {
                        if (clearDirtyFlags) SyncOutboxManager.markBookMetadataSynced(context, syncStartedAt)
                        bundle.lastUpdated
                    } else {
                        throw TransientProfileUploadException("Failed creating book_metadata.json on ${backend.displayName}")
                    }
                } else {
                    if (clearDirtyFlags) SyncOutboxManager.markBookMetadataSynced(context, syncStartedAt)
                    localTs
                }
            }
            is CloudTextResult.Error -> {
                Log.w(TAG, "[${backend.displayName}] Book metadata download failed: ${res.error.message}")
                if (isFatalAuthOrHostFailure(res.error)) onNetworkFailure?.invoke()
                throw res.error
            }
        }
    }

    private suspend fun uploadPendingCustomCovers(
        context: Context,
        backend: SyncBackend,
        profileFolder: String,
        books: List<BookEntity>,
        ensureDir: suspend () -> Unit
    ): Boolean {
        val pending = BookMetadataSyncStore.collectCoversToUpload(context, books, backend.displayName)
        if (pending.isEmpty()) return true
        ensureDir()
        val coversFolder = backend.normalizePath("$profileFolder/covers")
        backend.ensureDirectory(context, coversFolder)

        var allOk = true
        for ((coverHash, file) in pending) {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) {
                throw CancellationException("Синхронизация отменена")
            }
            val remoteCoverPath = backend.normalizePath("$coversFolder/$coverHash.jpg")
            val existingMeta = runCatching { backend.getFileMetadata(context, remoteCoverPath) }.getOrNull()
            if (existingMeta != null && (existingMeta.size ?: 0L) > 0L) {
                BookMetadataSyncStore.markCoverUploaded(context, backend.displayName, coverHash)
                continue
            }
            val uploaded = runCatching { backend.uploadFile(context, file, remoteCoverPath) }.getOrDefault(false)
            if (uploaded) {
                BookMetadataSyncStore.markCoverUploaded(context, backend.displayName, coverHash)
            } else {
                allOk = false
                Log.w(TAG, "[${backend.displayName}] Failed uploading custom cover $coverHash.jpg")
            }
        }
        return allOk
    }

    private suspend fun downloadNeededCovers(
        context: Context,
        backend: SyncBackend,
        profileFolder: String,
        needed: List<BookMetadataSyncStore.NeededCoverDownload>,
        bookDao: BookDao
    ) {
        if (needed.isEmpty()) return
        for (item in needed) {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) {
                throw CancellationException("Синхронизация отменена")
            }
            val targetFile = BookMetadataSyncStore.downloadCustomCoverAsset(
                context = context,
                backend = backend,
                profileFolder = profileFolder,
                bookSha1 = item.bookSha1,
                coverHash = item.coverHash
            )
            if (targetFile != null) {
                runCatching { bookDao.updateCoverPath(item.bookSha1, targetFile.absolutePath) }
                ReaderDocumentCache.invalidate(item.bookSha1)
            } else {
                BookMetadataSyncStore.resetMetaTimestampForCoverRetry(context, item.bookSha1)
            }
        }
    }

    private fun currentLocalTimestamps(
        context: Context,
        knownManifest: SyncManifestPayload?
    ): ProfileSyncTimestamps {
        return ProfileSyncTimestamps(
            profileUpdatedAt = maxOf(runCatching { SettingsManager.getProfileModifiedAt(context) }.getOrDefault(0L), knownManifest?.profileUpdatedAt ?: 0L),
            libraryFlagsUpdatedAt = maxOf(runCatching { LibraryFlagsSyncStore.getLastUpdatedAt(context) }.getOrDefault(0L), knownManifest?.libraryFlagsUpdatedAt ?: 0L),
            ttsDictionaryUpdatedAt = maxOf(runCatching { TtsPronunciationManager.getLastUpdatedAt(context) }.getOrDefault(0L), knownManifest?.ttsDictionaryUpdatedAt ?: 0L),
            readingStatsUpdatedAt = maxOf(runCatching { ReadingStatsManager.getLastUpdatedAt(context) }.getOrDefault(0L), knownManifest?.readingStatsUpdatedAt ?: 0L),
            bookMetadataUpdatedAt = maxOf(runCatching { BookMetadataSyncStore.getLastUpdatedAt(context) }.getOrDefault(0L), knownManifest?.bookMetadataUpdatedAt ?: 0L)
        )
    }
}
