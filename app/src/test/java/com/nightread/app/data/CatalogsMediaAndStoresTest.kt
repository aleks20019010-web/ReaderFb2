package com.nightread.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.nightread.app.data.epub.EpubCoverExtractor
import com.nightread.app.data.opds.OpdsAcquisition
import com.nightread.app.data.opds.OpdsCatalog
import com.nightread.app.data.opds.OpdsCatalogStore
import com.nightread.app.data.opds.OpdsEntry
import com.nightread.app.data.opds.OpdsRepository
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class CatalogsMediaAndStoresTest {

    private lateinit var context: Context
    private val tempFiles = mutableListOf<File>()
    private var server: HttpServer? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("opds_catalogs_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("recommendation_signals_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        server?.stop(0)
        server = null
        tempFiles.forEach { it.deleteRecursively() }
        tempFiles.clear()
        File(context.filesDir, "covers/ut_epub_cover_sha1.jpg").delete()
        File(context.filesDir, "covers/ut_epub_cover_sha1.png").delete()
    }

    private fun createTempFile(name: String): File {
        val dir = File(context.cacheDir, "ut_catalogs_media").apply { mkdirs() }
        return File(dir, name).also { tempFiles.add(it) }
    }

    private fun createSamplePngBytes(width: Int = 180, height: Int = 260): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (y in 0 until height step 10) {
            for (x in 0 until width step 10) {
                bitmap.setPixel(x, y, Color.rgb((x * 3) % 255, (y * 5) % 255, (x + y) % 255))
            }
        }
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        bitmap.recycle()
        val raw = out.toByteArray()
        // Ensure payload exceeds EpubCoverExtractor's 200-byte minimum guard
        return if (raw.size > 220) raw else raw + ByteArray(256)
    }

    private fun createZipFile(name: String, entries: Map<String, ByteArray>): File {
        val file = createTempFile(name)
        ZipOutputStream(FileOutputStream(file)).use { zip ->
            for ((path, data) in entries) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return file
    }

    // -------------------------------------------------------------------------
    // OpdsCatalogStore
    // -------------------------------------------------------------------------

    @Test
    fun opdsCatalogStore_seedsDefaultsUpsertsNormalizesUrlDeletesAndResets() {
        val defaults = OpdsCatalogStore.getCatalogs(context)
        assertTrue(defaults.size >= 3)
        assertTrue(defaults.all { it.isBuiltIn })

        // Upsert adds new catalog with normalized https:// prefix at the front
        val afterAdd = OpdsCatalogStore.upsertCatalog(
            context = context,
            name = "  Мой каталог  ",
            url = "books.example.org/opds",
            username = " alice ",
            password = "secret"
        )
        val added = afterAdd.first()
        assertEquals("Мой каталог", added.name)
        assertEquals("https://books.example.org/opds", added.url)
        assertEquals("alice", added.username)
        assertEquals("secret", added.password)
        assertFalse(added.isBuiltIn)

        // Update existing catalog preserves id
        val afterUpdate = OpdsCatalogStore.upsertCatalog(
            context = context,
            id = added.id,
            name = "Обновлённый",
            url = "http://local.example/feed"
        )
        val updated = afterUpdate.first { it.id == added.id }
        assertEquals("Обновлённый", updated.name)
        assertEquals("http://local.example/feed", updated.url)

        // Delete removes catalog
        val afterDelete = OpdsCatalogStore.deleteCatalog(context, added.id)
        assertTrue(afterDelete.none { it.id == added.id })

        // Corrupt JSON falls back safely to defaults
        context.getSharedPreferences("opds_catalogs_prefs", Context.MODE_PRIVATE)
            .edit().putString("catalogs_json", "{broken").commit()
        assertEquals(defaults.size, OpdsCatalogStore.getCatalogs(context).size)

        // Reset restores defaults
        val reset = OpdsCatalogStore.resetDefaults(context)
        assertEquals(defaults.size, reset.size)
    }

    // -------------------------------------------------------------------------
    // OpdsRepository (local HttpServer, no real network)
    // -------------------------------------------------------------------------

    @Test
    fun opdsRepository_fetchesFeedResolvesOpenSearchHandlesAuthAndErrors(): Unit = runBlocking {
        val lastAuthHeader = AtomicReference<String?>(null)
        val lastSearchQuery = AtomicReference<String?>(null)

        val fb2Sample = """
            <?xml version="1.0" encoding="UTF-8"?>
            <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0">
              <description><title-info>
                <author><first-name>Антон</first-name><last-name>Чехов</last-name></author>
                <book-title>Каштанка OPDS</book-title>
              </title-info></description>
              <body><section><p>Текст рассказа из локального OPDS-сервера.</p></section></body>
            </FictionBook>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = http.address.port
        val baseUrl = "http://127.0.0.1:$port"

        http.createContext("/opds") { ex ->
            lastAuthHeader.set(ex.requestHeaders.getFirst("Authorization"))
            val body = """
                <?xml version="1.0" encoding="UTF-8"?>
                <feed xmlns="http://www.w3.org/2005/Atom">
                  <title>Локальный OPDS</title>
                  <link rel="search" type="application/opensearchdescription+xml" href="/opensearch.xml"/>
                  <entry>
                    <id>urn:book:1</id>
                    <title>Каштанка OPDS</title>
                    <author><name>Антон Чехов</name></author>
                    <summary>Классика</summary>
                    <link rel="http://opds-spec.org/acquisition" type="application/fb2+xml" href="/books/kashtanka.fb2"/>
                  </entry>
                </feed>
            """.trimIndent().toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/atom+xml; charset=utf-8")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        http.createContext("/opensearch.xml") { ex ->
            val xml = """
                <OpenSearchDescription xmlns="http://a9.com/-/spec/opensearch/1.1/">
                  <Url type="application/atom+xml" template="$baseUrl/search?q={searchTerms}"/>
                </OpenSearchDescription>
            """.trimIndent().toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/opensearchdescription+xml")
            ex.sendResponseHeaders(200, xml.size.toLong())
            ex.responseBody.use { it.write(xml) }
        }
        http.createContext("/search") { ex ->
            lastSearchQuery.set(ex.requestURI.rawQuery)
            val body = """<feed xmlns="http://www.w3.org/2005/Atom"><title>Поиск</title></feed>""".toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/atom+xml")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        http.createContext("/missing") { ex ->
            ex.sendResponseHeaders(404, 0)
            ex.responseBody.close()
        }
        http.createContext("/error500") { ex ->
            ex.sendResponseHeaders(500, 0)
            ex.responseBody.close()
        }
        http.createContext("/books/bad.bin") { ex ->
            val bad = "not a book file at all".toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/octet-stream")
            ex.sendResponseHeaders(200, bad.size.toLong())
            ex.responseBody.use { it.write(bad) }
        }
        http.createContext("/books/kashtanka.fb2") { ex ->
            ex.responseHeaders.add("Content-Type", "application/x-fictionbook+xml")
            ex.responseHeaders.add("Content-Disposition", "attachment; filename=\"kashtanka.fb2\"")
            ex.sendResponseHeaders(200, fb2Sample.size.toLong())
            ex.responseBody.use { it.write(fb2Sample) }
        }
        http.start()
        server = http

        val catalog = OpdsCatalog(
            id = "ut_local",
            name = "Local",
            url = "$baseUrl/opds",
            username = "reader",
            password = "pw"
        )

        val feed = OpdsRepository.fetchFeed(catalog, catalog.url)
        assertEquals("Локальный OPDS", feed.title)
        assertEquals(1, feed.entries.size)
        assertNotNull(lastAuthHeader.get())
        assertTrue(lastAuthHeader.get()!!.startsWith("Basic "))
        assertEquals("$baseUrl/search?q={searchTerms}", feed.searchTemplateUrl)

        val searchFeed = OpdsRepository.searchFeed(catalog, feed.searchTemplateUrl!!, "Война и мир")
        assertEquals("Поиск", searchFeed.title)
        assertNotNull(lastSearchQuery.get())
        assertTrue(lastSearchQuery.get()!!.startsWith("q="))

        // HTTP 404 throws IOException
        try {
            OpdsRepository.fetchFeed(catalog, "$baseUrl/missing")
            fail("Expected IOException for HTTP 404")
        } catch (_: IOException) {
            // expected
        }

        val entry = feed.entries.first()
        val fail500 = OpdsRepository.downloadAndImportBook(
            context = context,
            catalog = catalog,
            entry = entry,
            acquisition = OpdsAcquisition("$baseUrl/error500", "application/fb2+xml", "FB2", "fb2", "acquisition")
        )
        assertFalse(fail500.success)
        assertEquals("HTTP 500", fail500.message)

        val failBad = OpdsRepository.downloadAndImportBook(
            context = context,
            catalog = catalog,
            entry = entry,
            acquisition = OpdsAcquisition("$baseUrl/books/bad.bin", "application/octet-stream", "BIN", "bin", "acquisition")
        )
        assertFalse(failBad.success)

        // Note: cleanup downloaded book record after verifying import + duplicate detection
        val ok = OpdsRepository.downloadAndImportBook(
            context = context,
            catalog = catalog,
            entry = entry,
            acquisition = OpdsAcquisition("$baseUrl/books/kashtanka.fb2", "application/fb2+xml", "FB2", "fb2", "acquisition")
        )
        assertTrue("Expected OPDS import success, got: ${ok.message}", ok.success)
        assertNotNull(ok.book)
        assertFalse(ok.alreadyInLibrary)

        val dup = OpdsRepository.downloadAndImportBook(
            context = context,
            catalog = catalog,
            entry = entry,
            acquisition = OpdsAcquisition("$baseUrl/books/kashtanka.fb2", "application/fb2+xml", "FB2", "fb2", "acquisition")
        )
        assertTrue(dup.success)
        assertTrue(dup.alreadyInLibrary)

        // Cleanup inserted DB row & book file
        ok.book?.let { imported ->
            AppDatabase.getDatabase(context).bookDao().deleteBookBySha1(imported.sha1)
            imported.filePath?.let { File(it).delete() }
        }
    }

    // -------------------------------------------------------------------------
    // DictionaryDownloader (offline SQLite dictionary & heuristics)
    // -------------------------------------------------------------------------

    @Test
    fun dictionaryDownloader_seedsSqliteAndTranslatesWordsPhrasesAndIrregulars() = runTest {
        assertEquals(DictionaryDirection.EN_RU, DictionaryDownloader.detectDirection("NightRead"))
        assertEquals(DictionaryDirection.RU_EN, DictionaryDownloader.detectDirection("Книга"))
        assertEquals(DictionaryDirection.UNKNOWN, DictionaryDownloader.detectDirection("12345"))
        assertEquals("EN → RU", DictionaryDownloader.directionLabel(DictionaryDirection.EN_RU))
        assertEquals("RU → EN", DictionaryDownloader.directionLabel(DictionaryDirection.RU_EN))

        DictionaryDownloader.initDictionaryFromAssets(context)
        assertTrue(DictionaryDownloader.isDictionaryDownloaded(context))

        val enWord = DictionaryDownloader.lookupOffline(context, "«book»!")
        assertEquals("book", enWord.normalizedQuery)
        assertEquals("книга", enWord.translation)
        assertFalse(enWord.isPhrase)

        val irregular = DictionaryDownloader.lookupOffline(context, "went")
        assertEquals("go", irregular.matchedLemma)
        assertNotNull(irregular.translation)

        val ruWord = DictionaryDownloader.lookupOffline(context, "книга")
        assertEquals(DictionaryDirection.RU_EN, ruWord.direction)
        assertEquals("book", ruWord.translation)

        val idiom = DictionaryDownloader.lookupOffline(context, "of course")
        assertTrue(idiom.isPhrase)
        assertTrue(idiom.translation!!.contains("конечно"))

        val wordByWord = DictionaryDownloader.lookupOffline(context, "dark night sky")
        assertTrue(wordByWord.isPhrase)
        assertTrue(wordByWord.wordBreakdown.size >= 3)
        val summary = DictionaryDownloader.formatLookupSummary(wordByWord)
        assertTrue(summary.contains("Пословный перевод"))

        val missing = DictionaryDownloader.lookupOffline(context, "zxqwvbnm")
        assertNull(missing.translation)
        assertTrue(DictionaryDownloader.formatLookupSummary(missing).contains("не найдено"))

        val empty = DictionaryDownloader.lookupOffline(context, "...")
        assertEquals("", empty.normalizedQuery)
        assertNull(empty.translation)
    }

    // -------------------------------------------------------------------------
    // EpubIdentifierHelper & EpubCoverExtractor
    // -------------------------------------------------------------------------

    @Test
    fun epubIdentifierAndCoverExtractor_parseMetadataHandleZipSlipAndExtractCover() {
        val coverPng = createSamplePngBytes()
        val opfXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:identifier>urn:uuid:ut-12345</dc:identifier>
                <dc:title>Ночное &amp; чтение</dc:title>
                <dc:creator>Иван Петров</dc:creator>
                <dc:description>&lt;p&gt;Описание книги&lt;/p&gt;</dc:description>
              </metadata>
              <manifest>
                <item id="cover-page" href="text/cover.xhtml" media-type="application/xhtml+xml"/>
                <item id="cover-img" href="images/cover.png" media-type="image/png" properties="cover-image"/>
              </manifest>
            </package>
        """.trimIndent()
        val containerXml = """
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <rootfiles>
                <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
              </rootfiles>
            </container>
        """.trimIndent()
        val coverXhtml = """<html><body><img src="../images/cover.png"/></body></html>"""

        val epubFile = createZipFile(
            "sample.epub",
            mapOf(
                "mimetype" to "application/epub+zip".toByteArray(),
                "META-INF/container.xml" to containerXml.toByteArray(),
                "OEBPS/content.opf" to opfXml.toByteArray(),
                "OEBPS/text/cover.xhtml" to coverXhtml.toByteArray(),
                "OEBPS/images/cover.png" to coverPng
            )
        )

        assertTrue(EpubIdentifierHelper.isEpub(epubFile))
        val sha1 = EpubIdentifierHelper.computeFileSha1(epubFile)
        assertNotNull(sha1)
        assertEquals(40, sha1!!.length)

        val meta = EpubIdentifierHelper.getEpubMetadata(epubFile)
        assertNotNull(meta)
        assertEquals("urn:uuid:ut-12345", meta!!.identifier)
        assertEquals("Ночное & чтение", meta.title)
        assertEquals("Иван Петров", meta.author)
        assertEquals("oebps", meta.opfDir)
        assertEquals("oebps/images/cover.png", meta.coverPath)
        assertTrue(meta.description!!.contains("Описание книги"))

        // Cover extraction via HTML wrapper resolves to actual image
        val savedCover = EpubCoverExtractor.extractAndSaveEpubCover(
            file = epubFile,
            coverPath = "OEBPS/text/cover.xhtml",
            sha1 = "ut_epub_cover_sha1",
            context = context
        )
        assertNotNull(savedCover)
        assertTrue(File(savedCover!!).exists())

        // Zip slip protection inside unzip()
        val evilZip = createZipFile(
            "evil.zip",
            mapOf(
                "safe.txt" to "ok".toByteArray(),
                "../escaped.txt" to "bad".toByteArray()
            )
        )
        val targetDir = File(context.cacheDir, "ut_catalogs_media/unzip_target").apply { mkdirs() }
        EpubIdentifierHelper.unzip(evilZip, targetDir)
        assertTrue(File(targetDir, "safe.txt").exists())
        assertFalse(File(targetDir.parentFile, "escaped.txt").exists())
    }

    // -------------------------------------------------------------------------
    // RecommendationSignalStore & SeriesTrackingStore
    // -------------------------------------------------------------------------

    @Test
    fun recommendationSignalStore_accumulatesDurationAppliesStalePenaltyAndResetsOnOpen() {
        val sha = "rec_sha_1"
        val dayMs = TimeUnit.DAYS.toMillis(1)
        val baseMs = 1_700_000_000_000L

        // Sessions under 5s are ignored
        RecommendationSignalStore.recordBookReadingTime(context, sha, 3_000L)
        assertNull(RecommendationSignalStore.getSnapshot(context).durationSecBySha1[sha])

        RecommendationSignalStore.recordBookReadingTime(context, sha, 90_000L)
        assertEquals(90, RecommendationSignalStore.getSnapshot(context).durationSecBySha1[sha])

        // Expose across 3 distinct days (>4h apart)
        RecommendationSignalStore.recordTopExposures(context, listOf(sha), nowMs = baseMs)
        RecommendationSignalStore.recordTopExposures(context, listOf(sha), nowMs = baseMs + dayMs)
        RecommendationSignalStore.recordTopExposures(context, listOf(sha), nowMs = baseMs + 2 * dayMs)

        // Fewer than 3 other opens -> no penalty yet
        assertNull(RecommendationSignalStore.getSnapshot(context).stalePenaltyBySha1[sha])

        // 3 other opens trigger stale penalty
        RecommendationSignalStore.recordBookOpened(context, "other_1")
        RecommendationSignalStore.recordBookOpened(context, "other_2")
        RecommendationSignalStore.recordBookOpened(context, "other_3")
        val penalty = RecommendationSignalStore.getSnapshot(context).stalePenaltyBySha1[sha]
        assertNotNull(penalty)
        assertTrue(penalty!! >= 0.85f)

        // Opening target book resets its stale penalty
        RecommendationSignalStore.recordBookOpened(context, sha)
        assertNull(RecommendationSignalStore.getSnapshot(context).stalePenaltyBySha1[sha])
    }

    @Test
    fun seriesTrackingStore_computesNextExpectedVolumesAndSkipsCompletedSequences() {
        val books = listOf(
            BookEntity(
                sha1 = "d1",
                title = "Дюна",
                author = "Фрэнк Герберт",
                series = "Хроники Дюны",
                seriesIndex = 1,
                currentProgressChar = 1000,
                totalCharacters = 1000,
                lastReadTime = 5000L
            ),
            BookEntity(
                sha1 = "f1",
                title = "Основание",
                author = "Айзек Азимов",
                series = "Основание",
                seriesIndex = 1,
                currentProgressChar = 1000,
                totalCharacters = 1000,
                lastReadTime = 2000L
            ),
            BookEntity(
                sha1 = "f2",
                title = "Основание и Империя",
                author = "Айзек Азимов",
                series = "Основание",
                seriesIndex = 2,
                currentProgressChar = 100,
                totalCharacters = 1000,
                lastReadTime = 1000L
            )
        )

        val targets = SeriesTrackingStore.getActiveTrackingTargets(books)
        assertEquals(1, targets.size)
        assertEquals("Хроники Дюны", targets[0].seriesName)
        assertEquals(2, targets[0].nextExpectedIndex)
        assertEquals("Фрэнк Герберт", targets[0].authorHint)
    }
}
