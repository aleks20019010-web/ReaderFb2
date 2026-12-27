package com.nightread.app.data

import android.content.Context
import android.util.Log
import com.nightread.app.service.NewCoverExtractor
import com.nightread.app.service.Fb2Parser
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okio.buffer
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

object YandexDiskManager {


    suspend fun getFolders(
        context: Context,
        path: String = "/",
        throwOnError: Boolean = false
    ): List<ResourceItem> {
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val token = getToken(context)
                ?: if (throwOnError) throw IllegalStateException("Требуется авторизация Яндекс Диска") else return@withContext emptyList()
            val authHeader = "OAuth $token"
            val cleanPath = normalizePath(path)
            Log.d(TAG, "getFolders: Requesting path='$cleanPath'. Prefix 'disk:' removed.")

            val maskedToken = if (token.length > 8) "${token.take(4)}...${token.takeLast(4)}" else "***"
            Log.d(TAG, "getFolders Auth Header: 'OAuth $maskedToken' (Length: ${token.length})")

            try {
                val response = metadataApi.getResource(authHeader, cleanPath, limit = 500)
                Log.d(TAG, "getFolders API Response: Code 200 (Success) for path='$cleanPath'")
                response.embedded?.items?.filter { it.type == "dir" } ?: emptyList()
            } catch (e: CancellationException) {
                throw e
            } catch (e: retrofit2.HttpException) {
                val code = e.code()
                val errorBody = e.response()?.errorBody()?.string()
                Log.e(TAG, "getFolders API Error: Code $code, Message: ${e.message()}, Body: $errorBody")
                if (code == 401) {
                    Log.e(TAG, "Token expired/invalid. Clearing token.")
                    clearToken(context)
                }
                if (throwOnError) throw e
                emptyList()
            } catch (e: Exception) {
                Log.e(TAG, "getFolders Connection/Parsing Error: ${e.message}", e)
                if (throwOnError) throw e
                emptyList()
            }
        }
    }

    fun normalizePath(path: String): String {
        var p = path.trim()
        if (p.startsWith("disk:")) {
            p = p.substringAfter("disk:")
        }
        if (p.isEmpty()) return "/"
        if (!p.startsWith("/")) {
            p = "/$p"
        }
        while (p.endsWith("/") && p != "/") {
            p = p.substring(0, p.length - 1)
        }
        Log.d(TAG, "normalizePath: input='$path' -> normalized='$p'")
        return p
    }

    fun getSyncFolder(context: Context): String {
        val syncPrefs = com.nightread.app.core.preferences.SyncPreferences(context)
        return normalizePath(syncPrefs.syncFolder)
    }

    fun setSyncFolder(context: Context, folder: String) {
        val syncPrefs = com.nightread.app.core.preferences.SyncPreferences(context)
        syncPrefs.syncFolder = normalizePath(folder)
    }

    private const val TAG = "YandexDiskManager"
    private const val PREFS_NAME = "yandex_prefs"
    private const val KEY_TOKEN = "oauth_token"
    private const val BASE_URL = "https://cloud-api.yandex.net/"

    // Placeholder Client ID for Yandex OAuth. Users can replace this with their own.
    const val CLIENT_ID = "bfdea73d1e6242ba826f15d9d0374005"

    val moshi = Moshi.Builder()
        .add(KotlinJsonAdapterFactory())
        .build()

    @Volatile
    private var appContextRef: Context? = null

    private data class CachedDnsEntry(
        val addresses: List<java.net.InetAddress>,
        val resolvedAtMs: Long
    )

    private val dnsCache = java.util.concurrent.ConcurrentHashMap<String, CachedDnsEntry>()
    private const val DNS_CACHE_TTL_MS = 60L * 60L * 1000L

    private val resilientDns = object : okhttp3.Dns {
        override fun lookup(hostname: String): List<java.net.InetAddress> {
            val now = System.currentTimeMillis()
            // 1. Standard system DNS lookup
            try {
                val resolved = okhttp3.Dns.SYSTEM.lookup(hostname)
                if (resolved.isNotEmpty()) {
                    dnsCache[hostname] = CachedDnsEntry(resolved, now)
                    return resolved
                }
            } catch (firstErr: java.net.UnknownHostException) {
                Log.w(TAG, "Primary DNS lookup failed for $hostname: ${firstErr.message}")
            }

            // 2. Explicit lookup via ConnectivityManager active network immediately (helps on VPN/Android 12+ standby)
            val ctx = appContextRef
            if (ctx != null) {
                try {
                    val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                    val activeNet = cm?.activeNetwork
                    if (activeNet != null) {
                        val viaActive = activeNet.getAllByName(hostname).toList()
                        if (viaActive.isNotEmpty()) {
                            dnsCache[hostname] = CachedDnsEntry(viaActive, now)
                            Log.d(TAG, "DNS resolved $hostname via activeNetwork fallback")
                            return viaActive
                        }
                    }
                } catch (netErr: Exception) {
                    Log.w(TAG, "Active network DNS lookup failed for $hostname: ${netErr.message}")
                }
            }

            // 3. Last-known good cached address (up to 60 min) to survive temporary DNS stalls without blocking
            val cached = dnsCache[hostname]
            if (cached != null && cached.addresses.isNotEmpty() && (now - cached.resolvedAtMs) <= DNS_CACHE_TTL_MS) {
                Log.w(TAG, "Using cached DNS entry for $hostname (age=${(now - cached.resolvedAtMs) / 1000}s)")
                return cached.addresses
            }

            // 4. Single brief retry when no cache entry is available (e.g., cold radio wakeup)
            try {
                Thread.sleep(200L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            try {
                val retried = okhttp3.Dns.SYSTEM.lookup(hostname)
                if (retried.isNotEmpty()) {
                    dnsCache[hostname] = CachedDnsEntry(retried, System.currentTimeMillis())
                    return retried
                }
            } catch (retryErr: java.net.UnknownHostException) {
                Log.w(TAG, "Retry DNS lookup failed for $hostname: ${retryErr.message}")
            }

            throw java.net.UnknownHostException("Unable to resolve host \"$hostname\"")
        }
    }

    private val fastDns = object : okhttp3.Dns {
        override fun lookup(hostname: String): List<java.net.InetAddress> {
            val now = System.currentTimeMillis()
            try {
                val resolved = okhttp3.Dns.SYSTEM.lookup(hostname)
                if (resolved.isNotEmpty()) {
                    dnsCache[hostname] = CachedDnsEntry(resolved, now)
                    return resolved
                }
            } catch (firstErr: java.net.UnknownHostException) {
                Log.w(TAG, "Fast DNS lookup failed for $hostname: ${firstErr.message}")
            }

            val ctx = appContextRef
            if (ctx != null) {
                try {
                    val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                    val activeNet = cm?.activeNetwork
                    if (activeNet != null) {
                        val viaActive = activeNet.getAllByName(hostname).toList()
                        if (viaActive.isNotEmpty()) {
                            dnsCache[hostname] = CachedDnsEntry(viaActive, now)
                            return viaActive
                        }
                    }
                } catch (netErr: Exception) {
                    Log.w(TAG, "Fast DNS activeNetwork lookup failed for $hostname: ${netErr.message}")
                }
            }

            val cached = dnsCache[hostname]
            if (cached != null && cached.addresses.isNotEmpty() && (now - cached.resolvedAtMs) <= DNS_CACHE_TTL_MS) {
                return cached.addresses
            }

            throw java.net.UnknownHostException("Unable to resolve host \"$hostname\"")
        }
    }

    private val okHttpClient = OkHttpClient.Builder()
        .connectionPool(okhttp3.ConnectionPool(8, 30, TimeUnit.SECONDS))
        .protocols(listOf(okhttp3.Protocol.HTTP_2, okhttp3.Protocol.HTTP_1_1))
        .dns(resilientDns)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.MINUTES)
        .retryOnConnectionFailure(true)
        .eventListenerFactory(SyncCancellationManager.newOkHttpEventListenerFactory())
        .addInterceptor { chain ->
            if (SyncCancellationManager.isCancelled()) {
                throw java.io.IOException("Синхронизация отменена")
            }
            chain.proceed(chain.request())
        }
        .build()

    private val metadataOkHttpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .callTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    private val profileOkHttpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .dns(fastDns)
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    val api: YandexDiskApi by lazy {
        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(YandexDiskApi::class.java)
    }

    val profileApi: YandexDiskApi by lazy {
        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(profileOkHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(YandexDiskApi::class.java)
    }

    private val metadataApi: YandexDiskApi by lazy {
        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(metadataOkHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(YandexDiskApi::class.java)
    }

    /**
     * Helper to compute SHA-1 of the FB2 content (unzipped if necessary)
     */
    fun computeSha1FromContent(file: File): String? {
        return Sha1Helper.computeSha1FromContent(file)
    }

    /**
     * Checks if user has authorized Yandex Disk
     */
    fun isAuthorized(context: Context): Boolean {
        return !getToken(context).isNullOrBlank()
    }

    /**
     * Gets the stored OAuth Token
     */
    fun getToken(context: Context): String? {
        appContextRef = context.applicationContext
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_TOKEN, null)
    }

    /**
     * Saves the Yandex Disk OAuth Token
     */
    fun saveToken(context: Context, token: String) {
        appContextRef = context.applicationContext
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_TOKEN, token).apply()
        Log.d(TAG, "Yandex Disk OAuth Token saved successfully.")
        runCatching {
            if (SettingsManager.isAutoSyncEnabled(context)) {
                com.nightread.app.service.AutoSyncScheduler.scheduleAutoSync(
                    context = context,
                    forceReplace = true,
                    targetProvider = SyncProvider.YANDEX_DISK,
                    resetFromUserChange = false
                )
            }
        }
    }

    /**
     * Clears Yandex Disk authorization
     */
    fun clearToken(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().remove(KEY_TOKEN).apply()
        Log.d(TAG, "Yandex Disk OAuth Token cleared.")
    }

    /**
     * Fetches general disk info from Yandex Disk API
     */
    suspend fun getDiskInfo(context: Context): DiskInfoResponse = withContext(Dispatchers.IO) {
        val token = getToken(context) ?: throw IllegalStateException("Not authorized")
        try {
            retryWithDelay(maxAttempts = 2, initialDelayMs = 500) {
                metadataApi.getDiskInfo("OAuth $token")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: retrofit2.HttpException) {
            if (e.code() == 401) {
                Log.e("AUTH_ERROR", "getDiskInfo: Token is invalid/expired. Clearing token.")
                clearToken(context)
            }
            throw e
        } catch (e: Exception) {
            Log.e("AUTH_ERROR", "getDiskInfo: API call failed.", e)
            throw e
        }
    }

    /**
     * Проверяет токен перед сохранением, запрашивая информацию о диске.
     * Возвращает Pair(успех, понятная ошибка при неудаче).
     */
    suspend fun connectWithError(context: Context, token: String): Pair<Boolean, String?> = withContext(Dispatchers.IO) {
        try {
            val authHeader = "OAuth $token"
            Log.d("AUTH_ERROR", "connect: Validating received token...")
            retryWithDelay(maxAttempts = 2, initialDelayMs = 500) {
                metadataApi.getDiskInfo(authHeader)
            }
            saveToken(context, token)
            Log.d("AUTH_ERROR", "connect: Token successfully validated and saved.")
            true to null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("AUTH_ERROR", "connect: Validation failed for token. Token NOT saved.", e)
            false to SyncErrorHandler.getUserFriendlyMessage(e)
        }
    }

    /**
     * Проверяет токен перед сохранением, запрашивая информацию о диске.
     * Возвращает true, если токен валидный и подключение успешно.
     */
    suspend fun connect(context: Context, token: String): Boolean {
        return connectWithError(context, token).first
    }

    /**
     * Creates folders on Yandex Disk if they don't already exist
     */
    private suspend fun initDirectories(authHeader: String, syncFolder: String) {
        val cleanSyncFolder = normalizePath(syncFolder)
        val progressFolder = normalizePath("$cleanSyncFolder/Progress")
        val segments = progressFolder.split('/').filter { it.isNotEmpty() }
        var current = ""
        for (segment in segments) {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            current += "/$segment"
            try {
                val resp = metadataApi.createDirectory(authHeader, current)
                Log.d(TAG, "Directory create status=${resp.code()}: $current")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "Directory already exists or could not be created: $current. Error: ${e.message}")
            }
        }
    }

    suspend fun resolveCaseInsensitivePath(context: Context, path: String): String {
        val token = getToken(context) ?: return path
        val authHeader = "OAuth $token"

        val cleanPath = normalizePath(path)
        Log.d(TAG, "resolveCaseInsensitivePath: input='$path' -> cleanPath='$cleanPath'")
        val existsStatus = checkPathExists(context, authHeader, cleanPath)
        if (existsStatus == PathCheckStatus.EXISTS) {
            Log.d(TAG, "resolveCaseInsensitivePath: Path '$cleanPath' exists as-is.")
            return cleanPath
        }
        if (existsStatus == PathCheckStatus.ERROR) {
            Log.w(TAG, "resolveCaseInsensitivePath: Network/auth error checking '$cleanPath', skipping segment walk.")
            return cleanPath
        }

        Log.d(TAG, "resolveCaseInsensitivePath: Path '$cleanPath' does not exist as-is (404). Resolving case-insensitively.")
        val parts = cleanPath.split("/").filter { it.isNotEmpty() }
        if (parts.isEmpty()) return "/"

        var currentPath = "/"
        for (part in parts) {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            try {
                Log.d(TAG, "resolveCaseInsensitivePath: Resolving part '$part' in currentPath='$currentPath'")
                val response = profileApi.getResource(
                    token = authHeader,
                    path = currentPath,
                    limit = 500,
                    fields = "_embedded.items.name,_embedded.items.type,_embedded.items.path"
                )
                Log.d(TAG, "resolveCaseInsensitivePath API Response: Code 200 (OK)")
                val dirs = response.embedded?.items?.filter { it.type == "dir" } ?: emptyList()
                val matchingDir = dirs.find { it.name.equals(part, ignoreCase = true) }
                if (matchingDir != null) {
                    val rawMatchingPath = matchingDir.path ?: "$currentPath/${matchingDir.name}"
                    currentPath = normalizePath(rawMatchingPath)
                } else {
                    currentPath = if (currentPath == "/") "/$part" else "$currentPath/$part"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: retrofit2.HttpException) {
                Log.e(TAG, "resolveCaseInsensitivePath API Error: Code ${e.code()}, Body: ${e.response()?.errorBody()?.string()}")
                if (e.code() == 401) {
                    clearToken(context)
                    throw e
                }
                currentPath = if (currentPath == "/") "/$part" else "$currentPath/$part"
            } catch (e: Exception) {
                Log.e(TAG, "resolveCaseInsensitivePath Error resolving path part: $part in $currentPath", e)
                return cleanPath
            }
        }
        val finalPath = normalizePath(currentPath)
        Log.d(TAG, "resolveCaseInsensitivePath: Resolved path from '$path' to '$finalPath'")
        return finalPath
    }

    private enum class PathCheckStatus { EXISTS, NOT_FOUND, ERROR }

    private suspend fun checkPathExists(context: Context, authHeader: String, path: String): PathCheckStatus {
        val cleanPath = normalizePath(path)
        return try {
            Log.d(TAG, "checkPathExists: Checking cleanPath='$cleanPath'")
            profileApi.getResource(authHeader, cleanPath, limit = 1, fields = "type")
            Log.d(TAG, "checkPathExists: Path '$cleanPath' exists (Code 200)")
            PathCheckStatus.EXISTS
        } catch (e: CancellationException) {
            throw e
        } catch (e: retrofit2.HttpException) {
            Log.d(TAG, "checkPathExists: Path '$cleanPath' HTTP ${e.code()}")
            if (e.code() == 401) {
                clearToken(context)
                throw e
            }
            if (e.code() == 404) PathCheckStatus.NOT_FOUND else PathCheckStatus.ERROR
        } catch (e: Exception) {
            Log.d(TAG, "checkPathExists: Path '$cleanPath' failed: ${e.message}")
            PathCheckStatus.ERROR
        }
    }

    private suspend fun <T> retryWithDelay(
        maxAttempts: Int = 3,
        initialDelayMs: Long = 1000,
        backoffFactor: Double = 2.0,
        block: suspend () -> T
    ): T {
        var currentDelay = initialDelayMs
        var lastException: Throwable? = null
        for (attempt in 1..maxAttempts) {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            try {
                return block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: retrofit2.HttpException) {
                if (e.code() == 401 || e.code() == 403 || e.code() == 404) {
                    throw e
                }
                lastException = e
                Log.w(TAG, "Attempt $attempt failed (HTTP ${e.code()}): ${e.message}. Retrying in ${currentDelay}ms...")
                if (attempt < maxAttempts) {
                    kotlinx.coroutines.delay(currentDelay)
                    currentDelay = (currentDelay * backoffFactor).toLong()
                }
            } catch (e: Exception) {
                lastException = e
                Log.w(TAG, "Attempt $attempt failed: ${e.message}. Retrying in ${currentDelay}ms...")
                if (attempt < maxAttempts) {
                    kotlinx.coroutines.delay(currentDelay)
                    currentDelay = (currentDelay * backoffFactor).toLong()
                }
            }
        }
        throw lastException ?: Exception("Unknown error in retry")
    }

    suspend fun getAllFilesFromFolder(
        context: Context?,
        authHeader: String,
        path: String,
        onProgress: ((String) -> Unit)? = null,
        throwOnError: Boolean = false,
        fastMode: Boolean = false
    ): List<ResourceItem> {
        val items = mutableListOf<ResourceItem>()
        var nextUrl: String? = null
        var offset = 0
        val limit = 100 // Safe, standard limit that Yandex definitely supports
        var hasMore = true
        var page = 1
        val maxPages = 2000
        val seenNextUrls = HashSet<String>()
        val seenOffsets = HashSet<Int>()
        val activeApi = if (fastMode) profileApi else metadataApi
        val maxAttempts = if (fastMode) 1 else 3

        val cleanPath = normalizePath(path)
        Log.d(TAG, "getAllFilesFromFolder: Starting listing for path='$cleanPath' (fastMode=$fastMode). Prefix 'disk:' removed.")

        while (hasMore) {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            if (page > maxPages) {
                Log.w(TAG, "getAllFilesFromFolder: Reached safety page cap ($maxPages) for '$cleanPath', stopping pagination.")
                break
            }

            val response: ResourceResponse? = try {
                retryWithDelay(maxAttempts = maxAttempts, initialDelayMs = 1500) {
                    if (!nextUrl.isNullOrBlank()) {
                        Log.d(TAG, "getAllFilesFromFolder: Fetching page $page via _links.next: $nextUrl")
                        activeApi.getResourcesByUrl(authHeader, nextUrl!!)
                    } else {
                        Log.d(TAG, "getAllFilesFromFolder: Fetching page $page via path: $cleanPath, limit=$limit, offset=$offset")
                        activeApi.getResource(authHeader, cleanPath, limit = limit, offset = offset)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: retrofit2.HttpException) {
                val code = e.code()
                val errorBody = e.response()?.errorBody()?.string()
                Log.e(TAG, "getAllFilesFromFolder HTTP Error: Code $code, Body: $errorBody", e)
                if (code == 401 && context != null) {
                    Log.e(TAG, "getAllFilesFromFolder: Token expired/invalid. Clearing token.")
                    clearToken(context)
                }
                if (throwOnError && code != 404) {
                    throw e
                }
                null
            } catch (e: Exception) {
                Log.e(TAG, "getAllFilesFromFolder Error: ${e.message}", e)
                if (throwOnError) {
                    throw e
                }
                null
            }

            if (response == null) {
                Log.e(TAG, "getAllFilesFromFolder: Failed to load page $page after retries. Stopping pagination.")
                hasMore = false
                break
            }

            val embedded = response.embedded
            val pageItems = embedded?.items ?: emptyList()
            Log.d(TAG, "getAllFilesFromFolder: Page $page fetched, received ${pageItems.size} items from API (before filtering).")

            if (pageItems.isEmpty()) {
                Log.d(TAG, "getAllFilesFromFolder: Page $page is empty. Stopping pagination.")
                hasMore = false
            } else {
                val fileItems = pageItems.filter { it.type == "file" }
                items.addAll(fileItems)
                offset += pageItems.size

                val total = embedded?.total ?: 0
                Log.d(TAG, "getAllFilesFromFolder: Added ${fileItems.size} files. Total gathered so far: ${items.size}. Total files in folder: $total")

                if (total > 0) {
                    onProgress?.invoke("Загрузка файлов из облака: получено ${items.size} из $total...")
                } else {
                    onProgress?.invoke("Загрузка файлов из облака: получено ${items.size}...")
                }

                // Retrieve _links.next link if available
                val nextLinkObj = response.links?.get("next") ?: embedded?.links?.get("next")
                val candidateNextUrl = nextLinkObj?.href

                if (!candidateNextUrl.isNullOrBlank() && seenNextUrls.add(candidateNextUrl)) {
                    nextUrl = candidateNextUrl
                    page++
                    hasMore = true
                } else {
                    // Fallback pagination when _links.next is missing or already seen
                    nextUrl = null
                    val returnedLimit = embedded?.limit ?: limit
                    hasMore = if (total > 0) {
                        offset < total
                    } else {
                        pageItems.size >= returnedLimit
                    }
                    if (hasMore && !seenOffsets.add(offset)) {
                        Log.w(TAG, "getAllFilesFromFolder: Detected repeated offset=$offset, stopping pagination.")
                        hasMore = false
                    }
                    if (hasMore) {
                        page++
                    }
                }
            }
        }
        
        Log.d(TAG, "getAllFilesFromFolder: Completed. Total files found: ${items.size}.")
        return items
    }

    suspend fun downloadFileToTemp(context: Context, path: String, tempFile: File): Boolean = withContext(Dispatchers.IO) {
        val token = getToken(context) ?: return@withContext false
        val authHeader = "OAuth $token"
        val cleanPath = normalizePath(path)
        try {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            Log.d(TAG, "downloadFileToTemp: Downloading cleanPath='$cleanPath'")
            val linkResponse = api.getDownloadLink(authHeader, cleanPath)
            val responseBody = api.downloadFile(linkResponse.href)
            tempFile.outputStream().use { output ->
                responseBody.byteStream().use { input ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                    }
                }
            }
            Log.d(TAG, "downloadFileToTemp successful for: $cleanPath")
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: retrofit2.HttpException) {
            Log.e(TAG, "downloadFileToTemp failed with HTTP error: Code ${e.code()}. Body: ${e.response()?.errorBody()?.string()}", e)
            if (e.code() == 401) {
                clearToken(context)
            }
            false
        } catch (e: Exception) {
            Log.e(TAG, "downloadFileToTemp failed for path: $cleanPath", e)
            false
        }
    }

    suspend fun uploadBook(context: Context, cleanPath: String, file: File): Boolean = withContext(Dispatchers.IO) {
        val token = getToken(context) ?: return@withContext false
        val authHeader = "OAuth $token"
        try {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            val originalName = file.name
            val totalSize = file.length()
            
            val sha1 = if (com.nightread.app.data.EpubIdentifierHelper.isEpub(file)) {
                com.nightread.app.data.EpubIdentifierHelper.getEpubMetadata(file)?.identifier
            } else {
                com.nightread.app.data.Sha1Helper.computeSha1Stream(file.inputStream())
            } ?: com.nightread.app.data.Sha1Helper.computeSha1Stream(file.inputStream())
            
            YandexSyncState.update {
                it.copy(
                    currentFileName = originalName,
                    currentFileBytesTransferred = 0L,
                    currentFileTotalBytes = totalSize
                )
            }

            val linkResponse = api.getUploadLink(authHeader, cleanPath)
            
            val baseBody = file.asRequestBody("application/octet-stream".toMediaType())
            var lastUpdateBytes = 0L
            val updateThreshold = 50 * 1024 // 50 KB
            
            val progressBody = ProgressRequestBody(baseBody) { bytesWritten, total ->
                val currentTotal = if (total > 0) total else totalSize
                if (bytesWritten < lastUpdateBytes) {
                    lastUpdateBytes = 0L
                }
                if (bytesWritten - lastUpdateBytes >= updateThreshold || bytesWritten >= currentTotal) {
                    lastUpdateBytes = bytesWritten
                    YandexSyncState.update {
                        it.copy(
                            currentFileBytesTransferred = bytesWritten,
                            currentFileTotalBytes = currentTotal
                        )
                    }
                }
            }

            val uploadResp = api.uploadFile(linkResponse.href, progressBody)
            if (!uploadResp.isSuccessful) {
                if (uploadResp.code() == 401) clearToken(context)
                Log.e(TAG, "Error uploading book $cleanPath: HTTP ${uploadResp.code()}")
                return@withContext false
            }

            // Получаем метаданные загруженного файла для получения даты модификации
            val metaResponse = api.getResource(authHeader, cleanPath, limit = 1)
            val modified = metaResponse.modified ?: ""
            
            // Сохраняем в кэш
            val db = AppDatabase.getDatabase(context)
            val cache = CloudFileCache(db.cloudFileDao())
            cache.save(sha1, cleanPath, modified, totalSize)
            
            Log.d(TAG, "Uploaded book and cached SHA-1: $cleanPath")
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            Log.e(TAG, "Error uploading book: $cleanPath", e)
            false
        } finally {
            YandexSyncState.update {
                it.copy(
                    currentFileName = null,
                    currentFileBytesTransferred = 0L,
                    currentFileTotalBytes = 0L
                )
            }
        }
    }

    private fun computeSha1(bytes: ByteArray): String {
        val digest = java.security.MessageDigest.getInstance("SHA-1")
        val hash = digest.digest(bytes)
        return hash.joinToString("") { "%02x".format(it) }
    }

    suspend fun pushProgressToCloud(context: Context, sha1: String, progressChar: Int) = withContext(Dispatchers.IO) {
        val syncFolder = getSyncFolder(context)
        val token = getToken(context) ?: return@withContext
        val authHeader = "OAuth $token"
        try {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            val database = AppDatabase.getDatabase(context)
            val book = database.bookDao().getBookBySha1(sha1) ?: return@withContext
            val effectiveChar = maxOf(progressChar, book.currentProgressChar)
            if (effectiveChar <= 0 && book.currentPageIndex <= 0) {
                Log.d(TAG, "Skipping pushProgressToCloud for unstarted book $sha1")
                return@withContext
            }
            val fileName = book.filePath?.let { File(it).name } ?: "${book.title}.fb2"
            val syncKey = SyncKeyHelper.getSyncKey(fileName, sha1)
            val payload = BookReadingStatus.buildCloudPayload(book, syncKey, overrideCharOffset = effectiveChar)
            val progressAdapter = moshi.adapter(BookProgressPayload::class.java)
            val json = progressAdapter.toJson(payload)
            val cloudProgressName = "$syncKey.json"
            val cleanPath = normalizePath("$syncFolder/Progress/$cloudProgressName")
            val link = try {
                api.getUploadLink(authHeader, cleanPath)
            } catch (e: CancellationException) {
                throw e
            } catch (e: retrofit2.HttpException) {
                if (e.code() == 401) {
                    clearToken(context)
                    throw e
                }
                if (e.code() == 404 || e.code() == 409) {
                    Log.d(TAG, "Failed to get upload link (${e.code()}), initializing directories...")
                    initDirectories(authHeader, syncFolder)
                    api.getUploadLink(authHeader, cleanPath)
                } else {
                    throw e
                }
            }
            val uploadResp = api.uploadFile(link.href, json.toByteArray(StandardCharsets.UTF_8).toRequestBody("application/json".toMediaType()))
            if (!uploadResp.isSuccessful) {
                if (uploadResp.code() == 401) clearToken(context)
                throw java.io.IOException("Failed uploading progress for $sha1: HTTP ${uploadResp.code()}")
            }
            Log.d(TAG, "Direct push progress for book $sha1 (key: $syncKey, pct=${payload.progress}%) successful.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to push single progress to cloud", e)
            throw e
        }
    }

    suspend fun downloadProgressFromCloud(context: Context) = withContext(Dispatchers.IO) {
        val token = getToken(context) ?: return@withContext
        val syncFolder = getSyncFolder(context)
        val authHeader = "OAuth $token"
        try {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            val database = AppDatabase.getDatabase(context)
            val progressFolder = "$syncFolder/Progress"
            val progressItems = getAllFilesFromFolder(context, authHeader, progressFolder)
            val progressAdapter = moshi.adapter(BookProgressPayload::class.java)
            val allBooks = database.bookDao().getAllBooksSync()
            val localBooksByKey = HashMap<String, BookEntity>(allBooks.size)
            val localBooksBySha1 = HashMap<String, BookEntity>(allBooks.size)
            for (b in allBooks) {
                val fn = b.filePath?.let { p -> File(p).name } ?: "${b.title}.fb2"
                val key = SyncKeyHelper.getSyncKey(fn, b.sha1)
                if (key.isNotEmpty()) localBooksByKey[key] = b
                if (b.sha1.isNotEmpty()) localBooksBySha1[b.sha1] = b
            }
            val dedupIndex = BookDeduplicationIndex(allBooks)

            for (item in progressItems) {
                currentCoroutineContext().ensureActive()
                if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
                val itemName = item.name ?: ""
                if (itemName.endsWith(".json", ignoreCase = true)) {
                    try {
                        val cleanPath = normalizePath(item.path ?: "$progressFolder/$itemName")
                        val linkResponse = api.getDownloadLink(authHeader, cleanPath)
                        val body = api.downloadFile(linkResponse.href)
                        val jsonStr = body.string()
                        if (!jsonStr.isNullOrBlank()) {
                            val cloudProgress = progressAdapter.fromJson(jsonStr)
                            if (cloudProgress != null) {
                                val localBook = BookReadingStatus.findMatchingLocalBook(
                                    cloud = cloudProgress,
                                    localBooks = allBooks,
                                    bySyncKey = localBooksByKey,
                                    bySha1 = localBooksBySha1,
                                    dedupIndex = dedupIndex
                                )
                                if (localBook != null) {
                                    val resolved = BookReadingStatus.resolveIncomingCloudProgress(localBook, cloudProgress)
                                    if (resolved != null) {
                                        database.bookDao().updateProgressAndPage(
                                            sha1 = localBook.sha1,
                                            charOffset = resolved.charOffset,
                                            pageIndex = resolved.pageIndex,
                                            totalChars = resolved.totalChars,
                                            timestamp = resolved.lastReadTime
                                        )
                                        context.getSharedPreferences("reader_prefs", Context.MODE_PRIVATE)
                                            .edit()
                                            .putInt("book_page_${localBook.sha1}", resolved.pageIndex)
                                            .putInt("book_char_offset_${localBook.sha1}", resolved.charOffset)
                                            .putLong("book_last_timestamp_${localBook.sha1}", resolved.lastReadTime)
                                            .apply()
                                        SafeProgressManager.getInstance(context).saveProgressWithTimestamp(
                                            bookId = localBook.sha1,
                                            pageIndex = resolved.pageIndex,
                                            totalPages = 0,
                                            textOffset = resolved.charOffset,
                                            timestamp = resolved.lastReadTime
                                        )
                                        Log.d(TAG, "Downloaded cloud progress for ${localBook.title}: page=${resolved.pageIndex}, offset=${resolved.charOffset}/${resolved.totalChars}")
                                    }
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "Error downloading individual progress file: $itemName", e)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to download progress from cloud", e)
        }
    }

    suspend fun pushSyncManifestToCloud(
        context: Context,
        existingCloudProgress: Map<String, BookProgressPayload> = emptyMap()
    ): Boolean = withContext(Dispatchers.IO) {
        val syncFolder = getSyncFolder(context)
        val token = getToken(context) ?: return@withContext false
        val authHeader = "OAuth $token"
        try {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            val database = AppDatabase.getDatabase(context)
            val books = database.bookDao().getBooksWithProgressSync()
            val mergedMap = LinkedHashMap<String, BookProgressPayload>(existingCloudProgress)
            for (book in books) {
                if (!BookReadingStatus.hasStartedReading(book)) continue
                val fileName = book.filePath?.let { File(it).name } ?: "${book.title}.fb2"
                val syncKey = SyncKeyHelper.getSyncKey(fileName, book.sha1)
                if (syncKey.isEmpty()) continue
                val existing = mergedMap[syncKey]
                if (BookReadingStatus.shouldUploadLocalProgress(book, existing)) {
                    mergedMap[syncKey] = BookReadingStatus.buildCloudPayload(book, syncKey)
                }
            }
            val items = mergedMap.values.toList()
            val manifest = SyncManifestPayload(version = 1, lastUpdated = System.currentTimeMillis(), items = items)
            val adapter = moshi.adapter(SyncManifestPayload::class.java)
            val json = adapter.toJson(manifest)
            val cleanPath = normalizePath("$syncFolder/sync_index.json")
            val link = try {
                api.getUploadLink(authHeader, cleanPath)
            } catch (e: CancellationException) {
                throw e
            } catch (e: retrofit2.HttpException) {
                if (e.code() == 401) {
                    clearToken(context)
                    return@withContext false
                }
                if (e.code() == 404 || e.code() == 409) {
                    initDirectories(authHeader, syncFolder)
                    api.getUploadLink(authHeader, cleanPath)
                } else {
                    throw e
                }
            }
            val uploadResp = api.uploadFile(link.href, json.toByteArray(StandardCharsets.UTF_8).toRequestBody("application/json".toMediaType()))
            if (!uploadResp.isSuccessful) {
                if (uploadResp.code() == 401) clearToken(context)
                Log.e(TAG, "Failed to push sync manifest: HTTP ${uploadResp.code()}")
                return@withContext false
            }
            Log.d(TAG, "Sync manifest successfully pushed to cloud (${items.size} books).")
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to push sync manifest", e)
            false
        }
    }

    suspend fun fetchSyncManifestFromCloud(context: Context): SyncManifestPayload? = withContext(Dispatchers.IO) {
        val syncFolder = getSyncFolder(context)
        val token = getToken(context) ?: return@withContext null
        val authHeader = "OAuth $token"
        try {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            val cleanPath = normalizePath("$syncFolder/sync_index.json")
            val linkResponse = api.getDownloadLink(authHeader, cleanPath)
            val body = api.downloadFile(linkResponse.href)
            val jsonStr = body.string()
            if (!jsonStr.isNullOrBlank()) {
                val adapter = moshi.adapter(SyncManifestPayload::class.java)
                return@withContext adapter.fromJson(jsonStr)
            }
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "No sync manifest found on cloud or failed to fetch: ${e.message}")
            null
        }
    }

    suspend fun pushAllProgressToCloud(context: Context) = withContext(Dispatchers.IO) {
        val token = getToken(context) ?: return@withContext
        try {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            pushSyncManifestToCloud(context)
            val database = AppDatabase.getDatabase(context)
            val books = database.bookDao().getStartedBookOffsets()
            for (book in books) {
                currentCoroutineContext().ensureActive()
                if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
                pushProgressToCloud(context, book.sha1, book.currentProgressChar)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to push all progress to cloud", e)
        }
    }

    private fun getRandomGradientStartColor(): String {
        val colors = listOf("#E0A96D", "#D4A373", "#CCA43B", "#C5A880", "#B5838D", "#E5989B")
        return colors.random()
    }

    private fun getRandomGradientEndColor(): String {
        val colors = listOf("#201A15", "#432818", "#3D348B", "#6F4E37", "#582F0E", "#6A4C93")
        return colors.random()
    }

    fun saveSyncTimestamp(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putLong("last_sync_time", System.currentTimeMillis()).apply()
    }

    fun getLastSyncTimestamp(context: Context): Long {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong("last_sync_time", 0L)
    }

    suspend fun deleteFile(context: Context, path: String): Boolean = withContext(Dispatchers.IO) {
        val token = getToken(context) ?: return@withContext false
        val authHeader = "OAuth $token"
        val cleanPath = normalizePath(path)
        try {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            Log.d(TAG, "deleteFile: Deleting resource '$cleanPath'")
            val response = api.deleteResource(authHeader, cleanPath, permanently = true)
            if (response.isSuccessful || response.code() == 404) {
                Log.d(TAG, "deleteFile successful: $cleanPath (code=${response.code()})")
                true
            } else {
                Log.e(TAG, "deleteFile failed with code: ${response.code()} for path: $cleanPath")
                false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "deleteFile failed for path: $cleanPath", e)
            false
        }
    }
}

class ProgressRequestBody(
    private val delegate: okhttp3.RequestBody,
    private val onProgress: (bytesWritten: Long, totalBytes: Long) -> Unit
) : okhttp3.RequestBody() {

    override fun contentType(): okhttp3.MediaType? = delegate.contentType()

    override fun contentLength(): Long = try {
        delegate.contentLength()
    } catch (e: java.io.IOException) {
        -1L
    }

    override fun writeTo(sink: okio.BufferedSink) {
        val total = contentLength()
        var bytesWritten = 0L
        
        val countingSink = object : okio.ForwardingSink(sink) {
            override fun write(source: okio.Buffer, byteCount: Long) {
                if (SyncCancellationManager.isCancelled()) {
                    throw java.io.IOException("Upload cancelled by user")
                }
                super.write(source, byteCount)
                bytesWritten += byteCount
                onProgress(bytesWritten, total)
            }
        }
        val bufferedSink = countingSink.buffer()
        delegate.writeTo(bufferedSink)
        bufferedSink.flush()
    }
}
