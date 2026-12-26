package com.nightread.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.nightread.app.scanner.ScannerPreferences
import com.nightread.app.service.Fb2CoverExtractor
import com.nightread.app.service.NewCoverExtractor
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class CoversScannerAndDiscoveryTest {

    private lateinit var context: Context
    private lateinit var tempDir: File
    private lateinit var probeClient: OkHttpClient
    private val servers = mutableListOf<HttpServer>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(context.cacheDir, "covers_scanner_disc_${System.nanoTime()}").apply { mkdirs() }
        probeClient = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
        YandexDiskManager.clearToken(context)
        KaraDavManager.clearConfig(context)
    }

    @After
    fun tearDown() {
        servers.forEach { runCatching { it.stop(0) } }
        servers.clear()
        tempDir.deleteRecursively()
        YandexDiskManager.clearToken(context)
        KaraDavManager.clearConfig(context)
    }

    private fun startServer(setup: (HttpServer) -> Unit): HttpServer {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        setup(server)
        server.start()
        servers.add(server)
        return server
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
        return if (raw.size > 220) raw else raw + ByteArray(256)
    }

    // -------------------------------------------------------------------------
    // KaraDavDiscoveryHelper (WebDAV URL discovery & false-positive regression)
    // -------------------------------------------------------------------------

    @Test
    fun karaDavDiscovery_extractsMdnsPathAndBuildsDedupedSubpaths() {
        assertEquals("", KaraDavDiscoveryHelper.extractMdnsBasePath(null))
        assertEquals("", KaraDavDiscoveryHelper.extractMdnsBasePath(emptyMap()))
        assertEquals("", KaraDavDiscoveryHelper.extractMdnsBasePath(mapOf("path" to "/".toByteArray())))
        assertEquals("", KaraDavDiscoveryHelper.extractMdnsBasePath(mapOf("path" to "   ".toByteArray())))
        assertEquals(
            "/webdav/books",
            KaraDavDiscoveryHelper.extractMdnsBasePath(mapOf("PATH" to "webdav/books/".toByteArray()))
        )

        val defaultPaths = KaraDavDiscoveryHelper.buildCandidateSubpaths(null)
        assertEquals(listOf("", "/webdav", "/dav"), defaultPaths)

        val customPaths = KaraDavDiscoveryHelper.buildCandidateSubpaths("library/dav/")
        assertEquals(listOf("/library/dav", "", "/webdav", "/dav"), customPaths)

        val dedupedPaths = KaraDavDiscoveryHelper.buildCandidateSubpaths("/webdav/")
        assertEquals(listOf("/webdav", "", "/dav"), dedupedPaths)
    }

    @Test
    fun karaDavDiscovery_sortsConfirmedDavAndKaraDavAheadOfWeakFallback() {
        val weakMdns = DiscoveredWebDavServer(
            url = "http://192.168.1.2:8080",
            name = "Unknown",
            requiresAuth = true,
            isHttps = false,
            source = "mDNS",
            isConfirmedDav = false
        )
        val confirmedLan = DiscoveredWebDavServer(
            url = "http://192.168.1.3:5005/webdav",
            name = "NAS",
            requiresAuth = true,
            isHttps = false,
            source = "LAN",
            isConfirmedDav = true
        )
        val confirmedMdnsNoAuth = DiscoveredWebDavServer(
            url = "http://192.168.1.4:8080/dav",
            name = "Books",
            requiresAuth = false,
            isHttps = false,
            source = "mDNS",
            isConfirmedDav = true
        )
        val karaDav = DiscoveredWebDavServer(
            url = "http://192.168.1.5:8080/webdav",
            name = "KaraDAV Server",
            requiresAuth = true,
            isHttps = false,
            source = "LAN",
            isConfirmedDav = true
        )

        val sorted = KaraDavDiscoveryHelper.sortDiscoveredServers(
            listOf(weakMdns, confirmedLan, confirmedMdnsNoAuth, karaDav)
        )
        assertEquals(
            listOf(karaDav.url, confirmedMdnsNoAuth.url, confirmedLan.url, weakMdns.url),
            sorted.map { it.url }
        )
    }

    @Test
    fun karaDavDiscovery_prefersConfirmedWebDavSubpathOverRoot401() {
        val server = startServer { srv ->
            srv.createContext("/webdav/") { ex ->
                ex.responseHeaders.add("DAV", "1,2")
                if (ex.requestMethod == "PROPFIND") {
                    val body = "<multistatus/>".toByteArray(Charsets.UTF_8)
                    ex.sendResponseHeaders(207, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                } else {
                    ex.sendResponseHeaders(200, -1)
                    ex.close()
                }
            }
            srv.createContext("/") { ex ->
                ex.responseHeaders.add("WWW-Authenticate", "Basic realm=\"Admin\"")
                ex.sendResponseHeaders(401, -1)
                ex.close()
            }
        }
        val port = server.address.port

        val found = KaraDavDiscoveryHelper.verifyWebDavEndpoint(
            probeClient = probeClient,
            scheme = "http",
            host = "127.0.0.1",
            port = port,
            displayNameHint = "TestNAS",
            sourceLabel = "mDNS"
        )
        assertNotNull(found)
        assertEquals("http://127.0.0.1:$port/webdav", found!!.url)
        assertTrue(found.isConfirmedDav)
        assertFalse(found.requiresAuth)
    }

    @Test
    fun karaDavDiscovery_ignoresGenericNonDav401OnLanAndHonorsMdnsBasePath() {
        val plainAuthServer = startServer { srv ->
            srv.createContext("/") { ex ->
                ex.responseHeaders.add("Server", "CustomHttp/1.0")
                ex.responseHeaders.add("WWW-Authenticate", "Basic realm=\"RouterAdmin\"")
                ex.sendResponseHeaders(401, -1)
                ex.close()
            }
        }
        val lanResult = KaraDavDiscoveryHelper.verifyWebDavEndpoint(
            probeClient = probeClient,
            scheme = "http",
            host = "127.0.0.1",
            port = plainAuthServer.address.port,
            displayNameHint = null,
            sourceLabel = "LAN"
        )
        assertNull("Generic 401 without DAV headers must not match as WebDAV", lanResult)

        val mdnsFallback = KaraDavDiscoveryHelper.verifyWebDavEndpoint(
            probeClient = probeClient,
            scheme = "http",
            host = "127.0.0.1",
            port = plainAuthServer.address.port,
            displayNameHint = "MyBox",
            sourceLabel = "mDNS"
        )
        assertNotNull(mdnsFallback)
        assertFalse(mdnsFallback!!.isConfirmedDav)
        assertTrue(mdnsFallback.requiresAuth)

        val customPathServer = startServer { srv ->
            srv.createContext("/dav/books/") { ex ->
                ex.responseHeaders.add("Allow", "OPTIONS, GET, PROPFIND, MKCOL")
                ex.sendResponseHeaders(200, -1)
                ex.close()
            }
            srv.createContext("/") { ex ->
                ex.sendResponseHeaders(404, -1)
                ex.close()
            }
        }
        val mdnsPort = customPathServer.address.port
        val mdnsConfirmed = KaraDavDiscoveryHelper.verifyWebDavEndpoint(
            probeClient = probeClient,
            scheme = "http",
            host = "127.0.0.1",
            port = mdnsPort,
            displayNameHint = "LibraryDAV",
            sourceLabel = "mDNS",
            mdnsPath = "/dav/books"
        )
        assertNotNull(mdnsConfirmed)
        assertEquals("http://127.0.0.1:$mdnsPort/dav/books", mdnsConfirmed!!.url)
        assertTrue(mdnsConfirmed.isConfirmedDav)
    }

    // -------------------------------------------------------------------------
    // YandexSyncManager (local dir fallback, report model, unauthenticated guard)
    // -------------------------------------------------------------------------

    @Test
    fun yandexSyncManager_returnsWritableDirAndNullStatsWhenUnauthenticated(): Unit = runBlocking {
        val manager = YandexSyncManager(context)
        val dir = manager.getLocalBooksDirectory()
        assertNotNull(dir)
        assertTrue(dir.exists())

        // Robolectric ConnectivityManager may report offline or active; just verify no crash
        manager.hasInternetConnection()

        val statuses = mutableListOf<String>()
        val stats = manager.calculateSyncStats { statuses.add(it) }
        assertNull("Unauthenticated calculateSyncStats must return null", stats)

        val report = SyncReport(
            booksOnDisk = 5,
            booksLocal = 3,
            duplicatesCount = 2,
            toDownload = emptyList(),
            toUpload = emptyList(),
            stats = SyncStats(
                booksOnDisk = 5,
                booksLocal = 3,
                toDownload = emptyList(),
                toUpload = emptyList(),
                duplicates = 2,
                cloudProgressItems = emptyList()
            )
        )
        assertEquals(5, report.booksOnDisk)
        assertEquals(3, report.booksLocal)
        assertEquals(2, report.duplicatesCount)
    }

    // -------------------------------------------------------------------------
    // Fb2CoverExtractor & NewCoverExtractor
    // -------------------------------------------------------------------------

    @Test
    fun fb2CoverExtractor_extractsExactCoverFallbackIgnoresFontsAndHandlesMissing() {
        val pngBytes = createSamplePngBytes()
        val pngB64 = Base64.encodeToString(pngBytes, Base64.NO_WRAP)

        val fb2Exact = """
            <?xml version="1.0" encoding="utf-8"?>
            <FictionBook xmlns:l="http://www.w3.org/1999/xlink">
              <description><title-info>
                <book-title>Cover Test</book-title>
                <coverpage><image l:href="#cover.png"/></coverpage>
              </title-info></description>
              <body><section><p>Text &broken_entity; here</p></section></body>
              <binary id="font.ttf" content-type="application/x-font-ttf">$pngB64</binary>
              <binary id="cover.png" content-type="image/png">$pngB64</binary>
            </FictionBook>
        """.trimIndent()
        val fileExact = File(tempDir, "exact.fb2").apply { writeText(fb2Exact, Charsets.UTF_8) }
        val exactPath = Fb2CoverExtractor.extractFromFile(fileExact, "cov_exact", context)
        assertNotNull(exactPath)
        assertTrue(File(exactPath!!).exists())

        val fb2Fallback = """
            <?xml version="1.0" encoding="utf-8"?>
            <FictionBook>
              <description><title-info><book-title>No Coverpage</book-title></title-info></description>
              <binary id="broken.png" content-type="image/png">!!!bad!!!</binary>
              <binary id="front_jacket.png" content-type="image/png">$pngB64</binary>
            </FictionBook>
        """.trimIndent()
        val fallbackPath = Fb2CoverExtractor.extract(
            ByteArrayInputStream(fb2Fallback.toByteArray(Charsets.UTF_8)),
            "cov_fallback",
            context
        )
        assertNotNull(fallbackPath)
        assertTrue(File(fallbackPath!!).exists())

        val fb2Utf16 = ByteArrayOutputStream().apply {
            write(byteArrayOf(0xFF.toByte(), 0xFE.toByte()))
            write(fb2Exact.toByteArray(Charsets.UTF_16LE))
        }.toByteArray()
        val utf16Path = Fb2CoverExtractor.extract(ByteArrayInputStream(fb2Utf16), "cov_utf16", context)
        assertNotNull(utf16Path)

        assertNull(Fb2CoverExtractor.extractFromFile(File(tempDir, "missing.fb2"), "cov_miss", context))

        File(exactPath).delete()
        File(fallbackPath).delete()
        File(utf16Path!!).delete()
    }

    @Test
    fun newCoverExtractor_extractsSavesDecodesAndStripsBinarySections() {
        val pngBytes = createSamplePngBytes()
        val pngB64 = Base64.encodeToString(pngBytes, Base64.NO_WRAP)

        assertNull(NewCoverExtractor.saveCoverBytes(ByteArray(0), "empty_cov", context))
        assertNull(NewCoverExtractor.saveCoverBytes(pngBytes, "null_ctx", null))

        val savedPath = NewCoverExtractor.saveCoverBytes(pngBytes, "new_cov_raw", context)
        assertNotNull(savedPath)
        assertTrue(File(savedPath!!).exists())
        File(savedPath).delete()

        val decoded = NewCoverExtractor.decodeSampledBitmap(pngBytes, 120, 180)
        assertNotNull(decoded)
        decoded?.recycle()

        val fb2 = """
            <FictionBook xmlns:l="http://www.w3.org/1999/xlink">
              <description><title-info><coverpage><image l:href="#c1.png"/></coverpage></title-info></description>
              <body><p>Hello</p></body>
              <binary id="c1.png" content-type="image/png">$pngB64</binary>
            </FictionBook>
        """.trimIndent()
        val extracted = NewCoverExtractor.extractAndSaveCover(fb2, "new_cov_fb2", context)
        assertNotNull(extracted)
        File(extracted!!).delete()

        val stripped = NewCoverExtractor.stripBinarySections("<p>A</p><binary id=\"1\">DATA</binary><p>B</p><binary id=\"2\">UNCLOSED")
        assertEquals("<p>A</p><p>B</p>", stripped)
    }

    // -------------------------------------------------------------------------
    // ScannerPreferences
    // -------------------------------------------------------------------------

    @Test
    fun scannerPreferences_persistsMetadataCachesAndClearResetsState() {
        val prefs = ScannerPreferences(context)
        prefs.clear()

        assertEquals(0L, prefs.getLastScanTime())
        assertEquals(0, prefs.getLastScanCount())
        assertNull(prefs.getLibraryHash())
        assertEquals(0, prefs.getTotalBooks())
        assertEquals(0L, prefs.getLastScanDuration())
        assertEquals(0, prefs.getAutoSeriesBackfillVersion())
        assertTrue(prefs.isLibraryChanged("hash_1"))

        prefs.saveLastScanTime(123456L)
        prefs.saveLastScanCount(42)
        prefs.saveLibraryHash("hash_1")
        prefs.saveTotalBooks(100)
        prefs.saveLastScanDuration(890L)
        prefs.setAutoSeriesBackfillVersion(3)

        assertEquals(123456L, prefs.getLastScanTime())
        assertEquals(42, prefs.getLastScanCount())
        assertEquals("hash_1", prefs.getLibraryHash())
        assertEquals(100, prefs.getTotalBooks())
        assertEquals(890L, prefs.getLastScanDuration())
        assertEquals(3, prefs.getAutoSeriesBackfillVersion())
        assertFalse(prefs.isLibraryChanged("hash_1"))
        assertTrue(prefs.isLibraryChanged("hash_2"))

        prefs.markCheckedNoCover(listOf("s1", "s2"))
        assertTrue(prefs.getCheckedNoCoverSha1s().containsAll(listOf("s1", "s2")))

        prefs.saveNonBookZipCache(setOf("/tmp/a.zip", "/tmp/b.zip"))
        assertEquals(setOf("/tmp/a.zip", "/tmp/b.zip"), prefs.getNonBookZipCache())

        prefs.addDuplicateSkippedEntries(listOf("dup1", "dup2"))
        assertEquals(setOf("dup1", "dup2"), prefs.getDuplicateSkippedCache())
        prefs.clearDuplicateSkippedCache()
        assertTrue(prefs.getDuplicateSkippedCache().isEmpty())

        prefs.clear()
        assertEquals(0L, prefs.getLastScanTime())
        assertNull(prefs.getLibraryHash())
        assertTrue(prefs.getCheckedNoCoverSha1s().isEmpty())
        assertTrue(prefs.getNonBookZipCache().isEmpty())
    }
}
