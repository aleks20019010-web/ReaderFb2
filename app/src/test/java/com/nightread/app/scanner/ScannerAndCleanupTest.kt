package com.nightread.app.scanner

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.nightread.app.data.AppDatabase
import com.nightread.app.data.BookCache
import com.nightread.app.data.BookDeletionManager
import com.nightread.app.data.BookEntity
import com.nightread.app.data.CleanupManager
import com.nightread.app.data.DuplicateFile
import com.nightread.app.data.DuplicateGroup
import com.nightread.app.data.SettingsManager
import com.nightread.app.scanner.processors.BookCoverBackfillHelper
import com.nightread.app.scanner.processors.BookSource
import com.nightread.app.scanner.processors.Fb2Processor
import com.nightread.app.scanner.processors.Fb3Processor
import com.nightread.app.scanner.processors.ZipProcessor
import com.nightread.app.scanner.processors.computeBookSha1
import com.nightread.app.scanner.processors.generateFastHash
import com.nightread.app.scanner.processors.openBookInputStream
import com.nightread.app.scanner.processors.resolveBookPath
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
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class ScannerAndCleanupTest {

    private lateinit var context: Context
    private lateinit var tempDir: File

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(context.cacheDir, "scanner_cleanup_tests").apply {
            deleteRecursively()
            mkdirs()
        }
        clearDbState()
    }

    @After
    fun tearDown() = runBlocking {
        tempDir.deleteRecursively()
        File(context.filesDir, "covers").deleteRecursively()
        File(context.filesDir, "imported").deleteRecursively()
        clearDbState()
    }

    private suspend fun clearDbState() {
        val db = AppDatabase.getDatabase(context)
        db.bookDao().deleteAllBooks()
        db.deletedBookDao().deleteAllDeletedBooks()
        db.bookCacheDao().deleteAll()
        context.getSharedPreferences("reader_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun createZip(name: String, entries: Map<String, ByteArray>): File {
        val file = File(tempDir, name)
        ZipOutputStream(file.outputStream().buffered()).use { zos ->
            for ((entryName, bytes) in entries) {
                zos.putNextEntry(ZipEntry(entryName))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return file
    }

    @Test
    fun scannerHelpers_resolveStreamsPathsAndDeterministicHashes() = runBlocking {
        val sampleFile = File(tempDir, "sample.fb2").apply { writeText("Hello NightRead") }

        val viaRealPath = BookSource(
            uri = Uri.parse("content://authority/book/1"),
            name = "sample.fb2",
            size = sampleFile.length(),
            modified = 100L,
            realPath = sampleFile.absolutePath
        )
        openBookInputStream(viaRealPath, context).use { stream ->
            assertNotNull(stream)
            assertEquals("Hello NightRead", stream!!.bufferedReader().readText())
        }
        assertEquals(sampleFile.absolutePath, resolveBookPath(viaRealPath, context))

        val precomputed = viaRealPath.copy(precomputedSha1 = "precomputed-123")
        assertEquals("precomputed-123", computeBookSha1(precomputed, context))

        val missingSource = BookSource(
            uri = Uri.fromFile(File(tempDir, "missing.fb2")),
            name = "missing.fb2",
            size = 42L,
            modified = 999L
        )
        assertNull(openBookInputStream(missingSource, context))
        assertEquals(generateFastHash(missingSource), computeBookSha1(missingSource, context))
    }

    @Test
    fun bookProcessors_parseFb2Fb3FilterNonBookZipsAndExtractZipCovers() = runBlocking {
        val fb2Xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <FictionBook xmlns:l="http://www.w3.org/1999/xlink">
              <description>
                <title-info>
                  <author><first-name>Антон</first-name><last-name>Чехов</last-name></author>
                  <book-title>Вишнёвый сад</book-title>
                  <annotation><p>Пьеса в четырёх действиях.</p></annotation>
                  <coverpage><image l:href="#cover.jpg"/></coverpage>
                  <lang>ru</lang>
                </title-info>
              </description>
              <body><section><p>Действие первое.</p></section></body>
              <binary id="cover.jpg" content-type="image/jpeg">/9j/4AAQSkZJRgABAQEASABIAAD/2wBDAP//////////////////////////////////////////////////////////////////////////////////////wgALCAABAAEBAREA/8QAFBABAAAAAAAAAAAAAAAAAAAAAP/aAAgBAQABPxA=</binary>
            </FictionBook>
        """.trimIndent()

        val fb2File = File(tempDir, "cherry_orchard.fb2").apply { writeText(fb2Xml) }
        val fb2Entity = Fb2Processor().process(
            BookSource(
                uri = Uri.fromFile(fb2File),
                name = fb2File.name,
                size = fb2File.length(),
                modified = fb2File.lastModified(),
                realPath = fb2File.absolutePath
            ),
            context
        )
        assertNotNull(fb2Entity)
        assertEquals("Вишнёвый сад", fb2Entity!!.title)
        assertEquals("Антон Чехов", fb2Entity.author)

        // ZIP security/non-book filter: source code / txt archives must be rejected
        val codeZip = createZip("project.zip", mapOf("src/Main.kt" to "fun main() {}".toByteArray()))
        val txtZip = createZip("notes.zip", mapOf("readme.txt" to "just text".toByteArray()))
        assertFalse(ZipProcessor.hasSupportedBookInside(codeZip))
        assertFalse(ZipProcessor.hasSupportedBookInside(txtZip))
        assertNull(
            ZipProcessor().process(
                BookSource(Uri.fromFile(codeZip), codeZip.name, codeZip.length(), 1L, realPath = codeZip.absolutePath),
                context
            )
        )

        // ZIP with __MACOSX junk + valid FB2
        val bookZip = createZip(
            "orchard.fb2.zip",
            mapOf(
                "__MACOSX/._cherry_orchard.fb2" to "junk".toByteArray(),
                "cherry_orchard.fb2" to fb2Xml.toByteArray(Charsets.UTF_8)
            )
        )
        assertTrue(ZipProcessor.hasSupportedBookInside(bookZip))
        val zipEntity = ZipProcessor().process(
            BookSource(Uri.fromFile(bookZip), bookZip.name, bookZip.length(), 1L, realPath = bookZip.absolutePath),
            context
        )
        assertNotNull(zipEntity)
        assertEquals("Вишнёвый сад", zipEntity!!.title)
        assertEquals(bookZip.absolutePath, zipEntity.filePath)

        // FB3 processor
        val fb3Desc = "<fb3-description><title><main>Книга FB3</main></title><author><first-name>Иван</first-name><last-name>Иванов</last-name></author></fb3-description>"
        val fb3File = createZip("test.fb3", mapOf("fb3/description.xml" to fb3Desc.toByteArray(Charsets.UTF_8)))
        val fb3Entity = Fb3Processor().process(
            BookSource(Uri.fromFile(fb3File), fb3File.name, fb3File.length(), 1L, realPath = fb3File.absolutePath),
            context
        )
        assertNotNull(fb3Entity)
        assertEquals("Книга FB3", fb3Entity!!.title)
        assertEquals("Иван Иванов", fb3Entity.author)

        // Backfill cover extraction from zip
        val coverOut = BookCoverBackfillHelper.extractCoverForFile(bookZip, "sha-cover-test", context)
        assertNotNull(coverOut)
        assertTrue(File(coverOut!!).exists())
    }

    @Test
    fun cleanupManager_executeCleanupDeletesDuplicateFileMergesSurvivorAndClearsCache() = runBlocking {
        val db = AppDatabase.getDatabase(context)
        val bookDao = db.bookDao()

        val keepFile = File(tempDir, "keep_book.fb2").apply { writeText("content-keep-book-123456") }
        val dropFile = File(tempDir, "drop_book.fb2").apply { writeText("content-drop-book-123456") }

        val survivor = BookEntity(
            sha1 = "sha-keep",
            title = "Дюна",
            author = "Фрэнк Герберт",
            filePath = keepFile.absolutePath,
            fileSize = keepFile.length(),
            currentProgressChar = 5000,
            isFavorite = false
        )
        val duplicate = BookEntity(
            sha1 = "sha-drop",
            title = "Дюна",
            author = "Фрэнк Герберт",
            filePath = dropFile.absolutePath,
            fileSize = dropFile.length(),
            currentProgressChar = 100,
            isFavorite = true
        )
        bookDao.insertBooks(listOf(survivor, duplicate))
        db.bookCacheDao().insertAll(
            listOf(
                BookCache(
                    path = dropFile.absolutePath,
                    fingerprint = "fp-drop",
                    textHash = null,
                    author = "Фрэнк Герберт",
                    title = "Дюна",
                    fileSize = dropFile.length(),
                    lastScanned = 1_000L,
                    format = "fb2"
                )
            )
        )

        val group = DuplicateGroup(
            sha1 = "meta:1",
            title = "Дюна",
            author = "Фрэнк Герберт",
            files = listOf(
                DuplicateFile(keepFile.absolutePath, keepFile.length(), isRecommended = true, isSelected = false),
                DuplicateFile(dropFile.absolutePath, dropFile.length(), isRecommended = false, isSelected = true)
            )
        )

        val expectedFreedBytes = dropFile.length()
        val (deletedCount, freedBytes) = CleanupManager(context, bookDao).executeCleanup(
            filesToDelete = listOf(group.files[1]),
            groups = listOf(group)
        )

        assertEquals(1, deletedCount)
        assertEquals(expectedFreedBytes, freedBytes)
        assertFalse(dropFile.exists())
        assertTrue(keepFile.exists())

        assertNull(bookDao.getBookBySha1("sha-drop"))
        val updatedSurvivor = bookDao.getBookBySha1("sha-keep")
        assertNotNull(updatedSurvivor)
        assertTrue(updatedSurvivor!!.isFavorite)
        assertEquals(5000, updatedSurvivor.currentProgressChar)
        assertTrue(db.bookCacheDao().getAll().none { it.path == dropFile.absolutePath })
    }

    @Test
    fun bookDeletionManager_cleansDbCachesTombstonesAndProtectsSharedFiles() = runBlocking {
        assertEquals("/storage/emulated/0/Books/a.fb2", BookDeletionManager.normalizePath("file:///sdcard/Books/a.fb2"))

        val db = AppDatabase.getDatabase(context)
        val bookDao = db.bookDao()

        val exclusiveFile = File(tempDir, "exclusive.fb2").apply { writeText("exclusive book") }
        val sharedFile = File(tempDir, "shared.fb2").apply { writeText("shared book") }
        val cacheContentFile = File(context.cacheDir, "sha-del-1.content").apply { writeText("cached text") }
        val coverDir = File(context.filesDir, "covers").apply { mkdirs() }
        val coverFile = File(coverDir, "cover_sha-del-1.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }

        val book1 = BookEntity(
            sha1 = "sha-del-1",
            title = "Удаляемая",
            filePath = exclusiveFile.absolutePath,
            coverPath = coverFile.absolutePath
        )
        val book2 = BookEntity(
            sha1 = "sha-del-2",
            title = "Общий путь",
            filePath = sharedFile.absolutePath
        )
        val bookStillUsingShared = BookEntity(
            sha1 = "sha-other",
            title = "Другая книга на том же файле",
            filePath = sharedFile.absolutePath
        )
        bookDao.insertBooks(listOf(book1, book2, bookStillUsingShared))
        context.getSharedPreferences("reader_prefs", Context.MODE_PRIVATE).edit()
            .putString(SettingsManager.KEY_LAST_READ_BOOK_SHA1, "sha-del-1")
            .putInt("book_page_sha-del-1", 15)
            .commit()

        val result = BookDeletionManager.deleteBooks(
            context = context,
            books = listOf(book1, book2),
            deleteFromDevice = true,
            recordAsDeleted = true
        )

        assertEquals(2, result.deletedFromLibrary)
        assertEquals(1, result.deletedFiles) // exclusive deleted; shared protected!
        assertFalse(exclusiveFile.exists())
        assertTrue(sharedFile.exists())
        assertFalse(cacheContentFile.exists())
        assertFalse(coverFile.exists())

        assertNull(bookDao.getBookBySha1("sha-del-1"))
        assertNull(bookDao.getBookBySha1("sha-del-2"))
        assertNotNull(bookDao.getBookBySha1("sha-other"))

        val tombstones = db.deletedBookDao().getAllDeletedSha1s().toSet()
        assertTrue("sha-del-1" in tombstones)
        assertTrue("sha-del-2" in tombstones)

        val prefs = context.getSharedPreferences("reader_prefs", Context.MODE_PRIVATE)
        assertNull(prefs.getString(SettingsManager.KEY_LAST_READ_BOOK_SHA1, null))
        assertEquals(-1, prefs.getInt("book_page_sha-del-1", -1))
    }
}
