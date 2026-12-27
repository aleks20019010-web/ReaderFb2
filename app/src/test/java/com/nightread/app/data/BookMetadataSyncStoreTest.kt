package com.nightread.app.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.ConcurrentHashMap

@RunWith(RobolectricTestRunner::class)
class BookMetadataSyncStoreTest {

    private lateinit var context: Context

    private class MemorySyncBackend(
        var syncFolder: String = "/NightReadSync"
    ) : SyncBackend {
        override val provider: SyncProvider = SyncProvider.YANDEX_DISK
        override val displayName: String = "MemoryCloud"

        val remoteTexts = ConcurrentHashMap<String, String>()
        val remoteBinaries = ConcurrentHashMap<String, ByteArray>()
        val createdDirs = LinkedHashSet<String>()

        override fun isConfigured(context: Context): Boolean = true
        override fun hasNetworkConnection(context: Context): Boolean = true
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

        override suspend fun downloadFile(context: Context, remotePath: String, destinationFile: File): Boolean {
            val bytes = remoteBinaries[normalizePath(remotePath)] ?: return false
            destinationFile.parentFile?.mkdirs()
            destinationFile.writeBytes(bytes)
            return true
        }

        override suspend fun uploadFile(
            context: Context,
            localFile: File,
            remotePath: String,
            onProgress: ((Long, Long) -> Unit)?
        ): Boolean {
            if (!localFile.exists()) return false
            val bytes = localFile.readBytes()
            remoteBinaries[normalizePath(remotePath)] = bytes
            onProgress?.invoke(bytes.size.toLong(), bytes.size.toLong())
            return true
        }

        override suspend fun deleteFile(context: Context, remotePath: String): Boolean {
            val key = normalizePath(remotePath)
            val removedText = remoteTexts.remove(key) != null
            val removedBin = remoteBinaries.remove(key) != null
            return removedText || removedBin
        }

        override suspend fun getFileMetadata(context: Context, remotePath: String): ResourceItem? {
            val key = normalizePath(remotePath)
            val binSize = remoteBinaries[key]?.size?.toLong()
            val textSize = remoteTexts[key]?.toByteArray()?.size?.toLong()
            val size = binSize ?: textSize ?: return null
            return ResourceItem(name = File(key).name, path = key, size = size)
        }

        override suspend fun downloadText(context: Context, remotePath: String): String? {
            return remoteTexts[normalizePath(remotePath)]
        }

        override suspend fun uploadJson(context: Context, remotePath: String, json: String): Boolean {
            remoteTexts[normalizePath(remotePath)] = json
            return true
        }

        override fun saveSyncTimestamp(context: Context) {}
        override fun getLastSyncTimestamp(context: Context): Long = 0L
    }

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        clearAllState()
    }

    @After
    fun tearDown() = runBlocking {
        clearAllState()
    }

    private suspend fun clearAllState() {
        SyncOutboxManager.clearAll(context)
        listOf(
            "book_metadata_sync_prefs",
            "library_flags_sync_prefs",
            "sync_outbox_prefs",
            "sync_settings_prefs",
            "reading_stats_prefs",
            "reader_prefs",
            "tts_sync_meta"
        ).forEach { name ->
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        }
        File(context.filesDir, "covers").deleteRecursively()
        AppDatabase.getDatabase(context).bookDao().deleteAllBooks()
    }

    private fun createCoverFile(name: String, content: ByteArray): File {
        val dir = File(context.filesDir, "covers").apply { mkdirs() }
        return File(dir, name).apply { writeBytes(content) }
    }

    @Test
    fun recordMetadataEdit_and_recordBatchTagsChanges_persistCoverHashAndDirtyState() {
        val coverBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 1, 2, 3, 4, 5)
        val coverFile = createCoverFile("sha-meta-1_custom_111.jpg", coverBytes)
        val book = BookEntity(
            sha1 = "sha-meta-1",
            title = "Новое название",
            author = "Исправленный автор",
            series = "Цикл Хроник",
            seriesIndex = 2,
            language = "ru",
            annotation = "Обновлённая аннотация",
            filePath = "/books/book1.fb2",
            coverPath = coverFile.absolutePath
        )

        BookMetadataSyncStore.recordMetadataEdit(
            context = context,
            book = book,
            coverAction = BookMetadataSyncStore.CoverAction.CUSTOM,
            timestamp = 10_000L
        )
        assertTrue(SyncOutboxManager.isBookMetadataDirty(context))
        assertEquals(10_000L, BookMetadataSyncStore.getBookMetaUpdatedAt(context, "sha-meta-1"))
        assertEquals(BookMetadataSyncStore.COVER_STATE_CUSTOM, BookMetadataSyncStore.getCoverState(context, "sha-meta-1"))
        val expectedHash = BookMetadataSyncStore.computeCoverSha1(coverFile)
        assertNotNull(expectedHash)
        assertEquals(expectedHash, BookMetadataSyncStore.getCoverHash(context, "sha-meta-1"))

        BookMetadataSyncStore.recordBatchTagsChanges(context, listOf("sha-meta-1", "sha-meta-2"), timestamp = 12_000L)
        assertEquals(12_000L, BookMetadataSyncStore.getBookTagsUpdatedAt(context, "sha-meta-1"))
        assertEquals(12_000L, BookMetadataSyncStore.getBookTagsUpdatedAt(context, "sha-meta-2"))
        assertEquals(12_000L, BookMetadataSyncStore.getLastUpdatedAt(context))

        // Clearing cover marks state as CLEARED and removes hash
        BookMetadataSyncStore.recordMetadataEdit(
            context = context,
            book = book.copy(coverPath = null),
            coverAction = BookMetadataSyncStore.CoverAction.CLEARED,
            timestamp = 15_000L
        )
        assertTrue(BookMetadataSyncStore.isCoverExplicitlyCleared(context, "sha-meta-1"))
        assertNull(BookMetadataSyncStore.getCoverHash(context, "sha-meta-1"))
    }

    @Test
    fun mergeRemoteBundle_handlesIndependentLwwClearedCoverAndFirstSyncShelfUnion() = runBlocking {
        val dao = AppDatabase.getDatabase(context).bookDao()
        val oldCover = createCoverFile("sha-lww-1.jpg", byteArrayOf(10, 20, 30, 40))

        val book1 = BookEntity(
            sha1 = "sha-lww-1",
            title = "Старое название",
            author = "Старый автор",
            filePath = "/books/lww1.fb2",
            coverPath = oldCover.absolutePath,
            tags = "Локальная полка" // pre-sync local shelf without tagsTs
        )
        val book2 = BookEntity(
            sha1 = "sha-lww-2",
            title = "Локально новее",
            author = "Автор 2",
            series = "Моя серия",
            seriesIndex = 3,
            filePath = "/books/lww2.fb2",
            tags = "Моя полка"
        )
        dao.insertBooks(listOf(book1, book2))
        BookMetadataSyncStore.recordMetadataEdit(context, book2, BookMetadataSyncStore.CoverAction.UNCHANGED, timestamp = 50_000L)
        BookMetadataSyncStore.recordTagsChange(context, "sha-lww-2", timestamp = 50_000L)

        val remote = SyncBookMetadataBundlePayload(
            version = 1,
            lastUpdated = 60_000L,
            items = listOf(
                BookMetadataOverrideSyncPayload(
                    syncKey = SyncKeyHelper.getSyncKey("lww1.fb2", "sha-lww-1"),
                    sha1 = "sha-lww-1",
                    matchTitle = "Старое название",
                    matchAuthor = "Старый автор",
                    title = "Новое облачное название",
                    author = "Новый автор",
                    series = "Новая серия",
                    seriesIndex = 4,
                    language = "en",
                    annotation = "Облачная аннотация",
                    coverState = BookMetadataSyncStore.COVER_STATE_CLEARED,
                    coverHash = null,
                    metaUpdatedAt = 40_000L,
                    tags = "Облачная полка",
                    tagsUpdatedAt = 40_000L
                ),
                BookMetadataOverrideSyncPayload(
                    syncKey = SyncKeyHelper.getSyncKey("lww2.fb2", "sha-lww-2"),
                    sha1 = "sha-lww-2",
                    matchTitle = "Локально новее",
                    matchAuthor = "Автор 2",
                    title = "Устаревшее облачное",
                    author = "Старый",
                    metaUpdatedAt = 10_000L, // older than local 50_000L
                    tags = "Старая полка",
                    tagsUpdatedAt = 10_000L
                )
            )
        )

        val result = BookMetadataSyncStore.mergeRemoteBundle(context, remote, dao)
        assertTrue(result.localChanged)
        assertTrue(result.remoteNeedsUpload) // book2 is newer locally + book1 union needs upload

        val updated1 = dao.getBookBySha1("sha-lww-1")!!
        assertEquals("Новое облачное название", updated1.title)
        assertEquals("Новый автор", updated1.author)
        assertEquals("Новая серия", updated1.series)
        assertEquals(4, updated1.seriesIndex)
        assertEquals("en", updated1.language)
        assertEquals("Облачная аннотация", updated1.annotation)
        assertNull(updated1.coverPath)
        assertFalse(oldCover.exists())
        assertTrue(BookMetadataSyncStore.isCoverExplicitlyCleared(context, "sha-lww-1"))
        // First sync kept both local & remote shelves
        val shelves1 = BookShelvesHelper.parseShelves(updated1.tags)
        assertEquals(listOf("Локальная полка", "Облачная полка"), shelves1)

        val updated2 = dao.getBookBySha1("sha-lww-2")!!
        assertEquals("Локально новее", updated2.title)
        assertEquals("Моя полка", updated2.tags)
    }

    @Test
    fun exportSyncBundle_preservesUnconsumedRemoteOverridesForBooksNotPresentLocally() = runBlocking {
        val dao = AppDatabase.getDatabase(context).bookDao()
        val localOnlyBook = BookEntity(
            sha1 = "sha-local-only",
            title = "Локальная книга",
            filePath = "/books/local.fb2",
            tags = "Избранные с полки"
        )
        dao.insertBook(localOnlyBook)
        BookMetadataSyncStore.recordTagsChange(context, "sha-local-only", timestamp = 10_000L)

        // Cloud also knows about sha-other-device which this device doesn't have locally
        val remoteBundle = SyncBookMetadataBundlePayload(
            version = 1,
            lastUpdated = 30_000L,
            items = listOf(
                BookMetadataOverrideSyncPayload(
                    syncKey = "other_device_book.fb2",
                    sha1 = "sha-other-device",
                    matchTitle = "Книга с другого устройства",
                    title = "Отредактированная на планшете",
                    metaUpdatedAt = 30_000L,
                    tags = "С планшета",
                    tagsUpdatedAt = 30_000L
                )
            )
        )
        BookMetadataSyncStore.mergeRemoteBundle(context, remoteBundle, dao)

        val exported = BookMetadataSyncStore.exportSyncBundle(context, dao.getAllBooksSync())
        assertEquals(2, exported.items.size)
        val preserved = exported.items.firstOrNull { it.sha1 == "sha-other-device" }
        assertNotNull(preserved)
        assertEquals("Отредактированная на планшете", preserved!!.title)
        assertEquals("С планшета", preserved.tags)
    }

    @Test
    fun cloudProfileSyncHelper_uploadsAndRestoresMetadataShelvesCustomCoverAndDeferredBook() = runBlocking {
        val dao = AppDatabase.getDatabase(context).bookDao()
        val backend = MemorySyncBackend()

        // Device A edits a book + attaches a custom cover + assigns shelves
        val customBytes = ByteArray(128) { (it * 7 + 3).toByte() }
        val customCoverFile = createCoverFile("sha-sync-1_custom_aabb.jpg", customBytes)
        val expectedHash = BookMetadataSyncStore.computeCoverSha1(customCoverFile)!!

        val editedBook = BookEntity(
            sha1 = "sha-sync-1",
            title = "Авторское издание",
            author = "Писатель А",
            series = "Сага",
            seriesIndex = 1,
            language = "ru",
            annotation = "Специальная аннотация",
            filePath = "/books/saga1.fb2",
            coverPath = customCoverFile.absolutePath,
            tags = "На вечер, Любимое"
        )
        dao.insertBook(editedBook)
        BookMetadataSyncStore.recordMetadataEdit(context, editedBook, BookMetadataSyncStore.CoverAction.CUSTOM, timestamp = 100_000L)
        BookMetadataSyncStore.recordTagsChange(context, editedBook.sha1, timestamp = 100_000L)

        // Also seed an override for a book that Device B will download *after* profile sync
        val deferredHashBytes = ByteArray(64) { (it + 42).toByte() }
        val deferredHash = java.security.MessageDigest.getInstance("SHA-1")
            .digest(deferredHashBytes).joinToString("") { "%02x".format(it) }
        backend.remoteBinaries["/NightReadSync/Profile/covers/$deferredHash.jpg"] = deferredHashBytes

        val ts = CloudProfileSyncHelper.syncAllProfileData(context, backend)
        assertTrue(ts.bookMetadataUpdatedAt >= 100_000L)
        assertTrue(backend.remoteTexts.containsKey("/NightReadSync/Profile/book_metadata.json"))
        assertTrue(backend.remoteBinaries.containsKey("/NightReadSync/Profile/covers/$expectedHash.jpg"))
        assertFalse(SyncOutboxManager.isBookMetadataDirty(context))

        // Inject deferred book override into cloud JSON (simulating another book on Device A)
        val adapter = YandexDiskManager.moshi.adapter(SyncBookMetadataBundlePayload::class.java)
        val uploadedBundle = adapter.fromJson(backend.remoteTexts["/NightReadSync/Profile/book_metadata.json"]!!)!!
        val enrichedBundle = uploadedBundle.copy(
            lastUpdated = 120_000L,
            items = uploadedBundle.items + BookMetadataOverrideSyncPayload(
                syncKey = SyncKeyHelper.getSyncKey("deferred.fb2", "sha-deferred"),
                sha1 = "sha-deferred",
                matchTitle = "Скачанная позже",
                title = "Скачанная позже (исправлено)",
                author = "Новый Автор",
                series = "Трилогия",
                seriesIndex = 2,
                coverState = BookMetadataSyncStore.COVER_STATE_CUSTOM,
                coverHash = deferredHash,
                metaUpdatedAt = 120_000L,
                tags = "В дорогу",
                tagsUpdatedAt = 120_000L
            )
        )
        backend.remoteTexts["/NightReadSync/Profile/book_metadata.json"] = adapter.toJson(enrichedBundle)

        // Simulate clean Device B
        clearAllState()
        val uneditedLocalCopy = BookEntity(
            sha1 = "sha-sync-1",
            title = "Сырое имя из файла",
            author = "Неизвестен",
            filePath = "/books/saga1.fb2"
        )
        dao.insertBook(uneditedLocalCopy)

        CloudProfileSyncHelper.syncAllProfileData(context, backend)

        val syncedBook = dao.getBookBySha1("sha-sync-1")!!
        assertEquals("Авторское издание", syncedBook.title)
        assertEquals("Писатель А", syncedBook.author)
        assertEquals("Сага", syncedBook.series)
        assertEquals(1, syncedBook.seriesIndex)
        assertEquals("Специальная аннотация", syncedBook.annotation)
        assertEquals("На вечер, Любимое", syncedBook.tags)
        assertNotNull(syncedBook.coverPath)
        val restoredCoverFile = File(syncedBook.coverPath!!)
        assertTrue(restoredCoverFile.exists())
        assertEquals(expectedHash, BookMetadataSyncStore.computeCoverSha1(restoredCoverFile))

        // Now simulate Stage 5 downloading sha-deferred *after* profile sync
        val parsedDownloaded = BookEntity(
            sha1 = "sha-deferred",
            title = "Сырое название",
            author = "Старый",
            filePath = "/books/deferred.fb2"
        )
        dao.insertBook(parsedDownloaded)
        val appliedDeferred = BookMetadataSyncStore.applyCachedOverrideOnBookReady(
            context = context,
            book = parsedDownloaded,
            backend = backend,
            profileFolder = "/NightReadSync/Profile",
            bookDao = dao
        )
        assertEquals("Скачанная позже (исправлено)", appliedDeferred.title)
        assertEquals("Новый Автор", appliedDeferred.author)
        assertEquals("Трилогия", appliedDeferred.series)
        assertEquals(2, appliedDeferred.seriesIndex)
        assertEquals("В дорогу", appliedDeferred.tags)
        assertNotNull(appliedDeferred.coverPath)
        assertTrue(File(appliedDeferred.coverPath!!).exists())
        assertEquals(deferredHash, BookMetadataSyncStore.computeCoverSha1(File(appliedDeferred.coverPath!!)))
    }
}
