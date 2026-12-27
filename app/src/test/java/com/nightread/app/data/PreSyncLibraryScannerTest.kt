package com.nightread.app.data

import android.content.Context
import android.os.Environment
import androidx.test.core.app.ApplicationProvider
import com.nightread.app.scanner.ScannerPreferences
import kotlinx.coroutines.runBlocking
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
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
class PreSyncLibraryScannerTest {

    private lateinit var context: Context
    private val createdExternalDirs = mutableListOf<File>()

    private class FakePreSyncBackend(
        private val syncFolder: String = "/NightReadSync"
    ) : SyncBackend {
        override val provider: SyncProvider = SyncProvider.YANDEX_DISK
        override val displayName: String = "FakeCloud"

        val remoteTexts = ConcurrentHashMap<String, String>()
        val remoteBinaryBooks = ConcurrentHashMap<String, ByteArray>()
        val stage5OrShaDownloads = CopyOnWriteArrayList<String>()
        var lastSyncTs: Long = 0L

        override fun isConfigured(context: Context): Boolean = true
        override fun hasNetworkConnection(context: Context): Boolean = true
        override fun normalizePath(path: String): String {
            val cleaned = path.trim().replace("//", "/")
            return if (cleaned.startsWith("/")) cleaned else "/$cleaned"
        }

        override fun cachePathKey(remotePath: String): String = normalizePath(remotePath)
        override fun getSyncFolder(context: Context): String = syncFolder
        override fun setSyncFolder(context: Context, folder: String) {}
        override suspend fun resolveSyncFolder(context: Context): String = normalizePath(syncFolder)
        override suspend fun ensureDirectory(context: Context, path: String): Boolean = true

        override suspend fun listFiles(context: Context, folderPath: String): List<ResourceItem> {
            val normFolder = normalizePath(folderPath)
            if (normFolder != normalizePath(syncFolder)) return emptyList()
            return remoteBinaryBooks.entries.map { (path, bytes) ->
                ResourceItem(
                    name = File(path).name,
                    type = "file",
                    path = path,
                    size = bytes.size.toLong(),
                    modified = "2026-12-27T00:00:00Z"
                )
            }
        }

        override suspend fun listFolders(context: Context, folderPath: String, throwOnError: Boolean): List<ResourceItem> = emptyList()

        override suspend fun downloadFile(context: Context, remotePath: String, destinationFile: File): Boolean {
            val norm = normalizePath(remotePath)
            stage5OrShaDownloads.add(norm)
            val bytes = remoteBinaryBooks[norm] ?: return false
            destinationFile.parentFile?.mkdirs()
            destinationFile.writeBytes(bytes)
            return true
        }

        override suspend fun uploadFile(
            context: Context,
            localFile: File,
            remotePath: String,
            onProgress: ((Long, Long) -> Unit)?
        ): Boolean = false

        override suspend fun deleteFile(context: Context, remotePath: String): Boolean =
            remoteTexts.remove(normalizePath(remotePath)) != null

        override suspend fun getFileMetadata(context: Context, remotePath: String): ResourceItem? = null

        override suspend fun downloadText(context: Context, remotePath: String): String? =
            remoteTexts[normalizePath(remotePath)]

        override suspend fun uploadJson(context: Context, remotePath: String, json: String): Boolean {
            remoteTexts[normalizePath(remotePath)] = json
            return true
        }

        override fun saveSyncTimestamp(context: Context) {
            lastSyncTs = System.currentTimeMillis()
        }

        override fun getLastSyncTimestamp(context: Context): Long = lastSyncTs
    }

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        resetTestState()
    }

    @After
    fun tearDown() = runBlocking {
        resetTestState()
    }

    private suspend fun resetTestState() {
        SyncCancellationManager.reset()
        ScannerPreferences(context).clear()
        SyncOutboxManager.clearAll(context)
        listOf(
            "scanner_prefs",
            "sync_settings_prefs",
            "sync_outbox_prefs",
            "reader_prefs",
            "book_metadata_sync_prefs"
        ).forEach { name ->
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        }
        val db = AppDatabase.getDatabase(context)
        db.bookDao().deleteAllBooks()
        db.deletedBookDao().deleteAllDeletedBooks()
        db.bookDao().deleteAllScannedFiles()
        db.bookCacheDao().deleteAll()
        db.cloudFileDao().clearAll()
        createdExternalDirs.forEach { it.deleteRecursively() }
        createdExternalDirs.clear()
        File(Environment.getExternalStorageDirectory(), "Books").deleteRecursively()
    }

    private fun buildFb2Bytes(title: String, authorFirst: String, authorLast: String, bodyParagraph: String): ByteArray {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0">
              <description>
                <title-info>
                  <author>
                    <first-name>$authorFirst</first-name>
                    <last-name>$authorLast</last-name>
                  </author>
                  <book-title>$title</book-title>
                  <lang>ru</lang>
                </title-info>
              </description>
              <body>
                <section>
                  <title><p>Глава 1</p></title>
                  <p>$bodyParagraph</p>
                </section>
              </body>
            </FictionBook>
        """.trimIndent()
        return xml.toByteArray(Charsets.UTF_8)
    }

    @Test
    fun shouldRunFullInitialScan_handlesFreshInstallEmptyDbAndCooldownCorrectly() {
        // Fresh install (never scanned) -> must force full scan across all folders
        assertTrue(PreSyncLibraryScannerHelper.shouldRunFullInitialScan(lastScanTime = 0L, localBookCount = 0))
        assertTrue(PreSyncLibraryScannerHelper.shouldRunFullInitialScan(lastScanTime = 0L, localBookCount = 10))

        // Already scanned recently with 0 books (e.g. second provider right after first) -> avoid redundant full root walk
        assertFalse(
            PreSyncLibraryScannerHelper.shouldRunFullInitialScan(
                lastScanTime = 100_000L,
                localBookCount = 0,
                nowMs = 105_000L
            )
        )

        // Empty DB with old scan timestamp -> retry full scan
        assertTrue(
            PreSyncLibraryScannerHelper.shouldRunFullInitialScan(
                lastScanTime = 100_000L,
                localBookCount = 0,
                nowMs = 120_000L
            )
        )

        // Already scanned & DB populated -> only incremental scan needed
        assertFalse(
            PreSyncLibraryScannerHelper.shouldRunFullInitialScan(
                lastScanTime = 100_000L,
                localBookCount = 5,
                nowMs = 200_000L
            )
        )
    }

    @Test
    fun syncOrchestrator_scansScatteredFoldersBeforeComparingSoCleanReinstallDoesNotRedownloadExistingBooks() = runBlocking {
        val extRoot = Environment.getExternalStorageDirectory()
        val folderA = File(extRoot, "CustomFolderA/SciFi").apply { mkdirs() }
        val folderB = File(extRoot, "MyReading/Archive/Nested").apply { mkdirs() }
        createdExternalDirs.add(File(extRoot, "CustomFolderA"))
        createdExternalDirs.add(File(extRoot, "MyReading"))

        val bookOneBytes = buildFb2Bytes("Солярис", "Станислав", "Лем", "Океан Солярис жил собственной жизнью.")
        val bookTwoBytes = buildFb2Bytes("Трудно быть богом", "Аркадий", "Стругацкий", "Был дождь и грязь Арканара.")
        val cloudOnlyBytes = buildFb2Bytes("Облачная книга", "Иван", "Петров", "Этой книги ещё нет локально.")

        val localBookOne = File(folderA, "solaris.fb2").apply { writeBytes(bookOneBytes) }
        val localBookTwo = File(folderB, "god_hard.fb2").apply { writeBytes(bookTwoBytes) }

        val backend = FakePreSyncBackend()
        // Same filename as scattered localBookOne
        backend.remoteBinaryBooks["/NightReadSync/solaris.fb2"] = bookOneBytes
        // Different cloud filename, same content (SHA-1) as scattered localBookTwo
        backend.remoteBinaryBooks["/NightReadSync/renamed_on_cloud.fb2"] = bookTwoBytes
        // Book only in cloud -> genuinely needs downloading
        backend.remoteBinaryBooks["/NightReadSync/cloud_only_book.fb2"] = cloudOnlyBytes

        val bookOneSha1 = requireNotNull(Sha1Helper.computeSha1FromContent(localBookOne))
        val bookTwoSha1 = requireNotNull(Sha1Helper.computeSha1FromContent(localBookTwo))

        // Put cloud reading progress for bookOne in manifest so sync also restores progress after scanning
        val manifestAdapter = YandexDiskManager.moshi.adapter(SyncManifestPayload::class.java)
        val manifest = SyncManifestPayload(
            version = 1,
            lastUpdated = 50_000L,
            items = listOf(
                BookProgressPayload(
                    sha1 = bookOneSha1,
                    page = 4,
                    charOffset = 1234,
                    progress = 25,
                    lastReadTime = 50_000L,
                    totalChars = 5000,
                    title = "Солярис",
                    author = "Станислав Лем"
                )
            )
        )
        backend.remoteTexts["/NightReadSync/sync_index.json"] = manifestAdapter.toJson(manifest)

        val db = AppDatabase.getDatabase(context)
        assertEquals(0, db.bookDao().getBooksCount())
        assertEquals(0L, ScannerPreferences(context).getLastScanTime())

        // Progress-and-notes-only defaults to true in SyncSettingsManager; disable it to test full book sync
        SyncSettingsManager.setSyncProgressAndNotesOnly(context, false)

        val orchestrator = SyncOrchestrator(
            context = context,
            cloudService = CloudFileService(context),
            sha1Extractor = Sha1Extractor(),
            cacheManager = SyncCacheManager(db.cloudFileDao()),
            progressTracker = SyncProgressTracker(context, providerLabel = "FakeCloud", silent = true),
            backend = backend
        )

        val stats = orchestrator.syncInternal(finalizeUiState = false)

        // Pre-sync scan indexed both scattered books and saved scan timestamp
        val lastScanAfterSync = ScannerPreferences(context).getLastScanTime()
        assertTrue("Expected lastScanTime > 0 after pre-sync scan, was $lastScanAfterSync", lastScanAfterSync > 0L)

        // Only cloud_only_book.fb2 was downloaded as a library book (not solaris.fb2 or renamed_on_cloud.fb2)
        assertEquals(1, stats.downloadedCount)
        assertEquals(0, stats.uploadedCount)

        // solaris.fb2 was matched in localBooksMapByName and never even needed a Stage 2 temp download!
        assertFalse(
            "solaris.fb2 should have been matched by filename without Stage 2 temp download",
            backend.stage5OrShaDownloads.contains("/NightReadSync/solaris.fb2")
        )

        val booksAfterSync = db.bookDao().getAllBooksSync()
        assertEquals(3, booksAfterSync.size)

        val syncedOne = db.bookDao().getBookBySha1(bookOneSha1)
        assertNotNull("Expected solaris.fb2 ($bookOneSha1) to be indexed in DB", syncedOne)
        assertEquals(localBookOne.absolutePath, syncedOne!!.filePath)
        assertEquals(1234, syncedOne.currentProgressChar)
        assertEquals(4, syncedOne.currentPageIndex)

        val syncedTwo = db.bookDao().getBookBySha1(bookTwoSha1)
        assertNotNull("Expected god_hard.fb2 ($bookTwoSha1) to be indexed in DB", syncedTwo)
        assertEquals(localBookTwo.absolutePath, syncedTwo!!.filePath)

        // No duplicate files downloaded for scattered local books
        val defaultBooksDir = File(extRoot, "Books")
        assertFalse("solaris.fb2 must not be duplicated in Books dir", File(defaultBooksDir, "solaris.fb2").exists())
        assertFalse("renamed_on_cloud.fb2 must not be duplicated in Books dir", File(defaultBooksDir, "renamed_on_cloud.fb2").exists())
        assertTrue("cloud_only_book.fb2 must be downloaded to Books dir", File(defaultBooksDir, "cloud_only_book.fb2").exists())
    }
}
