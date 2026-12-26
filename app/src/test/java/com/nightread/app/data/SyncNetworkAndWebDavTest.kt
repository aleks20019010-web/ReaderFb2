package com.nightread.app.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.robolectric.RobolectricTestRunner
import retrofit2.HttpException
import retrofit2.Response
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.ProtocolException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLException

@RunWith(RobolectricTestRunner::class)
class SyncNetworkAndWebDavTest {

    private lateinit var context: Context
    private var server: HttpServer? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        SyncCancellationManager.reset()
        KaraDavManager.clearConfig(context)
        context.getSharedPreferences("bookmark_sync_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @After
    fun tearDown() {
        server?.stop(0)
        server = null
        SyncCancellationManager.reset()
        KaraDavManager.clearConfig(context)
    }

    private fun httpException(code: Int): HttpException {
        return HttpException(
            Response.error<String>(code, "err".toResponseBody("text/plain".toMediaType()))
        )
    }

    private fun startWebDavServer(handler: (HttpExchange) -> Unit): String {
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        srv.createContext("/") { exchange ->
            try {
                handler(exchange)
            } finally {
                exchange.close()
            }
        }
        srv.start()
        server = srv
        return "http://127.0.0.1:${srv.address.port}"
    }

    private fun respond(exchange: HttpExchange, status: Int, body: String = "", headers: Map<String, String> = emptyMap()) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        headers.forEach { (k, v) -> exchange.responseHeaders.set(k, v) }
        if (status == 204 || bytes.isEmpty()) {
            exchange.sendResponseHeaders(status, -1)
        } else {
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
    }

    @Test
    fun syncErrorHandler_classifiesAndFormatsDirectAndNestedErrors() {
        assertTrue(SyncErrorHandler.getUserFriendlyMessage(ConnectException("refused")).contains("подключиться"))
        assertTrue(SyncErrorHandler.getUserFriendlyMessage(SSLException("bad cert")).contains("SSL"))
        assertTrue(SyncErrorHandler.getUserFriendlyMessage(UnknownHostException("no host")).contains("не найден"))
        assertTrue(SyncErrorHandler.getUserFriendlyMessage(SocketTimeoutException("timeout")).contains("Время ожидания"))
        assertTrue(SyncErrorHandler.getUserFriendlyMessage(EOFException()).contains("разорвано"))
        assertTrue(SyncErrorHandler.getUserFriendlyMessage(ProtocolException("unexpected end of stream")).contains("unexpected end of stream"))
        assertTrue(SyncErrorHandler.getUserFriendlyMessage(httpException(401)).contains("401"))
        assertTrue(SyncErrorHandler.getUserFriendlyMessage(httpException(403)).contains("403"))
        assertTrue(SyncErrorHandler.getUserFriendlyMessage(httpException(404)).contains("404"))
        assertTrue(SyncErrorHandler.getUserFriendlyMessage(httpException(502)).contains("502"))

        // Nested cause unwrapping
        val wrappedTimeout = RuntimeException("wrapper", IOException("inner", SocketTimeoutException("read")))
        assertTrue(SyncErrorHandler.isTransientNetworkError(wrappedTimeout))
        assertTrue(SyncErrorHandler.getUserFriendlyMessage(wrappedTimeout).contains("Время ожидания"))

        // Transient vs fatal classification
        assertTrue(SyncErrorHandler.isTransientNetworkError(httpException(408)))
        assertTrue(SyncErrorHandler.isTransientNetworkError(httpException(429)))
        assertTrue(SyncErrorHandler.isTransientNetworkError(httpException(500)))
        assertTrue(SyncErrorHandler.isTransientNetworkError(httpException(503)))
        assertTrue(SyncErrorHandler.isTransientNetworkError(RuntimeException("unable to resolve host")))
        assertFalse(SyncErrorHandler.isTransientNetworkError(httpException(401)))
        assertFalse(SyncErrorHandler.isTransientNetworkError(httpException(404)))
        assertFalse(SyncErrorHandler.isTransientNetworkError(SSLException("cert invalid")))
        assertEquals("Ошибка синхронизации", SyncErrorHandler.getUserFriendlyMessage(RuntimeException()))
    }

    @Test
    fun syncCancellationManager_cancelsActiveAndLateRegisteredCalls() {
        val activeCall: Call = mock()
        val lateCall: Call = mock()

        SyncCancellationManager.registerCall(activeCall)
        assertFalse(SyncCancellationManager.isCancelled())

        SyncCancellationManager.setCancelled(true)
        assertTrue(SyncCancellationManager.isCancelled())
        verify(activeCall).cancel()

        // Any call registered while already cancelled must be cancelled immediately
        SyncCancellationManager.registerCall(lateCall)
        verify(lateCall).cancel()

        // Reset clears flag for next run
        SyncCancellationManager.reset()
        assertFalse(SyncCancellationManager.isCancelled())

        // OkHttp EventListener registers and cancels real call cleanly
        val listenerFactory = SyncCancellationManager.newOkHttpEventListenerFactory()
        val client = OkHttpClient.Builder().eventListenerFactory(listenerFactory).build()
        val req = Request.Builder().url("http://127.0.0.1:1/").build()
        val call = client.newCall(req)
        val listener = listenerFactory.create(call)
        listener.callStart(call)
        listener.callEnd(call)
        assertFalse(call.isCanceled())
    }

    @Test
    fun bookmarkSyncManager_buildsKeysLegacyUuidsAndPersistsTombstones() {
        val key1 = BookmarkSyncManager.buildSyncKey("  Война и Мир ", 1234, "  Цитата  ")
        val key2 = BookmarkSyncManager.buildSyncKey("война и мир", 1234, "Цитата")
        assertEquals(key1, key2)
        assertEquals("война и мир|1234|Цитата", key1)

        val uuid1 = BookmarkSyncManager.deterministicLegacyUuid("Война и Мир", 1234, "Цитата")
        val uuid2 = BookmarkSyncManager.deterministicLegacyUuid("война и мир", 1234, "Цитата")
        val uuid3 = BookmarkSyncManager.deterministicLegacyUuid("Война и Мир", 1235, "Цитата")
        assertEquals(uuid1, uuid2)
        assertNotEquals(uuid1, uuid3)

        assertTrue(BookmarkSyncManager.getDeletedKeys(context).isEmpty())
        BookmarkSyncManager.markDeletedKey(context, key1)
        assertTrue(key1 in BookmarkSyncManager.getDeletedKeys(context))

        BookmarkSyncManager.unmarkDeletedKey(context, key1)
        assertFalse(key1 in BookmarkSyncManager.getDeletedKeys(context))
    }

    @Test
    fun karaDavManager_normalizesUrlsPathsAndRoundTripsConfig() {
        assertEquals("", KaraDavManager.normalizeServerUrl("   "))
        assertEquals("http://192.168.1.5:8080", KaraDavManager.normalizeServerUrl(" 192.168.1.5:8080/// "))
        assertEquals("https://nas.local/webdav", KaraDavManager.normalizeServerUrl("https://nas.local/webdav/"))
        assertEquals("/", KaraDavManager.normalizePath(""))
        assertEquals("/Books/Sub", KaraDavManager.normalizePath("Books\\\\Sub//"))

        val config = KaraDavConfig(
            serverUrl = "192.168.1.10:8085/",
            username = " reader ",
            password = "secret-password",
            syncFolder = "MyBooks//",
            allowInsecureSsl = true
        )
        KaraDavManager.saveConfig(context, config)
        assertTrue(KaraDavManager.isConfigured(context))

        val loaded = KaraDavManager.getConfig(context)
        assertEquals("http://192.168.1.10:8085", loaded.serverUrl)
        assertEquals("reader", loaded.username)
        assertEquals("secret-password", loaded.password)
        assertEquals("/MyBooks", loaded.syncFolder)
        assertTrue(loaded.allowInsecureSsl)

        KaraDavManager.setSyncFolder(context, "Archive\\Books/")
        assertEquals("/Archive/Books", KaraDavManager.getSyncFolder(context))

        KaraDavManager.clearConfig(context)
        assertFalse(KaraDavManager.isConfigured(context))
        assertEquals("", KaraDavManager.getConfig(context).password)
    }

    @Test
    fun karaDavManager_executesPropfindMkcolPutGetDeleteAndAuthFlowsAgainstLocalHttpServer() = runBlocking {
        val files = ConcurrentHashMap<String, String>()
        val folders = ConcurrentHashMap.newKeySet<String>()
        val requireAuth = AtomicInteger(0)
        val mkcolCalls = AtomicInteger(0)

        val baseUrl = startWebDavServer { exchange ->
            val method = exchange.requestMethod.uppercase()
            val path = KaraDavManager.normalizePath(exchange.requestURI.path)

            if (requireAuth.get() == 1) {
                val auth = exchange.requestHeaders.getFirst("Authorization").orEmpty()
                if (!auth.startsWith("Basic ") && !auth.startsWith("Digest ")) {
                    respond(exchange, 401, "", mapOf("WWW-Authenticate" to "Basic realm=\"KaraDAV\""))
                    return@startWebDavServer
                }
                if (auth.startsWith("Basic ") && requireAuth.get() == 1 && exchange.requestHeaders.getFirst("Authorization")?.contains("WRONG") == true) {
                    respond(exchange, 401, "")
                    return@startWebDavServer
                }
            } else if (requireAuth.get() == 2) {
                respond(exchange, 401, "", mapOf("WWW-Authenticate" to "Basic realm=\"KaraDAV\""))
                return@startWebDavServer
            }

            when (method) {
                "PROPFIND" -> {
                    val depth = exchange.requestHeaders.getFirst("Depth") ?: "1"
                    if (path != "/" && path !in folders && !files.containsKey(path)) {
                        respond(exchange, 404)
                        return@startWebDavServer
                    }
                    val xml = buildString {
                        append("""<?xml version="1.0" encoding="utf-8"?><D:multistatus xmlns:D="DAV:">""")
                        append(
                            """<D:response><D:href>${path.trimEnd('/')}/</D:href><D:propstat><D:prop>""" +
                                """<D:resourcetype><D:collection/></D:resourcetype></D:prop>""" +
                                """<D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>"""
                        )
                        if (depth != "0") {
                            val prefix = if (path == "/") "/" else "$path/"
                            for ((filePath, content) in files) {
                                if (filePath.startsWith(prefix) && !filePath.removePrefix(prefix).contains('/')) {
                                    val name = filePath.substringAfterLast('/')
                                    val byteLen = content.toByteArray(Charsets.UTF_8).size
                                    append(
                                        """<D:response><D:href>$filePath</D:href><D:propstat><D:prop>""" +
                                            """<D:displayname>$name</D:displayname>""" +
                                            """<D:getcontentlength>$byteLen</D:getcontentlength>""" +
                                            """<D:resourcetype/></D:prop>""" +
                                            """<D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>"""
                                    )
                                }
                            }
                        }
                        append("</D:multistatus>")
                    }
                    respond(exchange, 207, xml, mapOf("Content-Type" to "application/xml; charset=utf-8"))
                }
                "MKCOL" -> {
                    mkcolCalls.incrementAndGet()
                    folders.add(path)
                    respond(exchange, 201)
                }
                "PUT" -> {
                    val parent = path.substringBeforeLast('/', "")
                    if (parent.isNotEmpty() && parent != "/" && parent !in folders) {
                        respond(exchange, 404)
                        return@startWebDavServer
                    }
                    val body = exchange.requestBody.bufferedReader(Charsets.UTF_8).readText()
                    files[path] = body
                    respond(exchange, 201)
                }
                "GET" -> {
                    val content = files[path]
                    if (content == null) {
                        respond(exchange, 404)
                    } else {
                        respond(exchange, 200, content, mapOf("Content-Type" to "application/json; charset=utf-8"))
                    }
                }
                "DELETE" -> {
                    val removed = files.remove(path) != null
                    respond(exchange, if (removed) 204 else 404)
                }
                else -> respond(exchange, 405)
            }
        }

        val config = KaraDavConfig(
            serverUrl = baseUrl,
            username = "u",
            password = "p",
            syncFolder = "/Books"
        )
        KaraDavManager.saveConfig(context, config)

        // 1. Folder does not exist yet -> testConnection succeeds with folderExists = false
        val missingFolderResult = KaraDavManager.testConnection(config, context)
        assertTrue(missingFolderResult.success)
        assertFalse(missingFolderResult.folderExists)

        // 2. uploadJson triggers 404 -> auto MKCOL -> retry PUT succeeds
        assertTrue(KaraDavManager.uploadJson(context, "/Books/Progress/book1.json", """{"progress":42}"""))
        assertTrue(mkcolCalls.get() >= 1)

        // 3. downloadTextDetailed returns Found / NotFound
        val found = KaraDavManager.downloadTextDetailed(context, "/Books/Progress/book1.json")
        assertTrue(found is CloudTextResult.Found)
        assertEquals("""{"progress":42}""", (found as CloudTextResult.Found).text)
        assertTrue(KaraDavManager.downloadTextDetailed(context, "/Books/Progress/missing.json") is CloudTextResult.NotFound)

        // 4. listFiles parses 207 Multi-Status XML accurately
        val listed = KaraDavManager.listFiles(context, "/Books/Progress")
        assertEquals(1, listed.size)
        assertEquals("book1.json", listed.first().name)

        // 5. testConnection sees existing folder and file count
        val progressFolderResult = KaraDavManager.testConnection(config.copy(syncFolder = "/Books/Progress"), context)
        assertTrue(progressFolderResult.success)
        assertTrue(progressFolderResult.folderExists)
        assertEquals(1, progressFolderResult.fileCount)

        // 6. deleteFile handles 204 and idempotent 404
        assertTrue(KaraDavManager.deleteFile(context, "/Books/Progress/book1.json"))
        assertTrue(KaraDavManager.deleteFile(context, "/Books/Progress/book1.json"))

        // 7. 401 failure reported clearly by testConnection
        requireAuth.set(2)
        val authFail = KaraDavManager.testConnection(config, context)
        assertFalse(authFail.success)
        assertTrue(authFail.message.contains("401"))
    }

    @Test
    fun syncOrchestrator_handlesNoNetworkUnconfiguredMissingFolderAndCancellation() = runBlocking {
        val db = AppDatabase.getDatabase(context)
        val tracker = SyncProgressTracker(context, providerLabel = "TestCloud", silent = true)
        val orchestratorWith = { fakeBackend: SyncBackend ->
            SyncOrchestrator(
                context = context,
                cloudService = CloudFileService(context),
                sha1Extractor = Sha1Extractor(),
                cacheManager = SyncCacheManager(db.cloudFileDao()),
                progressTracker = tracker,
                backend = fakeBackend
            )
        }

        class FakeBackend(
            private val connected: Boolean = true,
            private val configured: Boolean = true,
            private val ensureDirOk: Boolean = true
        ) : SyncBackend {
            override val provider: SyncProvider = SyncProvider.KARADAV
            override val displayName: String = "KaraDAV"
            override fun isConfigured(context: Context): Boolean = configured
            override fun hasNetworkConnection(context: Context): Boolean = connected
            override fun normalizePath(path: String): String = KaraDavManager.normalizePath(path)
            override fun cachePathKey(remotePath: String): String = "karadav:${normalizePath(remotePath)}"
            override fun getSyncFolder(context: Context): String = "/Books"
            override fun setSyncFolder(context: Context, folder: String) {}
            override suspend fun resolveSyncFolder(context: Context): String = "/Books"
            override suspend fun ensureDirectory(context: Context, path: String): Boolean = ensureDirOk
            override suspend fun listFiles(context: Context, folderPath: String): List<ResourceItem> = emptyList()
            override suspend fun listFolders(context: Context, folderPath: String, throwOnError: Boolean): List<ResourceItem> = emptyList()
            override suspend fun downloadFile(context: Context, remotePath: String, destinationFile: File): Boolean = false
            override suspend fun uploadFile(context: Context, localFile: File, remotePath: String, onProgress: ((Long, Long) -> Unit)?): Boolean = false
            override suspend fun deleteFile(context: Context, remotePath: String): Boolean = false
            override suspend fun getFileMetadata(context: Context, remotePath: String): ResourceItem? = null
            override suspend fun downloadText(context: Context, remotePath: String): String? = null
            override suspend fun uploadJson(context: Context, remotePath: String, json: String): Boolean = true
            override fun saveSyncTimestamp(context: Context) {}
            override fun getLastSyncTimestamp(context: Context): Long = 0L
        }

        // 1. No network
        val netError = runCatching { orchestratorWith(FakeBackend(connected = false)).sync() }.exceptionOrNull()
        assertNotNull(netError)
        assertTrue(netError!!.message!!.contains("сети"))

        // 2. Not configured
        val cfgError = runCatching { orchestratorWith(FakeBackend(configured = false)).sync() }.exceptionOrNull()
        assertNotNull(cfgError)
        assertTrue(cfgError!!.message!!.contains("не настроен"))

        // 3. Cannot create remote directory
        val dirError = runCatching { orchestratorWith(FakeBackend(ensureDirOk = false)).sync() }.exceptionOrNull()
        assertNotNull(dirError)
        assertTrue(dirError!!.message!!.contains("папку"))

        // 4. Pre-cancelled syncInternal exits with CancellationException
        SyncCancellationManager.setCancelled(true)
        val cancelError = runCatching { orchestratorWith(FakeBackend()).syncInternal() }.exceptionOrNull()
        assertTrue(cancelError is CancellationException)
    }
}
