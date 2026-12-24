package com.nightread.app.data

import android.content.Context
import android.net.Network
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Credentials
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Route
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.StringReader
import java.net.ConnectException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

data class KaraDavConfig(
    val serverUrl: String = "",
    val username: String = "",
    val password: String = "",
    val syncFolder: String = "/Books",
    val allowInsecureSsl: Boolean = false
) {
    val isConfigured: Boolean
        get() = serverUrl.isNotBlank()
}

data class KaraDavTestResult(
    val success: Boolean,
    val message: String,
    val folderExists: Boolean = false,
    val fileCount: Int = 0
)

/**
 * WebDAV-клиент и менеджер настроек для синхронизации с KaraDAV на домашнем ПК.
 */
object KaraDavManager {
    private const val TAG = "KaraDavManager"
    private const val PREFS_NAME = "karadav_prefs"
    private const val KEY_SERVER_URL = "server_url"
    private const val KEY_USERNAME = "username"
    private const val KEY_PASSWORD_ENC = "password_enc"
    private const val KEY_PASSWORD_PLAIN_FALLBACK = "password_fallback"
    private const val KEY_SYNC_FOLDER = "sync_folder"
    private const val KEY_ALLOW_INSECURE_SSL = "allow_insecure_ssl"
    private const val KEY_LAST_SYNC_TIME = "last_sync_time"
    private const val KEYSTORE_ALIAS = "nightread_karadav_key"

    private const val PROPFIND_BODY = """<?xml version="1.0" encoding="utf-8"?>
<D:propfind xmlns:D="DAV:">
  <D:prop>
    <D:displayname/>
    <D:getcontentlength/>
    <D:getlastmodified/>
    <D:getetag/>
    <D:resourcetype/>
  </D:prop>
</D:propfind>"""

    @Volatile
    private var cachedClientSignature: String? = null

    @Volatile
    private var cachedClient: OkHttpClient? = null

    @Volatile
    private var cachedTransferClient: OkHttpClient? = null

    @Volatile
    private var cachedFastClient: OkHttpClient? = null

    @Volatile
    private var cachedLanNetwork: Network? = null

    @Volatile
    private var cachedLanClient: OkHttpClient? = null

    @Volatile
    private var cachedLanTransferClient: OkHttpClient? = null

    @Volatile
    private var cachedLanFastClient: OkHttpClient? = null

    @Volatile
    private var cachedDigestChallenge: DigestChallenge? = null

    private val digestNonceCounter = AtomicInteger(0)

