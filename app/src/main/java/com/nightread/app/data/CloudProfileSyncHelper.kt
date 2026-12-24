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
    val readingStatsUpdatedAt: Long = 0L
)

/**
 * Syncs cross-device reader profile settings, library flags (Favorite / Want-to-Read),
 * TTS pronunciation dictionary, and monotonic reading statistics via Profile JSON files
 * on both Yandex Disk and KaraDAV.
 */
object CloudProfileSyncHelper {
    private const val TAG = "CloudProfileSyncHelper"
    private const val PROFILE_STEP_TIMEOUT_MS = 15_000L

    private suspend fun runProfileStep(
        backendName: String,
        stepName: String,
        fallbackTs: Long,
        block: suspend () -> Long
    ): Long {
        return try {
            val result = withTimeoutOrNull(PROFILE_STEP_TIMEOUT_MS) {
                block()
            }
            if (result == null) {
                Log.w(TAG, "[$backendName] $stepName timed out after ${PROFILE_STEP_TIMEOUT_MS}ms; continuing sync")
                fallbackTs
            } else {
                result
            }
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw e
            Log.w(TAG, "[$backendName] $stepName cancelled unexpectedly: ${e.message}")
            fallbackTs
        } catch (e: Exception) {
            Log.w(TAG, "[$backendName] $stepName failed: ${e.message}")
            fallbackTs
        }
    }

    private suspend fun ensureProfileDirectorySafe(
        context: Context,
        backend: SyncBackend,
        folder: String,
        profileFolder: String
    ): Boolean {
        return try {
            val ok = withTimeoutOrNull(PROFILE_STEP_TIMEOUT_MS) {
                backend.ensureDirectory(context, folder)
                backend.ensureDirectory(context, profileFolder)
                true
            }
            if (ok != true) {
                Log.w(TAG, "[${backend.displayName}] ensureDirectory($profileFolder) timed out after ${PROFILE_STEP_TIMEOUT_MS}ms")
                false
            } else {
                true
            }
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw e
            Log.w(TAG, "[${backend.displayName}] ensureDirectory cancelled unexpectedly: ${e.message}")
            false
        } catch (e: Exception) {
            Log.w(TAG, "[${backend.displayName}] ensureDirectory failed for $profileFolder: ${e.message}")
            false
        }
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

        val folder = resolvedFolder ?: backend.resolveSyncFolder(context)
        val profileFolder = backend.normalizePath("$folder/Profile")
        var ensuredDir = false

        suspend fun ensureDirIfNeeded() {
            if (!ensuredDir) {
                ensuredDir = ensureProfileDirectorySafe(context, backend, folder, profileFolder)
            }
        }

        val syncProfileAndTts = SyncSettingsManager.isSyncProfileAndTtsEnabled(context)
        val syncStats = SyncSettingsManager.isSyncReadingStatsEnabled(context)

        val totalSteps = 1 + (if (syncProfileAndTts) 2 else 0) + (if (syncStats) 1 else 0)
        var completedSteps = 0

        var outProfileTs = maxOf(
            SettingsManager.getProfileModifiedAt(context),
            knownManifest?.profileUpdatedAt ?: 0L
        )
        var outFlagsTs = maxOf(
            LibraryFlagsSyncStore.getLastUpdatedAt(context),
            knownManifest?.libraryFlagsUpdatedAt ?: 0L
        )
        var outTtsTs = maxOf(
            TtsPronunciationManager.getLastUpdatedAt(context),
            knownManifest?.ttsDictionaryUpdatedAt ?: 0L
        )
        var outStatsTs = maxOf(
            ReadingStatsManager.getLastUpdatedAt(context),
            knownManifest?.readingStatsUpdatedAt ?: 0L
        )

        if (syncProfileAndTts) {
            onProgress?.invoke(completedSteps, totalSteps, "Настройки читалки")
            outProfileTs = runProfileStep(backend.displayName, "syncReaderProfile", outProfileTs) {
                syncReaderProfile(
                    context = context,
                    backend = backend,
                    profileFolder = profileFolder,
                    knownRemoteTs = knownManifest?.profileUpdatedAt ?: 0L,
                    ensureDir = { ensureDirIfNeeded() }
                )
            }
            completedSteps++
            onProgress?.invoke(completedSteps, totalSteps, "Настройки читалки")
            currentCoroutineContext().ensureActive()
        }

        onProgress?.invoke(completedSteps, totalSteps, "Избранное и списки книг")
        outFlagsTs = runProfileStep(backend.displayName, "syncLibraryFlags", outFlagsTs) {
            syncLibraryFlags(
                context = context,
                backend = backend,
                profileFolder = profileFolder,
                knownRemoteTs = knownManifest?.libraryFlagsUpdatedAt ?: 0L,
                ensureDir = { ensureDirIfNeeded() }
            )
        }
        completedSteps++
        onProgress?.invoke(completedSteps, totalSteps, "Избранное и списки книг")
        currentCoroutineContext().ensureActive()

        if (syncProfileAndTts) {
            onProgress?.invoke(completedSteps, totalSteps, "Словарь произношения TTS")
            outTtsTs = runProfileStep(backend.displayName, "syncTtsDictionary", outTtsTs) {
                syncTtsDictionary(
                    context = context,
                    backend = backend,
                    profileFolder = profileFolder,
                    knownRemoteTs = knownManifest?.ttsDictionaryUpdatedAt ?: 0L,
                    ensureDir = { ensureDirIfNeeded() }
                )
            }
            completedSteps++
            onProgress?.invoke(completedSteps, totalSteps, "Словарь произношения TTS")
            currentCoroutineContext().ensureActive()
        }

        if (syncStats) {
            onProgress?.invoke(completedSteps, totalSteps, "Статистика чтения")
            outStatsTs = runProfileStep(backend.displayName, "syncReadingStats", outStatsTs) {
                syncReadingStats(
                    context = context,
                    backend = backend,
                    profileFolder = profileFolder,
                    knownRemoteTs = knownManifest?.readingStatsUpdatedAt ?: 0L,
                    ensureDir = { ensureDirIfNeeded() }
                )
            }
            completedSteps++
            onProgress?.invoke(completedSteps, totalSteps, "Статистика чтения")
        }

        ProfileSyncTimestamps(
            profileUpdatedAt = outProfileTs,
            libraryFlagsUpdatedAt = outFlagsTs,
            ttsDictionaryUpdatedAt = outTtsTs,
            readingStatsUpdatedAt = outStatsTs
        )
    }

