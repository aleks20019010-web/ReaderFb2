package com.nightread.app.data

import android.content.Context
import android.util.Base64
import android.view.View
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.test.core.app.ApplicationProvider
import com.nightread.app.ui.ThemeType
import com.nightread.app.ui.customlayout.ReaderChapter
import com.nightread.app.ui.reader.ReaderJumpBackPoint
import com.nightread.app.ui.reader.ReaderSessionState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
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
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class ReaderMediaAndPreloaderTest {

    private lateinit var context: Context
    private lateinit var tempDir: File

    // Minimal valid 1x1 PNG bytes
    private val samplePngBytes = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
        0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
        0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15, 0xC4.toByte(),
        0x89.toByte(), 0x00, 0x00, 0x00, 0x0A, 0x49, 0x44, 0x41,
        0x54, 0x78, 0x9C.toByte(), 0x63, 0x00, 0x01, 0x00, 0x00,
        0x05, 0x00, 0x01, 0x0D, 0x0A, 0x2D, 0xB4.toByte(), 0x00,
        0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44, 0xAE.toByte(),
        0x42, 0x60, 0x82.toByte()
    )

    private val sampleGifBytes = byteArrayOf(
        'G'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), '8'.code.toByte(),
        '9'.code.toByte(), 'a'.code.toByte(), 1, 0, 1, 0, 0, 0, 0
    )

    private val sampleJpgBytes = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(),
        0x00, 0x10, 'J'.code.toByte(), 'F'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte()
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(context.cacheDir, "reader_media_test_${System.nanoTime()}").apply { mkdirs() }
        ReaderDocumentCache.clear()
        SettingsManager.setReadingTheme(context, "sepia")
        SettingsManager.setReaderAutoThemeEnabled(context, false)
        SettingsManager.setFontFamily(context, "Default")
    }

    @After
    fun tearDown() {
        ReaderDocumentCache.clear()
        tempDir.deleteRecursively()
    }

    @Test
    fun bookMediaHelper_sanitizesMediaDirAndRoundTripsNotes() {
        val dir = BookMediaHelper.getMediaDir(context, "../unsafe:id/sha 1")
        assertTrue(dir.exists())
        assertFalse(dir.name.contains("/"))
        assertFalse(dir.name.contains(":"))

        val sha1 = "media_notes_sha1"
        val notes = mapOf(
            "n1" to "Первое примечание",
            "note2" to "Второе примечание",
            "fn3" to "Третье примечание"
        )
        BookMediaHelper.saveNotes(context, sha1, notes)
        val loaded = BookMediaHelper.loadNotes(context, sha1)
        assertEquals(notes, loaded)

        assertEquals("Первое примечание", BookMediaHelper.lookupNote(loaded, "n1"))
        assertEquals("Первое примечание", BookMediaHelper.lookupNote(loaded, "#N1"))
        assertEquals("Второе примечание", BookMediaHelper.lookupNote(loaded, "sec:note2"))
        assertEquals("Третье примечание", BookMediaHelper.lookupNote(loaded, "chapter/notes.xhtml#fn3"))
        assertNull(BookMediaHelper.lookupNote(loaded, "nonexistent"))
        assertNull(BookMediaHelper.lookupNote(loaded, "   "))

        BookMediaHelper.saveNotes(context, "empty_sha1", emptyMap())
        assertTrue(BookMediaHelper.loadNotes(context, "empty_sha1").isEmpty())
        BookMediaHelper.saveNotes(context, "   ", notes)
        assertTrue(BookMediaHelper.loadNotes(context, "missing_sha1").isEmpty())
    }

    @Test
    fun bookMediaHelper_collectsAndResolvesFb2ImagePlaceholders() {
        val content = "Intro [[NR_IMG:pic1.png]] middle [[NR_IMG:pic 2.jpg]] tail [[NR_IMG:missing.png]]"
        val ids = BookMediaHelper.collectFb2ImageIds(content)
        assertEquals(setOf("pic1.png", "pic 2.jpg", "missing.png"), ids)

        val resolved = BookMediaHelper.resolveFb2ImagePlaceholders(
            content,
            mapOf("pic1.png" to "file:///tmp/1.png", "pic 2.jpg" to "file:///tmp/2.jpg")
        )
        assertEquals(
            "Intro \n\n<img class=\"book-illustration\" src=\"file:///tmp/1.png\" alt=\"\" />\n\n middle \n\n<img class=\"book-illustration\" src=\"file:///tmp/2.jpg\" alt=\"\" />\n\n tail ",
            resolved
        )
    }

    @Test
    fun bookMediaHelper_extractsFb2ImagesFromStreamFileAndZipAndSavesRawBytes() {
        val mediaDir = File(tempDir, "media")
        val pngBase64 = Base64.encodeToString(samplePngBytes, Base64.NO_WRAP)
        val fb2Xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <FictionBook>
              <body><section><p>Text</p></section></body>
              <binary id="wanted.png" content-type="image/png">$pngBase64</binary>
              <binary id="ignored.png" content-type="image/png">$pngBase64</binary>
              <binary id="broken.png" content-type="image/png">!!!not_valid_base64!!!</binary>
            </FictionBook>
        """.trimIndent()

        val streamResult = BookMediaHelper.extractFb2ImagesFromStream(
            ByteArrayInputStream(fb2Xml.toByteArray(Charsets.UTF_8)),
            mediaDir,
            setOf("wanted.png", "broken.png")
        )
        assertTrue(streamResult.containsKey("wanted.png"))
        assertFalse(streamResult.containsKey("ignored.png"))
        assertTrue(streamResult["wanted.png"]!!.endsWith(".png"))
        val extractedFile = File(streamResult["wanted.png"]!!.removePrefix("file://"))
        assertTrue(extractedFile.exists() && extractedFile.length() == samplePngBytes.size.toLong())

        val fb2File = File(tempDir, "book.fb2").apply { writeText(fb2Xml, Charsets.UTF_8) }
        val fileResult = BookMediaHelper.extractFb2ImagesFromFile(fb2File, mediaDir, setOf("wanted.png"))
        assertTrue(fileResult.containsKey("wanted.png"))

        val zipFile = File(tempDir, "book.fb2.zip")
        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            zos.putNextEntry(ZipEntry("inside/book.fb2"))
            zos.write(fb2Xml.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        val zipResult = BookMediaHelper.extractFb2ImagesFromFile(zipFile, mediaDir, setOf("wanted.png"))
        assertTrue(zipResult.containsKey("wanted.png"))

        val missingResult = BookMediaHelper.extractFb2ImagesFromFile(File(tempDir, "missing.fb2"), mediaDir, setOf("wanted.png"))
        assertTrue(missingResult.isEmpty())

        assertTrue(BookMediaHelper.saveRawImageBytes(mediaDir, "k_png", samplePngBytes, "bin")!!.endsWith(".png"))
        assertTrue(BookMediaHelper.saveRawImageBytes(mediaDir, "k_gif", sampleGifBytes, "jpg")!!.endsWith(".gif"))
        assertTrue(BookMediaHelper.saveRawImageBytes(mediaDir, "k_jpg", sampleJpgBytes, "png")!!.endsWith(".jpg"))
        assertNull(BookMediaHelper.saveRawImageBytes(mediaDir, "empty", ByteArray(0)))
        assertNull(BookMediaHelper.saveRawImageBytes(mediaDir, "too_big", ByteArray(4 * 1024 * 1024 + 1)))
    }

    @Test
    fun bookPreloader_skipsInvalidAndPreloadsFb2WithNotesAndCleansLegacyCache() {
        BookPreloader.preload(context, "", "/some/path.fb2")
        BookPreloader.preload(context, "sha_empty_path", null)

        val shaCached = "sha_ram_cached"
        ReaderDocumentCache.putRawContent(shaCached, "cached text")
        BookPreloader.preload(context, shaCached, File(tempDir, "nope.fb2").absolutePath)
        ReaderDocumentCache.clear()

        val sha1 = "preload_fb2_${System.nanoTime()}"
        val fb2File = File(tempDir, "sample.fb2").apply {
            writeText(
                """
                <?xml version="1.0" encoding="utf-8"?>
                <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink">
                  <description>
                    <title-info>
                      <book-title>Тестовая книга предзагрузки</book-title>
                    </title-info>
                  </description>
                  <body>
                    <section>
                      <title><p>Глава 1</p></title>
                      <p>Основной текст книги со сноской<a l:href="#n1" type="note">[1]</a>.</p>
                    </section>
                  </body>
                  <body name="notes">
                    <section id="n1">
                      <p>Текст тестовой сноски.</p>
                    </section>
                  </body>
                </FictionBook>
                """.trimIndent(),
                Charsets.UTF_8
            )
        }

        val legacyFiles = BookHtmlCleaner.LEGACY_CACHE_SUFFIXES.map { suffix ->
            File(context.cacheDir, "$sha1$suffix").apply { writeText("old cache") }
        }
        val richFile = File(context.cacheDir, "$sha1${BookHtmlCleaner.RICH_CACHE_SUFFIX}")
        val notesFile = BookMediaHelper.getNotesCacheFile(context, sha1)

        try {
            BookPreloader.preload(context, sha1, fb2File.absolutePath)
            val deadline = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < deadline && !richFile.exists()) {
                Thread.sleep(50L)
            }
            assertTrue("Expected rich preload cache file to be created", richFile.exists())
            assertTrue(richFile.readText().contains("Основной текст книги"))
            legacyFiles.forEach { assertFalse("Legacy cache should be cleaned: ${it.name}", it.exists()) }
            assertTrue("Notes cache should be saved", notesFile.exists())
            val notes = BookMediaHelper.loadNotes(context, sha1)
            assertTrue(notes.values.any { it.contains("Текст тестовой сноски") })

            BookPreloader.preload(context, "sha_missing_file", File(tempDir, "nope.fb2").absolutePath)
            Thread.sleep(100L)
            assertFalse(File(context.cacheDir, "sha_missing_file${BookHtmlCleaner.RICH_CACHE_SUFFIX}").exists())
        } finally {
            richFile.delete()
            notesFile.delete()
            legacyFiles.forEach { it.delete() }
            BookMediaHelper.getMediaDir(context, sha1).deleteRecursively()
        }
    }

    @Test
    fun readerSessionState_mapsThemesFontsChaptersAndJumpSearchState() {
        val db = AppDatabase.getDatabase(context)
        val bookmarkDb = BookmarkDatabase.getDatabase(context)
        val state = ReaderSessionState(
            context = context,
            view = View(context),
            coroutineScope = TestScope(),
            sha1 = "session_state_sha1",
            bookTitle = "Тест",
            mainText = "A".repeat(1000),
            notesMap = emptyMap(),
            bookmarkRepo = BookmarkRepository(bookmarkDb.bookmarkDao()),
            noteManager = NoteManager(context),
            database = db,
            progressRepository = RoomReadingProgressRepository(db.bookDao())
        )

        state.isAutoThemeEnabled = false
        state.readingThemeStr = "day"
        assertEquals(ThemeType.DAY, state.themeType)
        assertNotNull(state.themeColors.first)

        state.readingThemeStr = "night"
        assertEquals(ThemeType.NIGHT, state.themeType)
        state.readingThemeStr = "sepia_contrast"
        assertEquals(ThemeType.SEPIA_CONTRAST, state.themeType)
        state.readingThemeStr = "contrast"
        assertEquals(ThemeType.HIGH_CONTRAST, state.themeType)
        state.readingThemeStr = "unknown_theme"
        assertEquals(ThemeType.SEPIA, state.themeType)

        state.fontFamilyStr = "Literata"
        assertEquals(FontFamily.Serif, state.mappedFontFamily)
        state.fontFamilyStr = "Roboto"
        assertEquals(FontFamily.SansSerif, state.mappedFontFamily)
        state.fontFamilyStr = "Monospace"
        assertEquals(FontFamily.Monospace, state.mappedFontFamily)
        state.fontFamilyStr = "Default"
        assertEquals(FontFamily.Default, state.mappedFontFamily)

        state.fontWeightInt = 1500
        assertEquals(FontWeight(900), state.mappedFontWeight)
        state.fontWeightInt = 10
        assertEquals(FontWeight(100), state.mappedFontWeight)

        state.chapters = listOf(
            ReaderChapter(0, "Глава 1", 0, 400),
            ReaderChapter(1, "Глава 2", 400, 1000)
        )
        state.savedTextOffset = 250
        assertEquals("Глава 1", state.currentChapter?.title)
        state.savedTextOffset = 600
        assertEquals("Глава 2", state.currentChapter?.title)

        state.isHideBars = false
        state.isDistractionFreeMode = false
        assertFalse(state.isFullScreenCleanMode)
        state.isHideBars = true
        assertTrue(state.isFullScreenCleanMode)

        state.totalWebViewPages = 1
        assertEquals("60%", state.makeJumpBackLabel(600, 0))
        state.totalWebViewPages = 10
        assertEquals("стр. 4", state.makeJumpBackLabel(600, 3))

        state.savedTextOffset = 600
        state.currentWebViewPage = 3
        state.jumpToOffset(900)
        assertEquals(900, state.pendingTargetOffset)
        assertEquals(600, state.jumpBackPoint?.offset)
        assertEquals(3, state.jumpBackPoint?.page)

        state.jumpBackToPoint(ReaderJumpBackPoint(offset = 120, page = 1, label = "стр. 2"))
        assertNull(state.jumpBackPoint)
        assertEquals(120, state.pendingTargetOffset)

        state.openSearch()
        assertTrue(state.isSearchMode)
        assertNotNull(state.searchOriginPoint)
        state.searchQuery = "текст"
        state.currentSearchIndex = 0
        state.clearSearch()
        assertEquals("", state.searchQuery)
        assertTrue(state.searchResults.isEmpty())
        assertEquals(-1, state.currentSearchIndex)
        state.savedTextOffset = 900
        state.closeSearch()
        assertFalse(state.isSearchMode)
        assertFalse(state.isHideBars)
        assertNotNull(state.jumpBackPoint)
    }
}