    fun normalizeServerUrl(rawUrl: String): String {
        var trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ""
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed = "http://$trimmed"
        }
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length - 1)
        }
        val parsed = trimmed.toHttpUrlOrNull() ?: return trimmed
        return parsed.toString().trimEnd('/')
    }

    fun normalizePath(path: String): String {
        var p = path.trim().replace('\\', '/')
        if (p.isEmpty()) return "/"
        while (p.contains("//")) {
            p = p.replace("//", "/")
        }
        if (!p.startsWith("/")) p = "/$p"
        while (p.endsWith("/") && p != "/") {
            p = p.substring(0, p.length - 1)
        }
        return p
    }

    fun getConfig(context: Context): KaraDavConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val url = prefs.getString(KEY_SERVER_URL, "") ?: ""
        val user = prefs.getString(KEY_USERNAME, "") ?: ""
        val password = decryptPassword(prefs.getString(KEY_PASSWORD_ENC, null))
            ?: prefs.getString(KEY_PASSWORD_PLAIN_FALLBACK, "")
            ?: ""
        val folder = normalizePath(prefs.getString(KEY_SYNC_FOLDER, "/Books") ?: "/Books")
        val insecure = prefs.getBoolean(KEY_ALLOW_INSECURE_SSL, false)
        return KaraDavConfig(
            serverUrl = normalizeServerUrl(url),
            username = user.trim(),
            password = password,
            syncFolder = folder,
            allowInsecureSsl = insecure
        )
    }

    fun saveConfig(context: Context, config: KaraDavConfig) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val normalizedUrl = normalizeServerUrl(config.serverUrl)
        val normalizedFolder = normalizePath(config.syncFolder)
        val encrypted = if (config.password.isNotEmpty()) encryptPassword(config.password) else null

        prefs.edit().apply {
            putString(KEY_SERVER_URL, normalizedUrl)
            putString(KEY_USERNAME, config.username.trim())
            if (config.password.isEmpty()) {
                remove(KEY_PASSWORD_ENC)
                remove(KEY_PASSWORD_PLAIN_FALLBACK)
            } else if (encrypted != null) {
                putString(KEY_PASSWORD_ENC, encrypted)
                remove(KEY_PASSWORD_PLAIN_FALLBACK)
            } else {
                remove(KEY_PASSWORD_ENC)
                putString(KEY_PASSWORD_PLAIN_FALLBACK, config.password)
            }
            putString(KEY_SYNC_FOLDER, normalizedFolder)
            putBoolean(KEY_ALLOW_INSECURE_SSL, config.allowInsecureSsl)
            apply()
        }
        invalidateClientCache()
    }

    fun clearConfig(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .remove(KEY_SERVER_URL)
            .remove(KEY_USERNAME)
            .remove(KEY_PASSWORD_ENC)
            .remove(KEY_PASSWORD_PLAIN_FALLBACK)
            .remove(KEY_ALLOW_INSECURE_SSL)
            .apply()
        invalidateClientCache()
    }

    fun isConfigured(context: Context): Boolean = getConfig(context).isConfigured

    fun getSyncFolder(context: Context): String = getConfig(context).syncFolder

    fun setSyncFolder(context: Context, folder: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_SYNC_FOLDER, normalizePath(folder)).apply()
    }

    fun saveSyncTimestamp(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putLong(KEY_LAST_SYNC_TIME, System.currentTimeMillis()).apply()
    }

    fun getLastSyncTimestamp(context: Context): Long {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(KEY_LAST_SYNC_TIME, 0L)
    }

    private val clientLock = Any()

    @Volatile
    private var preferLanDirectUrl: String? = null

    private fun invalidateClientCache() {
        synchronized(clientLock) {
            cachedClient?.let { runCatching { it.connectionPool.evictAll() } }
            cachedLanClient?.let { runCatching { it.connectionPool.evictAll() } }
            cachedClientSignature = null
            cachedClient = null
            cachedTransferClient = null
            cachedFastClient = null
            cachedLanNetwork = null
            cachedLanClient = null
            cachedLanTransferClient = null
            cachedLanFastClient = null
            cachedDigestChallenge = null
            digestNonceCounter.set(0)
            preferLanDirectUrl = null
        }
    }

    private fun clientSignature(config: KaraDavConfig): String =
        "${config.serverUrl}|${config.username}|${config.password.hashCode()}|${config.allowInsecureSsl}"

    private fun getOrBuildClient(
        config: KaraDavConfig,
        isTransfer: Boolean = false,
        fastMetadata: Boolean = false
    ): OkHttpClient {
        synchronized(clientLock) {
            val signature = clientSignature(config)
            val existing = cachedClient
            val baseClient = if (existing != null && cachedClientSignature == signature) {
                existing
            } else {
                invalidateClientCache()
                val created = buildOkHttpClient(config, boundNetwork = null)
                cachedClientSignature = signature
                cachedClient = created
                created
            }
            if (fastMetadata && !isTransfer) {
                return cachedFastClient ?: baseClient.newBuilder()
                    .connectTimeout(4, TimeUnit.SECONDS)
                    .readTimeout(6, TimeUnit.SECONDS)
                    .writeTimeout(6, TimeUnit.SECONDS)
                    .callTimeout(8, TimeUnit.SECONDS)
                    .retryOnConnectionFailure(false)
                    .build()
                    .also { cachedFastClient = it }
            }
            if (!isTransfer) return baseClient
            return cachedTransferClient ?: baseClient.newBuilder()
                .readTimeout(25, TimeUnit.SECONDS)
                .writeTimeout(25, TimeUnit.SECONDS)
                .callTimeout(5, TimeUnit.MINUTES)
                .build()
                .also { cachedTransferClient = it }
        }
    }

    private fun getOrBuildLanClient(
        config: KaraDavConfig,
        lanNet: Network,
        isTransfer: Boolean = false,
        fastMetadata: Boolean = false
    ): OkHttpClient {
        synchronized(clientLock) {
            val baseClient = getOrBuildClient(config, isTransfer = false)
            val existingLan = cachedLanClient
            val lanBase = if (existingLan != null && cachedLanNetwork == lanNet) {
                existingLan
            } else {
                existingLan?.let { runCatching { it.connectionPool.evictAll() } }
                val created = baseClient.newBuilder()
                    .connectionPool(ConnectionPool(2, 10, TimeUnit.SECONDS))
                    .socketFactory(lanNet.socketFactory)
                    .dns(object : Dns {
                        override fun lookup(hostname: String): List<java.net.InetAddress> {
                            return try {
                                lanNet.getAllByName(hostname).toList()
                            } catch (_: Exception) {
                                Dns.SYSTEM.lookup(hostname)
                            }
                        }
                    })
                    .build()
                cachedLanNetwork = lanNet
                cachedLanClient = created
                cachedLanTransferClient = null
                cachedLanFastClient = null
                created
            }
            if (fastMetadata && !isTransfer) {
                return cachedLanFastClient ?: lanBase.newBuilder()
                    .connectTimeout(4, TimeUnit.SECONDS)
                    .readTimeout(6, TimeUnit.SECONDS)
                    .writeTimeout(6, TimeUnit.SECONDS)
                    .callTimeout(8, TimeUnit.SECONDS)
                    .retryOnConnectionFailure(false)
                    .build()
                    .also { cachedLanFastClient = it }
            }
            if (!isTransfer) return lanBase
            return cachedLanTransferClient ?: lanBase.newBuilder()
                .readTimeout(25, TimeUnit.SECONDS)
                .writeTimeout(25, TimeUnit.SECONDS)
                .callTimeout(5, TimeUnit.MINUTES)
                .build()
                .also { cachedLanTransferClient = it }
        }
    }

    private fun buildOkHttpClient(
        config: KaraDavConfig,
        boundNetwork: Network?,
        isTransfer: Boolean = false
    ): OkHttpClient {
        val hasCredentials = config.username.isNotEmpty() || config.password.isNotEmpty()

        val builder = OkHttpClient.Builder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .connectionPool(
                if (boundNetwork != null) ConnectionPool(0, 1, TimeUnit.MILLISECONDS)
                else ConnectionPool(4, 15, TimeUnit.SECONDS)
            )
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(if (isTransfer) 25L else 15L, TimeUnit.SECONDS)
            .writeTimeout(if (isTransfer) 25L else 15L, TimeUnit.SECONDS)
            .callTimeout(if (isTransfer) 300L else 15L, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .eventListenerFactory(SyncCancellationManager.newOkHttpEventListenerFactory())
            .addInterceptor { chain ->
                if (SyncCancellationManager.isCancelled()) {
                    throw IOException("Синхронизация отменена")
                }
                chain.proceed(chain.request())
            }

        if (boundNetwork != null) {
            builder.socketFactory(boundNetwork.socketFactory)
            builder.dns(object : Dns {
                override fun lookup(hostname: String): List<java.net.InetAddress> {
                    return try {
                        boundNetwork.getAllByName(hostname).toList()
                    } catch (_: Exception) {
                        Dns.SYSTEM.lookup(hostname)
                    }
                }
            })
        }

        if (config.allowInsecureSsl) {
            configureInsecureSsl(builder)
        }

        if (hasCredentials) {
            builder.addInterceptor { chain ->
                val original = chain.request()
                if (original.header("Authorization") != null) {
                    return@addInterceptor chain.proceed(original)
                }
                val digest = cachedDigestChallenge
                val authValue = if (digest != null) {
                    buildDigestHeader(
                        challenge = digest,
                        method = original.method,
                        uri = original.url.encodedPath + (original.url.encodedQuery?.let { "?$it" } ?: ""),
                        username = config.username,
                        password = config.password
                    )
                } else {
                    Credentials.basic(config.username, config.password, StandardCharsets.UTF_8)
                }
                val authed = original.newBuilder()
                    .header("Authorization", authValue)
                    .build()
                chain.proceed(authed)
            }

            builder.authenticator(object : Authenticator {
                override fun authenticate(route: Route?, response: Response): Request? {
                    if (responseCount(response) >= 2) {
                        return null
                    }
                    val wwwAuthHeaders = response.headers("WWW-Authenticate")
                    val digestHeader = wwwAuthHeaders.firstOrNull {
                        it.trim().startsWith("Digest ", ignoreCase = true)
                    }
                    if (digestHeader != null) {
                        val parsed = parseDigestChallenge(digestHeader) ?: return null
                        if (cachedDigestChallenge?.nonce != parsed.nonce) {
                            digestNonceCounter.set(0)
                        }
                        cachedDigestChallenge = parsed
                        val req = response.request
                        val uri = req.url.encodedPath + (req.url.encodedQuery?.let { "?$it" } ?: "")
                        val authValue = buildDigestHeader(
                            challenge = parsed,
                            method = req.method,
                            uri = uri,
                            username = config.username,
                            password = config.password
                        )
                        return req.newBuilder()
                            .header("Authorization", authValue)
                            .build()
                    }

                    val basicHeader = wwwAuthHeaders.firstOrNull {
                        it.trim().startsWith("Basic", ignoreCase = true)
                    }
                    if (basicHeader != null) {
                        val credential = Credentials.basic(config.username, config.password, StandardCharsets.UTF_8)
                        if (response.request.header("Authorization") == credential) {
                            return null
                        }
                        return response.request.newBuilder()
                            .header("Authorization", credential)
                            .build()
                    }
                    return null
                }
            })
        }

        return builder.build()
    }

    private fun isPrivateOrLocalHost(host: String): Boolean {
        val h = host.trim().lowercase()
        if (h.isEmpty()) return false
        if (h == "localhost" || h == "127.0.0.1" || h == "::1" || h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home")) {
            return true
        }
        val parts = h.split('.')
        if (parts.size == 4) {
            val a = parts[0].toIntOrNull() ?: return false
            val b = parts[1].toIntOrNull() ?: return false
            if (a == 10 || a == 127) return true
            if (a == 192 && b == 168) return true
            if (a == 172 && b in 16..31) return true
            if (a == 169 && b == 254) return true
        }
        return false
    }

    private fun isStreamBreakException(e: IOException): Boolean {
        if (e is EOFException || e is ProtocolException || e is SocketException) return true
        val msg = e.message?.lowercase().orEmpty()
        return msg.contains("unexpected end of stream") ||
            msg.contains("stream was reset") ||
            msg.contains("broken pipe") ||
            msg.contains("connection reset") ||
            msg.contains("closed")
    }

    private fun Request.Builder.withConnectionClose(forceClose: Boolean): Request.Builder {
        if (forceClose) {
            header("Connection", "close")
        }
        return this
    }

    private suspend fun <T> executeDavCall(
        context: Context?,
        config: KaraDavConfig,
        isTransfer: Boolean = false,
        fastMetadata: Boolean = false,
        block: suspend (client: OkHttpClient, forceClose: Boolean) -> T
    ): T {
        if (SyncCancellationManager.isCancelled()) {
            throw CancellationException("Синхронизация отменена")
        }
        currentCoroutineContext().ensureActive()

        val serverHost = normalizeServerUrl(config.serverUrl).toHttpUrlOrNull()?.host.orEmpty()
        val checker = context?.let { SyncNetworkChecker(it) }
        val isLanHost = isPrivateOrLocalHost(serverHost)
        val vpnActive = checker?.isVpnActive() == true

        if (isLanHost && vpnActive && preferLanDirectUrl == config.serverUrl) {
            val lanNet = checker?.findLocalLanNetwork()
            if (lanNet != null) {
                try {
                    val lanClient = getOrBuildLanClient(config, lanNet, isTransfer = isTransfer, fastMetadata = fastMetadata)
                    return block(lanClient, true)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    Log.w(TAG, "Preferred LAN direct call failed for $serverHost: ${e.message}")
                    preferLanDirectUrl = null
                }
            }
        }

        val defaultClient = getOrBuildClient(config, isTransfer = isTransfer, fastMetadata = fastMetadata)
        val firstError: IOException = try {
            return block(defaultClient, false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            e
        }

        var latestError: IOException = firstError
        if (!fastMetadata && isStreamBreakException(firstError)) {
            if (SyncCancellationManager.isCancelled()) {
                throw CancellationException("Синхронизация отменена")
            }
            currentCoroutineContext().ensureActive()
            runCatching { defaultClient.connectionPool.evictAll() }
            try {
                val freshClient = defaultClient.newBuilder()
                    .connectionPool(ConnectionPool(0, 1, TimeUnit.MILLISECONDS))
                    .build()
                return block(freshClient, true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                latestError = e
            }
        }

        if (isLanHost && vpnActive && checker != null && latestError !is UnknownHostException) {
            val lanNet = checker.findLocalLanNetwork()
            if (lanNet != null) {
                if (SyncCancellationManager.isCancelled()) {
                    throw CancellationException("Синхронизация отменена")
                }
                currentCoroutineContext().ensureActive()
                try {
                    Log.d(TAG, "Attempting Wi-Fi/LAN direct bypass over active VPN for $serverHost")
                    val lanClient = getOrBuildLanClient(config, lanNet, isTransfer = isTransfer, fastMetadata = fastMetadata)
                    val result = block(lanClient, true)
                    preferLanDirectUrl = config.serverUrl
                    return result
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    Log.w(TAG, "LAN bypass failed for $serverHost: ${e.message}")
                }
            }
        }

        throw latestError
    }

    private fun responseCount(response: Response): Int {
        var result = 1
        var current = response.priorResponse
        while (current != null) {
            result++
            current = current.priorResponse
        }
        return result
    }

    private suspend fun Call.awaitCancellable(): Response {
        if (SyncCancellationManager.isCancelled()) {
            throw CancellationException("Синхронизация отменена")
        }
        currentCoroutineContext().ensureActive()
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation {
                runCatching { cancel() }
            }
            enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!cont.isCancelled) {
                        cont.resumeWith(Result.failure(e))
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    if (!cont.isActive) {
                        runCatching { response.close() }
                        return
                    }
                    cont.resume(response) { _, res, _ ->
                        runCatching { res.close() }
                    }
                }
            })
        }
    }

    private fun configureInsecureSsl(builder: OkHttpClient.Builder) {
        try {
            val trustAllCerts = arrayOf<TrustManager>(object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
            })
            val sslContext = SSLContext.getInstance("TLS")
            sslContext.init(null, trustAllCerts, SecureRandom())
            builder.sslSocketFactory(sslContext.socketFactory, trustAllCerts[0] as X509TrustManager)
            builder.hostnameVerifier(HostnameVerifier { _, _ -> true })
        } catch (e: Exception) {
            Log.e(TAG, "Failed to configure insecure SSL for KaraDAV", e)
        }
    }

    private fun buildUrl(config: KaraDavConfig, logicalPath: String, isCollection: Boolean): HttpUrl {
        val baseUrlStr = normalizeServerUrl(config.serverUrl)
        val baseUrl = baseUrlStr.toHttpUrlOrNull()
            ?: throw IOException("Некорректный URL сервера KaraDAV: ${config.serverUrl}")
        val builder = baseUrl.newBuilder()
        // Keep baseUrl's existing path segments and append logicalPath segments cleanly
        val cleanLogical = normalizePath(logicalPath)
        val segments = cleanLogical.split('/').filter { it.isNotEmpty() }
        for (segment in segments) {
            builder.addPathSegment(segment)
        }
        if (isCollection && !builder.build().encodedPath.endsWith("/")) {
            builder.addPathSegment("")
        }
        return builder.build()
    }

    suspend fun testConnection(config: KaraDavConfig, context: Context? = null): KaraDavTestResult = withContext(Dispatchers.IO) {
        val normalized = config.copy(
            serverUrl = normalizeServerUrl(config.serverUrl),
            syncFolder = normalizePath(config.syncFolder)
        )
        val parsedUrl = normalized.serverUrl.toHttpUrlOrNull()
        if (normalized.serverUrl.isBlank() || parsedUrl == null) {
            return@withContext KaraDavTestResult(
                success = false,
                message = "Укажите корректный адрес сервера (например, http://192.168.1.100:8080)"
            )
        }

        // Reset digest cache while testing explicit credentials
        invalidateClientCache()

        val vpnActive = context?.let { SyncNetworkChecker(it).isVpnActive() } == true
        val isLanHost = isPrivateOrLocalHost(parsedUrl.host)

        try {
            val rootUrl = buildUrl(normalized, "/", isCollection = true)
            val rootError: KaraDavTestResult? = executeDavCall(context, normalized) { client, forceClose ->
                val rootReq = Request.Builder()
                    .url(rootUrl)
                    .method("PROPFIND", PROPFIND_BODY.toRequestBody("application/xml; charset=utf-8".toMediaType()))
                    .header("Depth", "0")
                    .withConnectionClose(forceClose)
                    .build()

                client.newCall(rootReq).awaitCancellable().use { resp ->
                    when (resp.code) {
                        401 -> KaraDavTestResult(
                            success = false,
                            message = "Ошибка авторизации (401): неверный логин или пароль"
                        )
                        403 -> KaraDavTestResult(
                            success = false,
                            message = "Доступ запрещён (403)"
                        )
                        !in 200..299 -> KaraDavTestResult(
                            success = false,
                            message = "Сервер ответил ошибкой HTTP ${resp.code}"
                        )
                        else -> null
                    }
                }
            }
            if (rootError != null) {
                return@withContext rootError
            }

            // Now inspect target sync folder
            val folderUrl = buildUrl(normalized, normalized.syncFolder, isCollection = true)
            return@withContext executeDavCall(context, normalized) { client, forceClose ->
                val folderReq = Request.Builder()
                    .url(folderUrl)
                    .method("PROPFIND", PROPFIND_BODY.toRequestBody("application/xml; charset=utf-8".toMediaType()))
                    .header("Depth", "1")
                    .withConnectionClose(forceClose)
                    .build()

                client.newCall(folderReq).awaitCancellable().use { resp ->
                    if (resp.code == 404) {
                        return@executeDavCall KaraDavTestResult(
                            success = true,
                            message = "Сервер доступен! Папка ${normalized.syncFolder} будет создана при синхронизации.",
                            folderExists = false,
                            fileCount = 0
                        )
                    }
                    if (!resp.isSuccessful && resp.code != 207) {
                        return@executeDavCall KaraDavTestResult(
                            success = true,
                            message = "Сервер доступен (код ${resp.code} для папки ${normalized.syncFolder}).",
                            folderExists = false
                        )
                    }
                    val xml = resp.body?.string().orEmpty()
                    val items = parsePropfindResponse(xml, normalized, normalized.syncFolder)
                    val filesCount = items.count { it.type == "file" }
                    KaraDavTestResult(
                        success = true,
                        message = "Подключено! Папка ${normalized.syncFolder} найдена (файлов: $filesCount).",
                        folderExists = true,
                        fileCount = filesCount
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: javax.net.ssl.SSLException) {
            KaraDavTestResult(
                success = false,
                message = "Ошибка SSL. Если используется локальный сертификат, включите «Самоподписанный HTTPS»."
            )
        } catch (e: ConnectException) {
            val hint = if (vpnActive && isLanHost) {
                " На телефоне включён VPN — отключите его или разрешите доступ к локальной сети (${parsedUrl.host})."
            } else {
                " Проверьте, запущен ли KaraDAV и совпадает ли сеть Wi-Fi."
            }
            KaraDavTestResult(
                success = false,
                message = "Не удалось подключиться к ${normalized.serverUrl}.$hint"
            )
        } catch (e: SocketTimeoutException) {
            val hint = if (vpnActive && isLanHost) {
                " На телефоне активен VPN — он может перехватывать локальный адрес ${parsedUrl.host}."
            } else {
                ""
            }
            KaraDavTestResult(
                success = false,
                message = "Превышено время ожидания ответа от ПК.$hint"
            )
        } catch (e: UnknownHostException) {
            KaraDavTestResult(
                success = false,
                message = "Адрес сервера не найден."
            )
        } catch (e: Exception) {
            val isEof = e is EOFException || e is ProtocolException ||
                e.message?.contains("unexpected end of stream", ignoreCase = true) == true
            val msg = if (isEof && vpnActive && isLanHost) {
                "Соединение разорвано (unexpected end of stream). На телефоне включён VPN — отключите его или добавьте локальную сеть (${parsedUrl.host}) в исключения VPN."
            } else if (isEof) {
                "Сервер разорвал соединение (unexpected end of stream). Проверьте URL, логин/пароль и работу KaraDAV на ПК."
            } else {
                "Ошибка подключения: ${e.localizedMessage ?: e.javaClass.simpleName}"
            }
            KaraDavTestResult(
                success = false,
                message = msg
            )
        }
    }

    suspend fun listResources(
        context: Context,
        folderPath: String,
        configOverride: KaraDavConfig? = null,
        fastMetadata: Boolean = false
    ): List<ResourceItem> = withContext(Dispatchers.IO) {
        val config = configOverride ?: getConfig(context)
        if (!config.isConfigured) return@withContext emptyList()
        val cleanFolder = normalizePath(folderPath)
        val url = buildUrl(config, cleanFolder, isCollection = true)

        executeDavCall(context, config, fastMetadata = fastMetadata) { client, forceClose ->
            val request = Request.Builder()
                .url(url)
                .method("PROPFIND", PROPFIND_BODY.toRequestBody("application/xml; charset=utf-8".toMediaType()))
                .header("Depth", "1")
                .withConnectionClose(forceClose)
                .build()

            client.newCall(request).awaitCancellable().use { resp ->
                if (resp.code == 404) {
                    return@executeDavCall emptyList()
                }
                if (resp.code == 401) {
                    throw IOException("HTTP 401: Неверный логин или пароль KaraDAV")
                }
                if (!resp.isSuccessful && resp.code != 207) {
                    throw IOException("KaraDAV PROPFIND failed: HTTP ${resp.code}")
                }
                val xml = resp.body?.string().orEmpty()
                parsePropfindResponse(xml, config, cleanFolder)
            }
        }
    }

    suspend fun listFiles(
        context: Context,
        folderPath: String,
        fastMetadata: Boolean = false
    ): List<ResourceItem> {
        return listResources(context, folderPath, fastMetadata = fastMetadata).filter { it.type == "file" }
    }

    suspend fun listFolders(
        context: Context,
        folderPath: String = "/",
        throwOnError: Boolean = false
    ): List<ResourceItem> {
        return try {
            listResources(context, folderPath).filter { it.type == "dir" }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Error listing folders for $folderPath", e)
            if (throwOnError) throw e
            emptyList()
        }
    }

    suspend fun getFileMetadata(context: Context, remotePath: String): ResourceItem? = withContext(Dispatchers.IO) {
        val config = getConfig(context)
        if (!config.isConfigured) return@withContext null
        val cleanPath = normalizePath(remotePath)
        val url = buildUrl(config, cleanPath, isCollection = false)

        try {
            executeDavCall(context, config, fastMetadata = true) { client, forceClose ->
                val request = Request.Builder()
                    .url(url)
                    .method("PROPFIND", PROPFIND_BODY.toRequestBody("application/xml; charset=utf-8".toMediaType()))
                    .header("Depth", "0")
                    .withConnectionClose(forceClose)
                    .build()

                client.newCall(request).awaitCancellable().use { resp ->
                    if (!resp.isSuccessful && resp.code != 207) return@executeDavCall null
                    val xml = resp.body?.string().orEmpty()
                    parsePropfindResponse(xml, config, requestedFolder = null).firstOrNull()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed to get metadata for $cleanPath: ${e.message}")
            null
        }
    }

    suspend fun ensureDirectory(context: Context, folderPath: String): Boolean = withContext(Dispatchers.IO) {
        val config = getConfig(context)
        if (!config.isConfigured) {
            throw IOException("KaraDAV не настроен: укажите адрес сервера")
        }
        val cleanPath = normalizePath(folderPath)
        if (cleanPath == "/") return@withContext true

        val segments = cleanPath.split('/').filter { it.isNotEmpty() }
        var current = ""
        for (segment in segments) {
            if (SyncCancellationManager.isCancelled()) {
                throw CancellationException("Синхронизация отменена")
            }
            currentCoroutineContext().ensureActive()
            current += "/$segment"
            if (directoryExists(context, config, current)) continue
            val url = buildUrl(config, current, isCollection = true)
            executeDavCall(context, config, fastMetadata = true) { client, forceClose ->
                val mkcolReq = Request.Builder()
                    .url(url)
                    .method("MKCOL", ByteArray(0).toRequestBody(null))
                    .withConnectionClose(forceClose)
                    .build()
                client.newCall(mkcolReq).awaitCancellable().use { resp ->
                    val ok = resp.code in listOf(200, 201, 204, 301, 302, 405)
                    if (!ok) {
                        if (resp.code == 401) throw IOException("HTTP 401: Ошибка авторизации KaraDAV")
                        throw IOException("Не удалось создать папку $current на KaraDAV (HTTP ${resp.code})")
                    }
                    true
                }
            }
        }
        true
    }

    private suspend fun directoryExists(context: Context?, config: KaraDavConfig, folderPath: String): Boolean {
        val url = buildUrl(config, folderPath, isCollection = true)
        return executeDavCall(context, config, fastMetadata = true) { client, forceClose ->
            val req = Request.Builder()
                .url(url)
                .method("PROPFIND", PROPFIND_BODY.toRequestBody("application/xml; charset=utf-8".toMediaType()))
                .header("Depth", "0")
                .withConnectionClose(forceClose)
                .build()
            client.newCall(req).awaitCancellable().use { resp ->
                if (resp.code == 401) throw IOException("HTTP 401: Ошибка авторизации KaraDAV")
                resp.isSuccessful || resp.code == 207
            }
        }
    }

    suspend fun downloadFile(context: Context, remotePath: String, destinationFile: File): Boolean = withContext(Dispatchers.IO) {
        val config = getConfig(context)
        if (!config.isConfigured) {
            throw IOException("KaraDAV не настроен: укажите адрес сервера")
        }
        val cleanPath = normalizePath(remotePath)
        val url = buildUrl(config, cleanPath, isCollection = false)

        try {
            executeDavCall(context, config, isTransfer = true) { client, forceClose ->
                val request = Request.Builder()
                    .url(url)
                    .get()
                    .withConnectionClose(forceClose)
                    .build()
                client.newCall(request).awaitCancellable().use { resp ->
                    if (!resp.isSuccessful) {
                        if (resp.code == 401) throw IOException("HTTP 401: Неверный логин или пароль KaraDAV")
                        throw IOException("Ошибка скачивания $cleanPath: HTTP ${resp.code}")
                    }
                    val body = resp.body ?: throw IOException("Пустой ответ сервера при скачивании $cleanPath")
                    destinationFile.parentFile?.let { if (!it.exists()) it.mkdirs() }
                    destinationFile.outputStream().use { out ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(8192)
                            while (true) {
                                if (SyncCancellationManager.isCancelled()) {
                                    throw CancellationException("Синхронизация отменена")
                                }
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read == -1) break
                                out.write(buffer, 0, read)
                            }
                        }
                    }
                    true
                }
            }
        } catch (e: CancellationException) {
            runCatching { if (destinationFile.exists()) destinationFile.delete() }
            throw e
        } catch (e: Exception) {
            runCatching { if (destinationFile.exists()) destinationFile.delete() }
            Log.e(TAG, "Download error ($cleanPath)", e)
            throw e
        }
    }

    suspend fun downloadTextDetailed(context: Context, remotePath: String): CloudTextResult = withContext(Dispatchers.IO) {
        val config = getConfig(context)
        if (!config.isConfigured) {
            return@withContext CloudTextResult.Error(IOException("KaraDAV не настроен: укажите адрес сервера"))
        }
        val cleanPath = normalizePath(remotePath)
        val url = buildUrl(config, cleanPath, isCollection = false)

        return@withContext try {
            executeDavCall(context, config, fastMetadata = true) { client, forceClose ->
                val request = Request.Builder()
                    .url(url)
                    .get()
                    .withConnectionClose(forceClose)
                    .build()
                client.newCall(request).awaitCancellable().use { resp ->
                    if (resp.code == 404) return@executeDavCall CloudTextResult.NotFound
                    if (resp.code == 401) throw IOException("HTTP 401: Неверный логин или пароль KaraDAV")
                    if (!resp.isSuccessful) {
                        Log.w(TAG, "downloadText ($cleanPath) HTTP ${resp.code}")
                        return@executeDavCall CloudTextResult.Error(IOException("HTTP ${resp.code} downloading $cleanPath"))
                    }
                    CloudTextResult.Found(resp.body?.string().orEmpty())
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "downloadText failed for $cleanPath: ${e.message}")
            CloudTextResult.Error(e)
        }
    }

    suspend fun downloadText(context: Context, remotePath: String): String? {
        return when (val res = downloadTextDetailed(context, remotePath)) {
            is CloudTextResult.Found -> res.text
            else -> null
        }
    }

    suspend fun uploadFile(
        context: Context,
        localFile: File,
        remotePath: String,
        onProgress: ((bytesWritten: Long, totalBytes: Long) -> Unit)? = null
    ): Boolean = withContext(Dispatchers.IO) {
        val config = getConfig(context)
        if (!config.isConfigured) {
            throw IOException("KaraDAV не настроен: укажите адрес сервера")
        }
        if (!localFile.exists()) {
            throw IOException("Локальный файл не найден: ${localFile.name}")
        }
        val cleanPath = normalizePath(remotePath)
        val url = buildUrl(config, cleanPath, isCollection = false)

        val baseBody = localFile.asRequestBody("application/octet-stream".toMediaType())
        val requestBody: RequestBody = if (onProgress != null) {
            val totalSize = localFile.length()
            var lastUpdateBytes = 0L
            val threshold = 50L * 1024L
            ProgressRequestBody(baseBody) { bytesWritten, total ->
                val effectiveTotal = if (total > 0) total else totalSize
                if (bytesWritten < lastUpdateBytes) {
                    lastUpdateBytes = 0L
                }
                if (bytesWritten - lastUpdateBytes >= threshold || bytesWritten >= effectiveTotal) {
                    lastUpdateBytes = bytesWritten
                    onProgress(bytesWritten, effectiveTotal)
                }
            }
        } else {
            baseBody
        }

        suspend fun putOnce(): Int {
            return executeDavCall(context, config, isTransfer = true) { client, forceClose ->
                val req = Request.Builder()
                    .url(url)
                    .put(requestBody)
                    .header("Overwrite", "T")
                    .withConnectionClose(forceClose)
                    .build()
                client.newCall(req).awaitCancellable().use { it.code }
            }
        }

        try {
            var code = putOnce()
            if (code == 404 || code == 409) {
                val parent = cleanPath.substringBeforeLast("/", "")
                if (parent.isNotEmpty()) {
                    ensureDirectory(context, parent)
                    code = putOnce()
                }
            }
            if (code in 200..299) {
                true
            } else if (code == 401) {
                throw IOException("HTTP 401: Неверный логин или пароль KaraDAV")
            } else {
                Log.e(TAG, "Upload failed ($cleanPath): HTTP $code")
                throw IOException("Ошибка загрузки $cleanPath: HTTP $code")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Upload error ($cleanPath)", e)
            throw e
        }
    }

    suspend fun uploadJson(context: Context, remotePath: String, json: String): Boolean = withContext(Dispatchers.IO) {
        val config = getConfig(context)
        if (!config.isConfigured) return@withContext false
        val cleanPath = normalizePath(remotePath)
        val url = buildUrl(config, cleanPath, isCollection = false)
        val mediaType = "application/json; charset=utf-8".toMediaType()

        suspend fun putOnce(): Int {
            return executeDavCall(context, config, fastMetadata = true) { client, forceClose ->
                val body = json.toByteArray(StandardCharsets.UTF_8).toRequestBody(mediaType)
                val req = Request.Builder()
                    .url(url)
                    .put(body)
                    .header("Overwrite", "T")
                    .withConnectionClose(forceClose)
                    .build()
                client.newCall(req).awaitCancellable().use { it.code }
            }
        }

        try {
            var code = putOnce()
            if (code == 404 || code == 409) {
                val parent = cleanPath.substringBeforeLast("/", "")
                if (parent.isNotEmpty()) {
                    ensureDirectory(context, parent)
                    code = putOnce()
                }
            }
            if (code in 200..299) {
                true
            } else {
                Log.e(TAG, "uploadJson failed ($cleanPath): HTTP $code")
                false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "uploadJson error ($cleanPath)", e)
            false
        }
    }

    suspend fun deleteFile(context: Context, remotePath: String): Boolean = withContext(Dispatchers.IO) {
        val config = getConfig(context)
        if (!config.isConfigured) return@withContext false
        val cleanPath = normalizePath(remotePath)
        val url = buildUrl(config, cleanPath, isCollection = false)

        try {
            executeDavCall(context, config) { client, forceClose ->
                val req = Request.Builder()
                    .url(url)
                    .delete()
                    .withConnectionClose(forceClose)
                    .build()
                client.newCall(req).awaitCancellable().use { resp ->
                    resp.code in listOf(200, 202, 204, 404)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Delete error ($cleanPath)", e)
            false
        }
    }

    // ==================== WebDAV XML Parser ====================

    private fun parsePropfindResponse(
        xml: String,
        config: KaraDavConfig,
        requestedFolder: String?
    ): List<ResourceItem> {
        if (xml.isBlank()) return emptyList()
        val baseHttpUrl = normalizeServerUrl(config.serverUrl).toHttpUrlOrNull()
        val basePathRaw = baseHttpUrl?.encodedPath?.let { percentDecode(it) }?.let { normalizePath(it) } ?: "/"
        val basePrefix = if (basePathRaw == "/") "" else basePathRaw
        val normalizedQueryFolder = requestedFolder?.let { normalizePath(it) }

        val result = mutableListOf<ResourceItem>()

        val factory = XmlPullParserFactory.newInstance().apply {
            isNamespaceAware = true
        }
        val parser = factory.newPullParser()
        try {
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        } catch (_: Exception) {
        }
        parser.setInput(StringReader(xml))

        var inResponse = false
        var inPropstat = false
        var inProp = false
        var inResourceType = false

        var href = ""
        var propstatStatus = ""
        var displayName = ""
        var contentLength: Long? = null
        var lastModified = ""
        var etag = ""
        var isCollection = false

        // Track current winning propstat values
        var curDisplayName = ""
        var curContentLength: Long? = null
        var curLastModified = ""
        var curEtag = ""
        var curIsCollection = false

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            val localName = parser.name?.lowercase()
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    when (localName) {
                        "response" -> {
                            inResponse = true
                            inPropstat = false
                            inProp = false
                            inResourceType = false
                            propstatStatus = ""
                            href = ""
                            displayName = ""
                            contentLength = null
                            lastModified = ""
                            etag = ""
                            isCollection = false
                        }
                        "propstat" -> if (inResponse) {
                            inPropstat = true
                            propstatStatus = ""
                            curDisplayName = ""
                            curContentLength = null
                            curLastModified = ""
                            curEtag = ""
                            curIsCollection = false
                        }
                        "prop" -> if (inPropstat) {
                            inProp = true
                        }
                        "resourcetype" -> if (inProp) {
                            inResourceType = true
                        }
                        "collection" -> if (inResourceType) {
                            curIsCollection = true
                        }
                        "href" -> if (inResponse && !inPropstat) {
                            href = parser.nextText().trim()
                        }
                        "status" -> if (inPropstat && !inProp) {
                            propstatStatus = parser.nextText().trim()
                        }
                        "displayname" -> if (inProp) {
                            curDisplayName = parser.nextText().trim()
                        }
                        "getcontentlength" -> if (inProp) {
                            curContentLength = parser.nextText().trim().toLongOrNull()
                        }
                        "getlastmodified" -> if (inProp) {
                            curLastModified = parser.nextText().trim()
                        }
                        "getetag" -> if (inProp) {
                            curEtag = parser.nextText().trim().trim('"')
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (localName) {
                        "resourcetype" -> inResourceType = false
                        "prop" -> inProp = false
                        "propstat" -> {
                            if (inPropstat) {
                                val statusOk = propstatStatus.isBlank() || propstatStatus.contains(" 200 ")
                                if (statusOk) {
                                    if (curDisplayName.isNotEmpty()) displayName = curDisplayName
                                    if (curContentLength != null) contentLength = curContentLength
                                    if (curLastModified.isNotEmpty()) lastModified = curLastModified
                                    if (curEtag.isNotEmpty()) etag = curEtag
                                    if (curIsCollection) isCollection = true
                                }
                                inPropstat = false
                            }
                        }
                        "response" -> {
                            if (inResponse && href.isNotEmpty()) {
                                val logicalPath = hrefToLogicalPath(href, basePrefix)
                                val isSelf = normalizedQueryFolder != null && logicalPath == normalizedQueryFolder
                                if (!isSelf && logicalPath != "/") {
                                    val fallbackName = logicalPath.substringAfterLast('/').ifEmpty { "root" }
                                    val cleanDisplayName = displayName.trimEnd('/').substringAfterLast('/').trim()
                                    val finalName = cleanDisplayName.ifBlank { fallbackName }
                                    val modString = lastModified.ifBlank { etag }
                                    result.add(
                                        ResourceItem(
                                            name = finalName,
                                            type = if (isCollection) "dir" else "file",
                                            path = logicalPath,
                                            size = contentLength,
                                            modified = modString.ifBlank { null }
                                        )
                                    )
                                }
                            }
                            inResponse = false
                            inPropstat = false
                            inProp = false
                            inResourceType = false
                        }
                    }
                }
            }
            eventType = parser.next()
        }

        return result
    }

    private fun hrefToLogicalPath(rawHref: String, basePrefix: String): String {
        var pathPart = rawHref.trim()
        val schemeIdx = pathPart.indexOf("://")
        if (schemeIdx > 0) {
            val afterScheme = pathPart.substring(schemeIdx + 3)
            val slashIdx = afterScheme.indexOf('/')
            pathPart = if (slashIdx >= 0) afterScheme.substring(slashIdx) else "/"
        }
        val qIdx = pathPart.indexOf('?')
        if (qIdx >= 0) pathPart = pathPart.substring(0, qIdx)
        val fIdx = pathPart.indexOf('#')
        if (fIdx >= 0) pathPart = pathPart.substring(0, fIdx)

        var decoded = normalizePath(percentDecode(pathPart))
        if (basePrefix.isNotEmpty() && decoded.startsWith(basePrefix, ignoreCase = true)) {
            val rest = decoded.substring(basePrefix.length)
            if (rest.isEmpty() || rest.startsWith("/")) {
                decoded = normalizePath(rest)
            }
        }
        return decoded
    }

    /**
     * Percent-decode UTF-8 bytes without turning '+' into space (unlike URLDecoder).
     */
    private fun percentDecode(input: String): String {
        val bytes = java.io.ByteArrayOutputStream(input.length)
        var i = 0
        while (i < input.length) {
            val c = input[i]
            if (c == '%' && i + 2 < input.length) {
                val hex = input.substring(i + 1, i + 3)
                val value = hex.toIntOrNull(16)
                if (value != null) {
                    bytes.write(value)
                    i += 3
                    continue
                }
            }
            val utf8 = c.toString().toByteArray(StandardCharsets.UTF_8)
            bytes.write(utf8)
            i++
        }
        return String(bytes.toByteArray(), StandardCharsets.UTF_8)
    }

    // ==================== HTTP Digest Auth (RFC 2617 / 7616) ====================

    private data class DigestChallenge(
        val realm: String,
        val nonce: String,
        val qop: String?,
        val opaque: String?,
        val algorithm: String
    )

    private fun parseDigestChallenge(header: String): DigestChallenge? {
        val body = header.trim().removePrefix("Digest").removePrefix("digest").trim()
        val params = mutableMapOf<String, String>()
        val regex = Regex("""([a-zA-Z0-9_-]+)\s*=\s*(?:"([^"]*)"|([^,\s]+))""")
        for (match in regex.findAll(body)) {
            val key = match.groupValues[1].lowercase()
            val value = match.groupValues[2].ifEmpty { match.groupValues[3] }
            params[key] = value
        }
        val realm = params["realm"] ?: return null
        val nonce = params["nonce"] ?: return null
        val rawQop = params["qop"]?.split(',')?.map { it.trim().lowercase() }
        val qop = when {
            rawQop == null -> null
            "auth" in rawQop -> "auth"
            else -> rawQop.firstOrNull()
        }
        val algorithm = params["algorithm"] ?: "MD5"
        return DigestChallenge(
            realm = realm,
            nonce = nonce,
            qop = qop,
            opaque = params["opaque"],
            algorithm = algorithm
        )
    }

    private fun buildDigestHeader(
        challenge: DigestChallenge,
        method: String,
        uri: String,
        username: String,
        password: String
    ): String {
        val algoName = when {
            challenge.algorithm.startsWith("SHA-256", ignoreCase = true) -> "SHA-256"
            else -> "MD5"
        }
        val cnonceBytes = ByteArray(8)
        SecureRandom().nextBytes(cnonceBytes)
        val cnonce = cnonceBytes.joinToString("") { "%02x".format(it) }
        val nc = String.format("%08x", digestNonceCounter.incrementAndGet())

        var ha1 = hashHex(algoName, "$username:${challenge.realm}:$password")
        if (challenge.algorithm.endsWith("-sess", ignoreCase = true)) {
            ha1 = hashHex(algoName, "$ha1:${challenge.nonce}:$cnonce")
        }
        val ha2 = hashHex(algoName, "$method:$uri")

        val responseHash = if (challenge.qop != null) {
            hashHex(algoName, "$ha1:${challenge.nonce}:$nc:$cnonce:${challenge.qop}:$ha2")
        } else {
            hashHex(algoName, "$ha1:${challenge.nonce}:$ha2")
        }

        val sb = StringBuilder()
        sb.append("""Digest username="${escapeQuotes(username)}", """)
        sb.append("""realm="${escapeQuotes(challenge.realm)}", """)
        sb.append("""nonce="${escapeQuotes(challenge.nonce)}", """)
        sb.append("""uri="${escapeQuotes(uri)}", """)
        sb.append("""algorithm=${challenge.algorithm}, """)
        if (challenge.qop != null) {
            sb.append("""qop=${challenge.qop}, nc=$nc, cnonce="$cnonce", """)
        }
        if (!challenge.opaque.isNullOrEmpty()) {
            sb.append("""opaque="${escapeQuotes(challenge.opaque)}", """)
        }
        sb.append("""response="$responseHash"""")
        return sb.toString()
    }

    private fun escapeQuotes(s: String): String = s.replace("\"", "\\\"")

    private fun hashHex(algorithm: String, input: String): String {
        val digest = MessageDigest.getInstance(algorithm).digest(input.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    // ==================== Credential Encryption (Android Keystore) ====================

    private fun getOrCreateAesKey(): SecretKey? {
        return try {
            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val existing = keyStore.getKey(KEYSTORE_ALIAS, null) as? SecretKey
            if (existing != null) return existing

            val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            val spec = KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGen.init(spec)
            keyGen.generateKey()
        } catch (e: Exception) {
            Log.w(TAG, "AndroidKeyStore unavailable for KaraDAV credential encryption: ${e.message}")
            null
        }
    }

    private fun encryptPassword(plain: String): String? {
        val key = getOrCreateAesKey() ?: return null
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
            val combined = ByteArray(1 + iv.size + encrypted.size)
            combined[0] = iv.size.toByte()
            System.arraycopy(iv, 0, combined, 1, iv.size)
            System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)
            Base64.encodeToString(combined, Base64.NO_WRAP)
        } catch (e: Exception) {
            Log.w(TAG, "Failed encrypting KaraDAV password", e)
            null
        }
    }

    private fun decryptPassword(encoded: String?): String? {
        if (encoded.isNullOrBlank()) return null
        val key = getOrCreateAesKey() ?: return null
        return try {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            if (combined.size < 2) return null
            val ivLen = combined[0].toInt() and 0xFF
            if (ivLen <= 0 || 1 + ivLen >= combined.size) return null
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val cipherBytes = combined.copyOfRange(1 + ivLen, combined.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8)
        } catch (e: Exception) {
            Log.w(TAG, "Failed decrypting KaraDAV password", e)
            null
        }
    }
}