    suspend fun syncDirtyProfileItems(
        context: Context,
        backend: SyncBackend,
        resolvedFolder: String? = null,
        forceProfile: Boolean = false,
        forceFlags: Boolean = false,
        forceTts: Boolean = false,
        forceStats: Boolean = false
    ): Boolean = withContext(Dispatchers.IO) {
        if (!backend.isConfigured(context) || !backend.hasNetworkConnection(context)) {
            return@withContext false
        }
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
        val needTts = syncProfileAndTts && (forceTts || SyncOutboxManager.isTtsDictionaryDirty(context))
        val needStats = syncStats && (forceStats || SyncOutboxManager.isReadingStatsDirty(context))

        if (!needProfile && !needFlags && !needTts && !needStats) {
            return@withContext true
        }

        val folder = resolvedFolder ?: backend.resolveSyncFolder(context)
        val profileFolder = backend.normalizePath("$folder/Profile")
        var ensuredDir = false

        suspend fun ensureDirIfNeeded() {
            if (!ensuredDir) {
                ensuredDir = ensureProfileDirectorySafe(context, backend, folder, profileFolder)
            }
        }

        suspend fun runDirtyStep(stepName: String, block: suspend () -> Long): Boolean {
            return try {
                val res = withTimeoutOrNull(PROFILE_STEP_TIMEOUT_MS) { block() }
                if (res == null) {
                    Log.w(TAG, "[${backend.displayName}] $stepName (dirty) timed out after ${PROFILE_STEP_TIMEOUT_MS}ms")
                    false
                } else {
                    true
                }
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                if (SyncCancellationManager.isCancelled()) throw e
                Log.w(TAG, "[${backend.displayName}] $stepName (dirty) cancelled unexpectedly: ${e.message}")
                false
            } catch (e: Exception) {
                Log.w(TAG, "[${backend.displayName}] $stepName (dirty) failed: ${e.message}")
                false
            }
        }

        var allOk = true
        if (needProfile) {
            if (!runDirtyStep("syncReaderProfile") {
                    syncReaderProfile(context, backend, profileFolder, 0L, forceUpload = needProfile) { ensureDirIfNeeded() }
                }
            ) allOk = false
        }
        if (needFlags) {
            if (!runDirtyStep("syncLibraryFlags") {
                    syncLibraryFlags(context, backend, profileFolder, 0L, forceUpload = needFlags) { ensureDirIfNeeded() }
                }
            ) allOk = false
        }
        if (needTts) {
            if (!runDirtyStep("syncTtsDictionary") {
                    syncTtsDictionary(context, backend, profileFolder, 0L, forceUpload = needTts) { ensureDirIfNeeded() }
                }
            ) allOk = false
        }
        if (needStats) {
            if (!runDirtyStep("syncReadingStats") {
                    syncReadingStats(context, backend, profileFolder, 0L, forceUpload = needStats) { ensureDirIfNeeded() }
                }
            ) allOk = false
        }
        allOk
    }

