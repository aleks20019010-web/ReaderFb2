package com.nightread.app.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.ConcurrentHashMap

@RunWith(RobolectricTestRunner::class)
class SyncAndBackupIntegrationTest {

    private lateinit var context: Context

    private class FakeSyncBackend(
        var configured: Boolean = true,
        var networkAvailable: Boolean = true,
        var syncFolder: String = "/NightReadSync"
    ) : SyncBackend {
        override val provider: SyncProvider = SyncProvider.YANDEX_DISK
        override val displayName: String = "FakeCloud"

        val remoteFiles = ConcurrentHashMap<String, String>()
        val createdDirs = LinkedHashSet<String>()
        var lastSavedSyncTs: Long = 0L

        override fun isConfigured(context: Context): Boolean = configured
        override fun hasNetworkConnection(context: Context): Boolean = networkAvailable
        override fun normalizePath(path: String): String {
            val cleaned = path.trim().replace("//", "/")
            return if (cleaned.startsWith("/")) cleaned else "/$cleaned"
        }

        override fun cachePathKey(remotePath: String): String = normalizePath(remotePath)
        override fun getSyncFolder(context: Context): String = syncFolder
        override fun setSyncFolder(context: Context, folder: String) {
            syncFolder = folder
        }

        override suspend fun resolveSyncFolder(context: Context): String = normalizePath(syncFolder)

        override suspend fun ensureDirectory(context: Context, path: String): Boolean {
            createdDirs.add(normalizePath(path))
            return true
        }

        override suspend fun listFiles(context: Context, folderPath: String): List<ResourceItem> = emptyList()
        override suspend fun listFolders(context: Context, folderPath: String, throwOnError: Boolean): List<ResourceItem> = emptyList()
        override suspend fun downloadFile(context: Context, remotePath: String, destinationFile: File): Boolean = false
        override suspend fun uploadFile(
            context: Context,
            localFile: File,
            remotePath: String,
            onProgress: ((Long, Long) -> Unit)?
        ): Boolean = false

        override suspend fun deleteFile(context: Context, remotePath: String): Boolean {
            return remoteFiles.remove(normalizePath(remotePath)) != null
        }

        override suspend fun getFileMetadata(context: Context, remotePath: String): ResourceItem? = null

        override suspend fun downloadText(context: Context, remotePath: String): String? {
            return remoteFiles[normalizePath(remotePath)]
        }

        override suspend fun uploadJson(context: Context, remotePath: String, json: String): Boolean {
            remoteFiles[normalizePath(remotePath)] = json
            return true
        }

        override fun saveSyncTimestamp(context: Context) {
            lastSavedSyncTs = System.currentTimeMillis()
        }

        override fun getLastSyncTimestamp(context: Context): Long = lastSavedSyncTs
    }

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        clearAllTestState()
    }

    @After
    fun tearDown() = runBlocking {
        clearAllTestState()
    }

    private suspend fun clearAllTestState() {
        SettingsManager.isApplyingRemoteSync = false
        SyncOutboxManager.clearAll(context)
        listOf(
            "sync_outbox_prefs",
            "library_flags_sync_prefs",
            "reading_stats_prefs",
            "sync_settings_prefs",
            "note_sync_prefs",
            "bookmark_sync_prefs",
            "reader_prefs",
            "tts_sync_meta",
            "book_metadata_sync_prefs"
        ).forEach { name ->
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        }
        TtsPronunciationManager.saveRules(context, emptyList(), notifySync = false)
        val appDb = AppDatabase.getDatabase(context)
        appDb.bookDao().deleteAllBooks()
        appDb.noteDao().getAllNotesIncludingDeletedSync().forEach { appDb.noteDao().deleteNoteById(it.id) }
        val bmDb = BookmarkDatabase.getDatabase(context)
        bmDb.bookmarkDao().getAllBookmarksIncludingDeletedSync().forEach { bmDb.bookmarkDao().deleteBookmark(it) }
    }

    @Test
    fun syncOutboxManager_enforcesTimestampOrderingRetriesAndDirtyFlags() {
        SyncOutboxManager.enqueueProgress(context, sha1 = "sha-a", charOffset = 500, timestamp = 2_000L)
        // Older timestamp should not overwrite newer queued offset
        SyncOutboxManager.enqueueProgress(context, sha1 = "sha-a", charOffset = 100, timestamp = 1_500L)

        var entries = SyncOutboxManager.getPendingProgressEntries(context)
        assertEquals(1, entries.size)
        assertEquals(500, entries[0].charOffset)

        SyncOutboxManager.recordAttemptFailure(context, "sha-a", "timeout")
        entries = SyncOutboxManager.getPendingProgressEntries(context)
        assertEquals(1, entries[0].attempts)
        assertEquals("timeout", entries[0].lastError)

        // Newer edit arrives after failure -> resets attempts
        SyncOutboxManager.enqueueProgress(context, sha1 = "sha-a", charOffset = 900, timestamp = 3_000L)
        entries = SyncOutboxManager.getPendingProgressEntries(context)
        assertEquals(900, entries[0].charOffset)
        assertEquals(0, entries[0].attempts)

        // Uploading older timestamp should keep the newer queued entry
        SyncOutboxManager.markProgressUploaded(context, "sha-a", charOffset = 500, timestamp = 2_000L)
        assertTrue(SyncOutboxManager.hasPending(context))

        // Uploading current timestamp removes entry
        SyncOutboxManager.markProgressUploaded(context, "sha-a", charOffset = 900, timestamp = 3_000L)
        assertEquals(emptyList<SyncOutboxManager.PendingProgressEntry>(), SyncOutboxManager.getPendingProgressEntries(context))

        // Dirty flags & summary
        SyncOutboxManager.markNotesDirty(context, timestamp = 4_000L, bookId = "sha-a")
        SyncOutboxManager.markBookmarksDirty(context, timestamp = 4_000L, bookSha1 = "sha-b")
        SyncOutboxManager.markProfileDirty(context, timestamp = 4_000L)
        SyncOutboxManager.markLibraryFlagsDirty(context, timestamp = 4_000L)
        SyncOutboxManager.markTtsDictionaryDirty(context, timestamp = 4_000L)
        SyncOutboxManager.markReadingStatsDirty(context, timestamp = 4_000L)

        val summary = SyncOutboxManager.getOutboxSummary(context)
        assertEquals(6, summary.totalCount)
        assertEquals(setOf("sha-a", "sha-b"), summary.dirtyMetaBookIds)

        // Syncing at earlier timestamp must NOT clear newer dirty flags
        SyncOutboxManager.markNotesSynced(context, syncedAtMs = 3_500L)
        assertTrue(SyncOutboxManager.isNotesDirty(context))

        SyncOutboxManager.markNotesSynced(context, syncedAtMs = 4_000L)
        SyncOutboxManager.markBookmarksSynced(context, syncedAtMs = 4_000L)
        SyncOutboxManager.markProfileSynced(context, syncedAtMs = 4_000L)
        SyncOutboxManager.markLibraryFlagsSynced(context, syncedAtMs = 4_000L)
        SyncOutboxManager.markTtsDictionarySynced(context, syncedAtMs = 4_000L)
        SyncOutboxManager.markReadingStatsSynced(context, syncedAtMs = 4_000L)
        assertFalse(SyncOutboxManager.hasPending(context))
    }

    @Test
    fun libraryFlagsSyncStore_protectsFirstSyncFavoritesAndAppliesLwwRemovals() = runBlocking {
        val dao = AppDatabase.getDatabase(context).bookDao()
        val bookFirstSyncProtected = BookEntity(
            sha1 = "flag-1",
            title = "Локально избранная без метки времени",
            author = "Автор 1",
            filePath = "/books/f1.fb2",
            isFavorite = true,
            isWantToRead = false
        )
        val bookTrackedLocal = BookEntity(
            sha1 = "flag-2",
            title = "Книга с историей флагов",
            author = "Автор 2",
            filePath = "/books/f2.fb2",
            isFavorite = true,
            isWantToRead = false
        )
        dao.insertBooks(listOf(bookFirstSyncProtected, bookTrackedLocal))
        LibraryFlagsSyncStore.recordFlagChange(context, "flag-2", timestamp = 1_000L)

        val remote = SyncLibraryFlagsBundlePayload(
            version = 1,
            lastUpdated = 2_000L,
            items = listOf(
                LibraryBookFlagSyncPayload(
                    syncKey = SyncKeyHelper.getSyncKey("f1.fb2", "flag-1"),
                    sha1 = "flag-1",
                    title = bookFirstSyncProtected.title,
                    author = bookFirstSyncProtected.author,
                    isFavorite = false,
                    isWantToRead = false,
                    updatedAt = 2_000L
                ),
                LibraryBookFlagSyncPayload(
                    syncKey = SyncKeyHelper.getSyncKey("f2.fb2", "flag-2"),
                    sha1 = "flag-2",
                    title = bookTrackedLocal.title,
                    author = bookTrackedLocal.author,
                    isFavorite = false,
                    isWantToRead = true,
                    updatedAt = 2_000L
                )
            )
        )

        val (localChanged, remoteNeedsUpload) = LibraryFlagsSyncStore.mergeRemoteBundle(context, remote, dao)
        assertTrue(localChanged)
        assertTrue(remoteNeedsUpload) // flag-1 local favorite preserved & queued to push back

        assertTrue(dao.getBookBySha1("flag-1")!!.isFavorite)
        val mergedFlag2 = dao.getBookBySha1("flag-2")!!
        assertFalse(mergedFlag2.isFavorite)
        assertTrue(mergedFlag2.isWantToRead)

        val exported = LibraryFlagsSyncStore.exportSyncBundle(context, dao.getAllBooksSync())
        assertEquals(2, exported.items.size)
    }

    @Test
    fun libraryFlagsSyncStore_cachesMissingBooksPreservesOnExportAndAppliesOnReady() = runBlocking {
        val dao = AppDatabase.getDatabase(context).bookDao()
        val missingSyncKey = SyncKeyHelper.getSyncKey("cloud_only.fb2", "remote-missing")
        val remote = SyncLibraryFlagsBundlePayload(
            version = 1,
            lastUpdated = 5_000L,
            items = listOf(
                LibraryBookFlagSyncPayload(
                    syncKey = missingSyncKey,
                    sha1 = "remote-missing",
                    title = "Облачная книга",
                    author = "Автор Облака",
                    isFavorite = true,
                    isWantToRead = true,
                    updatedAt = 5_000L
                )
            )
        )

        // 1) Merge when local library is empty -> must cache remote flag without losing it
        val (emptyLocalChanged, emptyNeedsUpload) = LibraryFlagsSyncStore.mergeRemoteBundle(context, remote, dao)
        assertFalse(emptyLocalChanged)
        assertFalse(emptyNeedsUpload)

        // 2) Insert another local book with an un-timestamped pre-sync favorite
        val localOther = BookEntity(
            sha1 = "local-other",
            title = "Локальная книга",
            author = "Локальный автор",
            filePath = "/books/local_other.fb2",
            isFavorite = true,
            isWantToRead = false
        )
        dao.insertBook(localOther)

        val exported = LibraryFlagsSyncStore.exportSyncBundle(context, dao.getAllBooksSync())
        assertEquals(2, exported.items.size)
        assertTrue(exported.items.any { it.sha1 == "remote-missing" && it.isFavorite && it.isWantToRead })
        assertTrue(LibraryFlagsSyncStore.getBookFlagUpdatedAt(context, "local-other") > 0L)

        // 3) Later the missing book arrives locally -> applyCachedFlagsOnBookReady restores its flags
        val downloadedBook = BookEntity(
            sha1 = "remote-missing",
            title = "Облачная книга",
            author = "Автор Облака",
            filePath = "/books/cloud_only.fb2",
            isFavorite = false,
            isWantToRead = false
        )
        dao.insertBook(downloadedBook)
        val applied = LibraryFlagsSyncStore.applyCachedFlagsOnBookReady(context, downloadedBook, dao)
        assertTrue(applied.isFavorite)
        assertTrue(applied.isWantToRead)
        val stored = dao.getBookBySha1("remote-missing")!!
        assertTrue(stored.isFavorite)
        assertTrue(stored.isWantToRead)
    }

    @Test
    fun cloudProfileSyncHelper_pullsNewerLibraryFlagsEvenWhenManifestTimestampIsStale() = runBlocking {
        val dao = AppDatabase.getDatabase(context).bookDao()
        val book = BookEntity(
            sha1 = "stale-flag-book",
            title = "Книга со старым манифестом",
            author = "Автор",
            filePath = "/books/stale_flag.fb2",
            isFavorite = false,
            isWantToRead = false
        )
        dao.insertBook(book)
        LibraryFlagsSyncStore.recordFlagChange(context, book.sha1, timestamp = 1_000L)
        SyncOutboxManager.markLibraryFlagsSynced(context, syncedAtMs = 1_500L)

        val backend = FakeSyncBackend(configured = true, networkAvailable = true)
        val flagsAdapter = YandexDiskManager.moshi.adapter(SyncLibraryFlagsBundlePayload::class.java)
        val remoteBundle = SyncLibraryFlagsBundlePayload(
            version = 1,
            lastUpdated = 5_000L,
            items = listOf(
                LibraryBookFlagSyncPayload(
                    syncKey = SyncKeyHelper.getSyncKey("stale_flag.fb2", book.sha1),
                    sha1 = book.sha1,
                    title = book.title,
                    author = book.author,
                    isFavorite = true,
                    isWantToRead = true,
                    updatedAt = 5_000L
                )
            )
        )
        backend.remoteFiles["/NightReadSync/Profile/library_flags.json"] = flagsAdapter.toJson(remoteBundle)

        val staleManifest = SyncManifestPayload(libraryFlagsUpdatedAt = 1_000L)
        val result = CloudProfileSyncHelper.syncAllProfileData(
            context = context,
            backend = backend,
            knownManifest = staleManifest
        )

        val updated = dao.getBookBySha1(book.sha1)!!
        assertTrue(updated.isFavorite)
        assertTrue(updated.isWantToRead)
        assertTrue(result.libraryFlagsUpdatedAt >= 5_000L)
    }

    @Test
    fun cloudProfileSyncHelper_pullsAllNewerProfileFilesEvenWhenManifestTimestampsAreStale() = runBlocking {
        SyncSettingsManager.setSyncProfileAndTtsEnabled(context, true)
        SyncSettingsManager.setSyncReadingStatsEnabled(context, true)

        val dao = AppDatabase.getDatabase(context).bookDao()
        val book = BookEntity(
            sha1 = "stale-meta-book",
            title = "Старое название",
            author = "Автор",
            filePath = "/books/stale_meta.fb2"
        )
        dao.insertBook(book)

        // Seed local timestamps so knownManifest looks up-to-date for every profile file
        val baseTs = 1_000L
        SettingsManager.setFontSize(context, 18f)
        context.getSharedPreferences("reader_prefs", Context.MODE_PRIVATE)
            .edit()
            .putLong("sync_profile_modified_at", baseTs)
            .commit()
        TtsPronunciationManager.saveRules(
            context,
            emptyList(),
            notifySync = false
        )
        context.getSharedPreferences("tts_sync_meta", Context.MODE_PRIVATE)
            .edit()
            .putLong("tts_dict_last_modified", baseTs)
            .commit()
        context.getSharedPreferences("reading_stats_prefs", Context.MODE_PRIVATE)
            .edit()
            .putLong("stats_last_updated_at", baseTs)
            .commit()
        context.getSharedPreferences("book_metadata_sync_prefs", Context.MODE_PRIVATE)
            .edit()
            .putLong("meta_global_updated_at", baseTs)
            .commit()
        SyncOutboxManager.markProfileSynced(context, System.currentTimeMillis())
        SyncOutboxManager.markTtsDictionarySynced(context, System.currentTimeMillis())
        SyncOutboxManager.markReadingStatsSynced(context, System.currentTimeMillis())
        SyncOutboxManager.markBookMetadataSynced(context, System.currentTimeMillis())
        SyncOutboxManager.markLibraryFlagsSynced(context, System.currentTimeMillis())

        val remoteTs = System.currentTimeMillis() + 120_000L
        val backend = FakeSyncBackend(configured = true, networkAvailable = true)

        val profileAdapter = YandexDiskManager.moshi.adapter(ProfileSettingsSyncPayload::class.java)
        backend.remoteFiles["/NightReadSync/Profile/reader_settings.json"] = profileAdapter.toJson(
            SettingsManager.exportProfileSyncPayload(context).copy(
                updatedAt = remoteTs,
                fontSize = 25f
            )
        )

        val ttsAdapter = YandexDiskManager.moshi.adapter(SyncTtsDictionaryBundlePayload::class.java)
        backend.remoteFiles["/NightReadSync/Profile/tts_dictionary.json"] = ttsAdapter.toJson(
            SyncTtsDictionaryBundlePayload(
                version = 1,
                lastUpdated = remoteTs,
                rules = listOf(
                    TtsRuleSyncPayload(
                        id = "rule-stale",
                        pattern = "и т.д.",
                        replacement = "и так далее",
                        updatedAt = remoteTs
                    )
                )
            )
        )

        val statsAdapter = YandexDiskManager.moshi.adapter(SyncReadingStatsPayload::class.java)
        backend.remoteFiles["/NightReadSync/Profile/reading_stats.json"] = statsAdapter.toJson(
            SyncReadingStatsPayload(
                version = 1,
                lastUpdated = remoteTs,
                dailyGoalMinutes = 55,
                dailyGoalUpdatedAt = remoteTs
            )
        )

        val metaAdapter = YandexDiskManager.moshi.adapter(SyncBookMetadataBundlePayload::class.java)
        backend.remoteFiles["/NightReadSync/Profile/book_metadata.json"] = metaAdapter.toJson(
            SyncBookMetadataBundlePayload(
                version = 1,
                lastUpdated = remoteTs,
                items = listOf(
                    BookMetadataOverrideSyncPayload(
                        syncKey = SyncKeyHelper.getSyncKey("stale_meta.fb2", book.sha1),
                        sha1 = book.sha1,
                        matchTitle = book.title,
                        matchAuthor = book.author,
                        title = "Новое название из облака",
                        metaUpdatedAt = remoteTs
                    )
                )
            )
        )

        val staleManifest = SyncManifestPayload(
            profileUpdatedAt = baseTs,
            ttsDictionaryUpdatedAt = baseTs,
            readingStatsUpdatedAt = baseTs,
            bookMetadataUpdatedAt = baseTs,
            libraryFlagsUpdatedAt = baseTs
        )
        val result = CloudProfileSyncHelper.syncAllProfileData(
            context = context,
            backend = backend,
            knownManifest = staleManifest
        )

        assertEquals(25f, SettingsManager.getFontSize(context), 0.01f)
        assertTrue(TtsPronunciationManager.getRules(context).any { it.id == "rule-stale" })
        assertEquals(55, ReadingStatsManager.exportSyncPayload(context).dailyGoalMinutes)
        assertEquals("Новое название из облака", dao.getBookBySha1(book.sha1)!!.title)
        assertTrue(result.profileUpdatedAt >= remoteTs)
        assertTrue(result.ttsDictionaryUpdatedAt >= remoteTs)
        assertTrue(result.readingStatsUpdatedAt >= remoteTs)
        assertTrue(result.bookMetadataUpdatedAt >= remoteTs)
    }

    @Test
    fun cloudProfileSyncHelper_syncDirtyProfileItemsDetailed_respectsClearDirtyFlags() = runBlocking {
        val dao = AppDatabase.getDatabase(context).bookDao()
        val book = BookEntity(
            sha1 = "multi-provider-flag",
            title = "Книга для двух провайдеров",
            filePath = "/books/mp.fb2",
            isFavorite = true
        )
        dao.insertBook(book)
        LibraryFlagsSyncStore.recordFlagChange(context, book.sha1, timestamp = 2_000L)
        assertTrue(SyncOutboxManager.isLibraryFlagsDirty(context))

        val onlineBackend = FakeSyncBackend(configured = true, networkAvailable = true)
        val onlineRes = CloudProfileSyncHelper.syncDirtyProfileItemsDetailed(
            context = context,
            backend = onlineBackend,
            forceFlags = true,
            clearDirtyFlags = false
        )
        assertTrue(onlineRes.flagsOk)
        assertTrue(onlineRes.anySucceeded)
        assertTrue(onlineBackend.remoteFiles.containsKey("/NightReadSync/Profile/library_flags.json"))
        // Must remain dirty until caller confirms all configured providers succeeded
        assertTrue(SyncOutboxManager.isLibraryFlagsDirty(context))

        val offlineBackend = FakeSyncBackend(configured = true, networkAvailable = false)
        val offlineRes = CloudProfileSyncHelper.syncDirtyProfileItemsDetailed(
            context = context,
            backend = offlineBackend,
            forceFlags = true,
            clearDirtyFlags = false
        )
        assertFalse(offlineRes.flagsOk)
        assertFalse(offlineRes.anySucceeded)
        assertTrue(SyncOutboxManager.isLibraryFlagsDirty(context))
    }

    @Test
    fun readingStatsManager_tracksSessionsAndMergesMonotonically() {
        // Under 10s ignored
        ReadingStatsManager.recordReadingSession(context, 5_000L)
        assertTrue(ReadingStatsManager.exportSyncPayload(context).daySeconds.isEmpty())

        ReadingStatsManager.setDailyGoalMinutes(context, 45)
        ReadingStatsManager.setYearlyGoalBooks(context, 20)
        ReadingStatsManager.recordReadingSession(context, 120_000L) // 120 sec today

        val localPayload = ReadingStatsManager.exportSyncPayload(context)
        assertEquals(45, localPayload.dailyGoalMinutes)
        assertEquals(20, localPayload.yearlyGoalBooks)
        assertEquals(1, localPayload.daySeconds.size)
        val todayKey = localPayload.daySeconds.keys.first()
        assertEquals(120, localPayload.daySeconds[todayKey])

        val futureGoalTs = System.currentTimeMillis() + 60_000L
        val remote = SyncReadingStatsPayload(
            version = 1,
            lastUpdated = futureGoalTs,
            dailyGoalMinutes = 60,
            dailyGoalUpdatedAt = futureGoalTs,
            yearlyGoalBooks = 10,
            yearlyGoalUpdatedAt = 1L, // older than local -> must NOT overwrite local 20
            bestStreakDays = 7,
            activeDays = listOf("2025-01-01", todayKey),
            daySeconds = mapOf(
                todayKey to 50, // smaller than local 120 -> keep 120 & request upload
                "2025-01-01" to 300 // new day from cloud -> adopt locally
            )
        )

        val (localChanged, remoteNeedsUpload) = ReadingStatsManager.mergeRemotePayload(context, remote)
        assertTrue(localChanged)
        assertTrue(remoteNeedsUpload)

        val merged = ReadingStatsManager.exportSyncPayload(context)
        assertEquals(120, merged.daySeconds[todayKey])
        assertEquals(300, merged.daySeconds["2025-01-01"])
        assertEquals(60, merged.dailyGoalMinutes)
        assertEquals(20, merged.yearlyGoalBooks)
        assertEquals(7, merged.bestStreakDays)
    }

    @Test
    fun cloudProfileSyncHelper_skipsOfflineUploadsAndPullsViaFakeBackend() = runBlocking {
        SyncSettingsManager.setSyncProfileAndTtsEnabled(context, true)
        SyncSettingsManager.setSyncReadingStatsEnabled(context, true)

        // 1) Offline -> skips without touching backend
        val offlineBackend = FakeSyncBackend(configured = true, networkAvailable = false)
        ReadingStatsManager.setDailyGoalMinutes(context, 40)
        CloudProfileSyncHelper.syncAllProfileData(context, offlineBackend)
        assertTrue(offlineBackend.remoteFiles.isEmpty())

        // 2) Online -> pushes local profile, flags, TTS dict, and stats
        val onlineBackend = FakeSyncBackend(configured = true, networkAvailable = true)
        val dao = AppDatabase.getDatabase(context).bookDao()
        dao.insertBook(
            BookEntity(
                sha1 = "fav-book",
                title = "Избранная",
                filePath = "/books/fav.fb2",
                isFavorite = true
            )
        )
        LibraryFlagsSyncStore.recordFlagChange(context, "fav-book", timestamp = System.currentTimeMillis())
        TtsPronunciationManager.upsertRule(
            context,
            TtsPronunciationRule(id = "tts-1", pattern = "т.п.", replacement = "тому подобное")
        )
        SettingsManager.setFontSize(context, 21f)

        val resultTimestamps = CloudProfileSyncHelper.syncAllProfileData(context, onlineBackend)
        assertTrue(resultTimestamps.profileUpdatedAt > 0L)
        assertTrue(onlineBackend.remoteFiles.containsKey("/NightReadSync/Profile/reader_settings.json"))
        assertTrue(onlineBackend.remoteFiles.containsKey("/NightReadSync/Profile/library_flags.json"))
        assertTrue(onlineBackend.remoteFiles.containsKey("/NightReadSync/Profile/tts_dictionary.json"))
        assertTrue(onlineBackend.remoteFiles.containsKey("/NightReadSync/Profile/reading_stats.json"))
        assertFalse(SyncOutboxManager.isProfileDirty(context))
        assertFalse(SyncOutboxManager.isLibraryFlagsDirty(context))
        assertFalse(SyncOutboxManager.isTtsDictionaryDirty(context))
        assertFalse(SyncOutboxManager.isReadingStatsDirty(context))

        // 3) Simulate newer profile uploaded from another device -> syncDirtyProfileItems/syncAllProfileData pulls it
        val remoteAdapter = YandexDiskManager.moshi.adapter(ProfileSettingsSyncPayload::class.java)
        val newerTs = System.currentTimeMillis() + 120_000L
        val newerProfile = SettingsManager.exportProfileSyncPayload(context).copy(
            updatedAt = newerTs,
            fontSize = 26f,
            textAlignment = "left"
        )
        onlineBackend.remoteFiles["/NightReadSync/Profile/reader_settings.json"] = remoteAdapter.toJson(newerProfile)

        CloudProfileSyncHelper.syncAllProfileData(context, onlineBackend)
        assertEquals(26f, SettingsManager.getFontSize(context), 0.01f)
        assertEquals("left", SettingsManager.getTextAlignment(context))
    }

    @Test
    fun backupManager_and_noteManager_roundTripAndSoftDeleteWorkCorrectly() = runBlocking {
        val bookDao = AppDatabase.getDatabase(context).bookDao()
        val bookmarkDao = BookmarkDatabase.getDatabase(context).bookmarkDao()
        val noteManager = NoteManager(context)

        val sha1 = "backup-sha-1"
        bookDao.insertBook(
            BookEntity(
                sha1 = sha1,
                title = "Пикник на обочине",
                author = "Братья Стругацкие",
                currentProgressChar = 4200,
                currentPageIndex = 12,
                totalCharacters = 10_000,
                lastReadTime = 50_000L,
                isFavorite = true
            )
        )
        val noteId = noteManager.addNote(
            bookId = sha1,
            bookTitle = "Пикник на обочине",
            selectedText = "Счастье для всех, даром",
            noteText = "Финал романа",
            charOffset = 4100,
            anchorSnippet = "Счастье для всех"
        ).toInt()

        bookmarkDao.insertBookmark(
            BookmarkEntity(
                bookSha1 = sha1,
                bookTitle = "Пикник на обочине",
                charOffset = 2500,
                pageIndex = 7,
                snippet = "Зона",
                syncUuid = "bm-backup-1",
                updatedAt = 50_000L
            )
        )

        val backupJson = BackupManager.createBackupJson(context)
        val root = JSONObject(backupJson)
        assertEquals(2, root.getInt("version"))
        assertEquals(1, root.getJSONArray("books").length())
        assertEquals(1, root.getJSONArray("notes").length())
        assertEquals(1, root.getJSONArray("bookmarks").length())

        // Reset progress & wipe notes/bookmarks before restore
        bookDao.updateBook(
            bookDao.getBookBySha1(sha1)!!.copy(
                currentProgressChar = 0,
                currentPageIndex = 0,
                isFavorite = false
            )
        )
        AppDatabase.getDatabase(context).noteDao().deleteNoteById(noteId)
        bookmarkDao.deleteBookmarkAtOffset(sha1, 2500)

        val restored = BackupManager.restoreBackupFromJson(context, backupJson)
        assertEquals(1, restored.booksRestored)
        assertEquals(1, restored.notesRestored)
        assertEquals(1, restored.bookmarksRestored)

        val restoredBook = bookDao.getBookBySha1(sha1)!!
        assertEquals(4200, restoredBook.currentProgressChar)
        assertEquals(12, restoredBook.currentPageIndex)
        assertTrue(restoredBook.isFavorite)

        val restoredNotes = AppDatabase.getDatabase(context).noteDao().getAllNotesSync()
        assertEquals(1, restoredNotes.size)
        assertEquals("Финал романа", restoredNotes[0].noteText)

        // NoteManager update & soft-delete
        val restoredId = restoredNotes[0].id
        noteManager.updateNoteText(restoredId, "Обновленный комментарий")
        assertEquals("Обновленный комментарий", noteManager.getNoteById(restoredId)?.noteText)

        noteManager.deleteNote(restoredId)
        assertTrue(AppDatabase.getDatabase(context).noteDao().getAllNotesSync().isEmpty())
        val softDeleted = AppDatabase.getDatabase(context).noteDao().getNoteById(restoredId)
        assertNotNull(softDeleted)
        assertTrue(softDeleted!!.isDeleted)
        assertTrue(NoteManager.getDeletedKeys(context).isNotEmpty())
    }
}