    private suspend fun syncReaderProfile(
        context: Context,
        backend: SyncBackend,
        profileFolder: String,
        knownRemoteTs: Long,
        forceUpload: Boolean = false,
        ensureDir: suspend () -> Unit
    ): Long {
        val syncStartedAt = System.currentTimeMillis()
        val localTs = SettingsManager.getProfileModifiedAt(context)
        val isDirty = forceUpload || SyncOutboxManager.isProfileDirty(context)

        if (!isDirty && knownRemoteTs > 0L && localTs >= knownRemoteTs) {
            return localTs
        }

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
                            SyncOutboxManager.markProfileSynced(context, syncStartedAt)
                            return payload.updatedAt
                        }
                    }
                    return localTs
                }
                when {
                    remote.updatedAt > localTs -> {
                        SettingsManager.applyRemoteProfileSyncPayload(context, remote)
                        SyncOutboxManager.markProfileSynced(context, syncStartedAt)
                        remote.updatedAt
                    }
                    localTs > remote.updatedAt || isDirty -> {
                        ensureDir()
                        val payload = SettingsManager.exportProfileSyncPayload(context)
                        if (backend.uploadJson(context, remotePath, adapter.toJson(payload))) {
                            SyncOutboxManager.markProfileSynced(context, syncStartedAt)
                            payload.updatedAt
                        } else {
                            maxOf(localTs, remote.updatedAt)
                        }
                    }
                    else -> {
                        SyncOutboxManager.markProfileSynced(context, syncStartedAt)
                        remote.updatedAt
                    }
                }
            }
            is CloudTextResult.NotFound -> {
                ensureDir()
                val payload = SettingsManager.exportProfileSyncPayload(context)
                if (backend.uploadJson(context, remotePath, adapter.toJson(payload))) {
                    SyncOutboxManager.markProfileSynced(context, syncStartedAt)
                    payload.updatedAt
                } else {
                    localTs
                }
            }
            is CloudTextResult.Error -> {
                Log.w(TAG, "[${backend.displayName}] Profile download failed: ${res.error.message}")
                maxOf(localTs, knownRemoteTs)
            }
        }
    }

    private suspend fun syncLibraryFlags(
        context: Context,
        backend: SyncBackend,
        profileFolder: String,
        knownRemoteTs: Long,
        forceUpload: Boolean = false,
        ensureDir: suspend () -> Unit
    ): Long {
        val syncStartedAt = System.currentTimeMillis()
        val localTs = LibraryFlagsSyncStore.getLastUpdatedAt(context)
        val isDirty = forceUpload || SyncOutboxManager.isLibraryFlagsDirty(context)

        if (!isDirty && knownRemoteTs > 0L && localTs >= knownRemoteTs) {
            return localTs
        }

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
                            SyncOutboxManager.markLibraryFlagsSynced(context, syncStartedAt)
                            return bundle.lastUpdated
                        }
                    }
                    return localTs
                }
                val (_, remoteNeedsUpload) = LibraryFlagsSyncStore.mergeRemoteBundle(context, remote, bookDao)
                if (remoteNeedsUpload || isDirty) {
                    ensureDir()
                    val books = runCatching { bookDao.getAllBooksSync() }.getOrDefault(emptyList())
                    val bundle = LibraryFlagsSyncStore.exportSyncBundle(context, books)
                    if (backend.uploadJson(context, remotePath, adapter.toJson(bundle))) {
                        SyncOutboxManager.markLibraryFlagsSynced(context, syncStartedAt)
                        maxOf(bundle.lastUpdated, remote.lastUpdated)
                    } else {
                        maxOf(localTs, remote.lastUpdated)
                    }
                } else {
                    SyncOutboxManager.markLibraryFlagsSynced(context, syncStartedAt)
                    maxOf(localTs, remote.lastUpdated)
                }
            }
            is CloudTextResult.NotFound -> {
                val books = runCatching { bookDao.getAllBooksSync() }.getOrDefault(emptyList())
                val bundle = LibraryFlagsSyncStore.exportSyncBundle(context, books)
                if (bundle.items.isNotEmpty() || isDirty) {
                    ensureDir()
                    if (backend.uploadJson(context, remotePath, adapter.toJson(bundle))) {
                        SyncOutboxManager.markLibraryFlagsSynced(context, syncStartedAt)
                        bundle.lastUpdated
                    } else {
                        localTs
                    }
                } else {
                    SyncOutboxManager.markLibraryFlagsSynced(context, syncStartedAt)
                    localTs
                }
            }
            is CloudTextResult.Error -> {
                Log.w(TAG, "[${backend.displayName}] Library flags download failed: ${res.error.message}")
                maxOf(localTs, knownRemoteTs)
            }
        }
    }

    private suspend fun syncTtsDictionary(
        context: Context,
        backend: SyncBackend,
        profileFolder: String,
        knownRemoteTs: Long,
        forceUpload: Boolean = false,
        ensureDir: suspend () -> Unit
    ): Long {
        val syncStartedAt = System.currentTimeMillis()
        val localTs = TtsPronunciationManager.getLastUpdatedAt(context)
        val isDirty = forceUpload || SyncOutboxManager.isTtsDictionaryDirty(context)

        if (!isDirty && knownRemoteTs > 0L && localTs >= knownRemoteTs) {
            return localTs
        }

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
                            SyncOutboxManager.markTtsDictionarySynced(context, syncStartedAt)
                            return bundle.lastUpdated
                        }
                    }
                    return localTs
                }
                val (_, remoteNeedsUpload) = TtsPronunciationManager.mergeRemoteBundle(context, remote)
                if (remoteNeedsUpload || isDirty) {
                    ensureDir()
                    val bundle = TtsPronunciationManager.exportSyncBundle(context)
                    if (backend.uploadJson(context, remotePath, adapter.toJson(bundle))) {
                        SyncOutboxManager.markTtsDictionarySynced(context, syncStartedAt)
                        maxOf(bundle.lastUpdated, remote.lastUpdated)
                    } else {
                        maxOf(localTs, remote.lastUpdated)
                    }
                } else {
                    SyncOutboxManager.markTtsDictionarySynced(context, syncStartedAt)
                    maxOf(TtsPronunciationManager.getLastUpdatedAt(context), remote.lastUpdated)
                }
            }
            is CloudTextResult.NotFound -> {
                val bundle = TtsPronunciationManager.exportSyncBundle(context)
                if (bundle.rules.isNotEmpty() || isDirty) {
                    ensureDir()
                    if (backend.uploadJson(context, remotePath, adapter.toJson(bundle))) {
                        SyncOutboxManager.markTtsDictionarySynced(context, syncStartedAt)
                        bundle.lastUpdated
                    } else {
                        localTs
                    }
                } else {
                    SyncOutboxManager.markTtsDictionarySynced(context, syncStartedAt)
                    localTs
                }
            }
            is CloudTextResult.Error -> {
                Log.w(TAG, "[${backend.displayName}] TTS dictionary download failed: ${res.error.message}")
                maxOf(localTs, knownRemoteTs)
            }
        }
    }

    private suspend fun syncReadingStats(
        context: Context,
        backend: SyncBackend,
        profileFolder: String,
        knownRemoteTs: Long,
        forceUpload: Boolean = false,
        ensureDir: suspend () -> Unit
    ): Long {
        val syncStartedAt = System.currentTimeMillis()
        val localTs = ReadingStatsManager.getLastUpdatedAt(context)
        val isDirty = forceUpload || SyncOutboxManager.isReadingStatsDirty(context)

        if (!isDirty && knownRemoteTs > 0L && localTs >= knownRemoteTs) {
            return localTs
        }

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
                            SyncOutboxManager.markReadingStatsSynced(context, syncStartedAt)
                            return payload.lastUpdated
                        }
                    }
                    return localTs
                }
                val (_, remoteNeedsUpload) = ReadingStatsManager.mergeRemotePayload(context, remote)
                if (remoteNeedsUpload || isDirty) {
                    ensureDir()
                    val payload = ReadingStatsManager.exportSyncPayload(context)
                    if (backend.uploadJson(context, remotePath, adapter.toJson(payload))) {
                        SyncOutboxManager.markReadingStatsSynced(context, syncStartedAt)
                        maxOf(payload.lastUpdated, remote.lastUpdated)
                    } else {
                        maxOf(localTs, remote.lastUpdated)
                    }
                } else {
                    SyncOutboxManager.markReadingStatsSynced(context, syncStartedAt)
                    maxOf(ReadingStatsManager.getLastUpdatedAt(context), remote.lastUpdated)
                }
            }
            is CloudTextResult.NotFound -> {
                val payload = ReadingStatsManager.exportSyncPayload(context)
                if (payload.daySeconds.isNotEmpty() || payload.activeDays.isNotEmpty() || payload.lastUpdated > 0L || isDirty) {
                    ensureDir()
                    if (backend.uploadJson(context, remotePath, adapter.toJson(payload))) {
                        SyncOutboxManager.markReadingStatsSynced(context, syncStartedAt)
                        payload.lastUpdated
                    } else {
                        localTs
                    }
                } else {
                    SyncOutboxManager.markReadingStatsSynced(context, syncStartedAt)
                    localTs
                }
            }
            is CloudTextResult.Error -> {
                Log.w(TAG, "[${backend.displayName}] Reading stats download failed: ${res.error.message}")
                maxOf(localTs, knownRemoteTs)
            }
        }
    }

    private fun currentLocalTimestamps(
        context: Context,
        knownManifest: SyncManifestPayload?
    ): ProfileSyncTimestamps {
        return ProfileSyncTimestamps(
            profileUpdatedAt = maxOf(SettingsManager.getProfileModifiedAt(context), knownManifest?.profileUpdatedAt ?: 0L),
            libraryFlagsUpdatedAt = maxOf(LibraryFlagsSyncStore.getLastUpdatedAt(context), knownManifest?.libraryFlagsUpdatedAt ?: 0L),
            ttsDictionaryUpdatedAt = maxOf(TtsPronunciationManager.getLastUpdatedAt(context), knownManifest?.ttsDictionaryUpdatedAt ?: 0L),
            readingStatsUpdatedAt = maxOf(ReadingStatsManager.getLastUpdatedAt(context), knownManifest?.readingStatsUpdatedAt ?: 0L)
        )
    }
}
