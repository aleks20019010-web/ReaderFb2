package com.nightread.app.data

import android.content.Context
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * REST-клиент Microsoft Graph OneDrive API с поддержкой чанковой загрузки крупных файлов (>4 МБ),
 * перечисления каталогов с пагинацией и автоматического обновления OAuth-токенов.
 */
object OneDriveManager {
    private const val TAG = "OneDriveManager"
    private const val PREFS_NAME = "onedrive_prefs"
    private const val KEY_SYNC_FOLDER = "sync_folder"
    private const val KEY_LAST_SYNC_TIME = "last_sync_time"

    private const val GRAPH_DRIVE_BASE = "https://graph.microsoft.com/v1.0/me/drive"
    private const val SIMPLE_UPLOAD_LIMIT = 4L * 1024L * 1024L
    private const val CHUNK_SIZE = 320 * 1024 * 10 // 3.2 MiB (multiple of 320 KiB as required by Graph)

    private val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.MINUTES)
            .followRedirects(true)
            .retryOnConnectionFailure(true)
            .eventListenerFactory(SyncCancellationManager.newOkHttpEventListenerFactory())
            .addInterceptor { chain ->
                if (SyncCancellationManager.isCancelled()) {
                    throw IOException("Синхронизация отменена")
                }
                chain.proceed(chain.request())
            }
            .build()
    }

    fun isAuthorized(context: Context): Boolean =
        CloudOAuthHelper.hasToken(context, SyncProvider.ONEDRIVE)

    fun clearAuth(context: Context) {
        CloudOAuthHelper.clearAuth(context, SyncProvider.ONEDRIVE)
    }

    fun normalizePath(path: String): String {
        var p = path.trim().replace('\\', '/')
        if (p.isEmpty()) return "/"
        if (!p.startsWith("/")) p = "/$p"
        p = p.replace(Regex("/+"), "/")
        while (p.endsWith("/") && p != "/") {
            p = p.substring(0, p.length - 1)
        }
        return p
    }

    fun getSyncFolder(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return normalizePath(prefs.getString(KEY_SYNC_FOLDER, "/Books") ?: "/Books")
    }

    fun setSyncFolder(context: Context, folder: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SYNC_FOLDER, normalizePath(folder))
            .apply()
    }

    fun saveSyncTimestamp(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_SYNC_TIME, System.currentTimeMillis())
            .apply()
    }

    fun getLastSyncTimestamp(context: Context): Long {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong(KEY_LAST_SYNC_TIME, 0L)
    }

    private fun encodedGraphPath(path: String): String {
        val clean = normalizePath(path)
        if (clean == "/") return ""
        return clean.split("/")
            .filter { it.isNotEmpty() }
            .joinToString("/") { Uri.encode(it) }
    }

    private fun itemEndpoint(path: String): String {
        val encoded = encodedGraphPath(path)
        return if (encoded.isEmpty()) "$GRAPH_DRIVE_BASE/root" else "$GRAPH_DRIVE_BASE/root:/$encoded"
    }

    private fun itemChildrenEndpoint(path: String): String {
        val encoded = encodedGraphPath(path)
        return if (encoded.isEmpty()) {
            "$GRAPH_DRIVE_BASE/root/children"
        } else {
            "$GRAPH_DRIVE_BASE/root:/$encoded:/children"
        }
    }

    private fun itemContentEndpoint(path: String): String {
        val encoded = encodedGraphPath(path)
        return "$GRAPH_DRIVE_BASE/root:/$encoded:/content"
    }

    suspend fun getAccountInfo(context: Context): CloudAccountInfo = withContext(Dispatchers.IO) {
        val token = CloudOAuthHelper.getValidAccessToken(context, SyncProvider.ONEDRIVE)
            ?: throw IllegalStateException("OneDrive не авторизован")
        val request = Request.Builder()
            .url("$GRAPH_DRIVE_BASE?\$select=owner,quota")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            if (response.code == 401) throw IOException("HTTP 401: Сессия OneDrive истекла")
            if (!response.isSuccessful) throw IOException("OneDrive HTTP ${response.code}")
            val json = JSONObject(response.body?.string().orEmpty())
            val user = json.optJSONObject("owner")?.optJSONObject("user")
            val quota = json.optJSONObject("quota")
            val displayName = user?.optString("displayName")?.takeIf { it.isNotBlank() } ?: "OneDrive"
            val email = user?.optString("email").orEmpty()
            val used = quota?.optLong("used", 0L) ?: 0L
            val total = quota?.optLong("total", 0L) ?: 0L
            CloudAccountInfo(displayName = displayName, email = email, usedBytes = used, totalBytes = total)
        }
    }

    suspend fun ensureDirectory(context: Context, path: String): Boolean = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val token = CloudOAuthHelper.getValidAccessToken(context, SyncProvider.ONEDRIVE) ?: return@withContext false
        val clean = normalizePath(path)
        if (clean == "/") return@withContext true

        val segments = clean.split("/").filter { it.isNotEmpty() }
        var parentPath = "/"
        for (seg in segments) {
            currentCoroutineContext().ensureActive()
            val currentPath = if (parentPath == "/") "/$seg" else "$parentPath/$seg"
            val checkReq = Request.Builder()
                .url("${itemEndpoint(currentPath)}?\$select=id,folder")
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            val exists = okHttpClient.newCall(checkReq).execute().use { resp ->
                if (resp.code == 401) throw IOException("HTTP 401")
                resp.isSuccessful
            }
            if (!exists) {
                val payload = JSONObject().apply {
                    put("name", seg)
                    put("folder", JSONObject())
                    put("@microsoft.graph.conflictBehavior", "replace")
                }
                val createReq = Request.Builder()
                    .url(itemChildrenEndpoint(parentPath))
                    .header("Authorization", "Bearer $token")
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                val created = okHttpClient.newCall(createReq).execute().use { resp ->
                    resp.isSuccessful || resp.code == 409
                }
                if (!created) return@withContext false
            }
            parentPath = currentPath
        }
        true
    }

    suspend fun listFolders(
        context: Context,
        folderPath: String = "/",
        throwOnError: Boolean = false
    ): List<ResourceItem> = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val token = CloudOAuthHelper.getValidAccessToken(context, SyncProvider.ONEDRIVE)
            ?: if (throwOnError) throw IllegalStateException("OneDrive не авторизован") else return@withContext emptyList()
        val cleanFolder = normalizePath(folderPath)
        try {
            val results = mutableListOf<ResourceItem>()
            var nextUrl: String? = "${itemChildrenEndpoint(cleanFolder)}?\$select=id,name,size,lastModifiedDateTime,folder&\$top=500"
            while (!nextUrl.isNullOrBlank()) {
                currentCoroutineContext().ensureActive()
                val req = Request.Builder()
                    .url(nextUrl!!)
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
                okHttpClient.newCall(req).execute().use { resp ->
                    if (resp.code == 404) return@withContext emptyList()
                    if (resp.code == 401) throw IOException("HTTP 401: Сессия OneDrive истекла")
                    if (!resp.isSuccessful) throw IOException("OneDrive listFolders HTTP ${resp.code}")
                    val json = JSONObject(resp.body?.string().orEmpty())
                    val arr = json.optJSONArray("value") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        if (!obj.has("folder")) continue
                        val name = obj.optString("name")
                        val childPath = if (cleanFolder == "/") "/$name" else "$cleanFolder/$name"
                        results.add(
                            ResourceItem(
                                name = name,
                                type = "dir",
                                path = childPath,
                                size = 0L,
                                modified = obj.optString("lastModifiedDateTime").takeIf { it.isNotBlank() }
                            )
                        )
                    }
                    nextUrl = json.optString("@odata.nextLink").takeIf { it.isNotBlank() }
                }
            }
            results.sortedBy { it.name.lowercase() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "listFolders failed for $cleanFolder", e)
            if (throwOnError) throw e
            emptyList()
        }
    }

    suspend fun listFiles(context: Context, folderPath: String): List<ResourceItem> = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val token = CloudOAuthHelper.getValidAccessToken(context, SyncProvider.ONEDRIVE)
            ?: throw IllegalStateException("OneDrive не авторизован")
        val cleanFolder = normalizePath(folderPath)
        val results = mutableListOf<ResourceItem>()
        var nextUrl: String? = "${itemChildrenEndpoint(cleanFolder)}?\$select=id,name,size,lastModifiedDateTime,file,folder&\$top=500"
        while (!nextUrl.isNullOrBlank()) {
            currentCoroutineContext().ensureActive()
            val req = Request.Builder()
                .url(nextUrl!!)
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (resp.code == 404) return@withContext emptyList()
                if (resp.code == 401) throw IOException("HTTP 401: Сессия OneDrive истекла")
                if (!resp.isSuccessful) throw IOException("OneDrive listFiles HTTP ${resp.code}")
                val json = JSONObject(resp.body?.string().orEmpty())
                val arr = json.optJSONArray("value") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    if (obj.has("folder")) continue
                    val name = obj.optString("name")
                    val childPath = if (cleanFolder == "/") "/$name" else "$cleanFolder/$name"
                    val sha1 = obj.optJSONObject("file")?.optJSONObject("hashes")?.optString("sha1Hash")?.lowercase()
                    results.add(
                        ResourceItem(
                            name = name,
                            type = "file",
                            path = childPath,
                            size = if (obj.has("size")) obj.optLong("size") else null,
                            sha1 = sha1?.takeIf { it.isNotBlank() },
                            modified = obj.optString("lastModifiedDateTime").takeIf { it.isNotBlank() }
                        )
                    )
                }
                nextUrl = json.optString("@odata.nextLink").takeIf { it.isNotBlank() }
            }
        }
        results
    }

    suspend fun getFileMetadata(context: Context, remotePath: String): ResourceItem? = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val token = CloudOAuthHelper.getValidAccessToken(context, SyncProvider.ONEDRIVE) ?: return@withContext null
        val clean = normalizePath(remotePath)
        val req = Request.Builder()
            .url("${itemEndpoint(clean)}?\$select=id,name,size,lastModifiedDateTime,file,folder")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext null
            val obj = JSONObject(resp.body?.string().orEmpty())
            val isDir = obj.has("folder")
            ResourceItem(
                name = obj.optString("name"),
                type = if (isDir) "dir" else "file",
                path = clean,
                size = if (obj.has("size")) obj.optLong("size") else null,
                modified = obj.optString("lastModifiedDateTime").takeIf { it.isNotBlank() }
            )
        }
    }

    suspend fun downloadFile(
        context: Context,
        remotePath: String,
        destinationFile: File
    ): Boolean = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val token = CloudOAuthHelper.getValidAccessToken(context, SyncProvider.ONEDRIVE) ?: return@withContext false
        val req = Request.Builder()
            .url(itemContentEndpoint(remotePath))
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                Log.w(TAG, "downloadFile failed HTTP ${resp.code} for $remotePath")
                return@withContext false
            }
            val body = resp.body ?: return@withContext false
            destinationFile.parentFile?.mkdirs()
            val tempOut = File(destinationFile.parentFile, "${destinationFile.name}.tmp_${System.currentTimeMillis()}")
            try {
                body.byteStream().use { input ->
                    FileOutputStream(tempOut).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            currentCoroutineContext().ensureActive()
                            if (SyncCancellationManager.isCancelled()) {
                                throw CancellationException("Синхронизация отменена")
                            }
                            output.write(buffer, 0, read)
                        }
                        output.flush()
                    }
                }
                if (destinationFile.exists()) destinationFile.delete()
                tempOut.renameTo(destinationFile)
            } finally {
                if (tempOut.exists() && tempOut != destinationFile) tempOut.delete()
            }
        }
    }

    suspend fun uploadFile(
        context: Context,
        localFile: File,
        remotePath: String,
        onProgress: ((Long, Long) -> Unit)? = null
    ): Boolean = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        if (!localFile.exists() || !localFile.isFile) return@withContext false
        val token = CloudOAuthHelper.getValidAccessToken(context, SyncProvider.ONEDRIVE) ?: return@withContext false
        val clean = normalizePath(remotePath)
        val parentPath = clean.substringBeforeLast('/', "").ifEmpty { "/" }
        ensureDirectory(context, parentPath)

        val totalSize = localFile.length()
        if (totalSize <= SIMPLE_UPLOAD_LIMIT) {
            val bytes = localFile.readBytes()
            val body = bytes.toRequestBody("application/octet-stream".toMediaType())
            val req = Request.Builder()
                .url(itemContentEndpoint(clean))
                .header("Authorization", "Bearer $token")
                .put(body)
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    onProgress?.invoke(totalSize, totalSize)
                    return@withContext true
                }
                Log.w(TAG, "Simple OneDrive upload failed HTTP ${resp.code} for $clean")
                return@withContext false
            }
        }

        // Large file (> 4 MB): Graph resumable upload session
        val encoded = encodedGraphPath(clean)
        val sessionBody = JSONObject().apply {
            put(
                "item",
                JSONObject().put("@microsoft.graph.conflictBehavior", "replace")
            )
        }.toString().toRequestBody("application/json; charset=utf-8".toMediaType())

        val sessionReq = Request.Builder()
            .url("$GRAPH_DRIVE_BASE/root:/$encoded:/createUploadSession")
            .header("Authorization", "Bearer $token")
            .post(sessionBody)
            .build()

        val uploadUrl = okHttpClient.newCall(sessionReq).execute().use { resp ->
            if (!resp.isSuccessful) {
                Log.w(TAG, "createUploadSession failed HTTP ${resp.code} for $clean")
                return@withContext false
            }
            JSONObject(resp.body?.string().orEmpty()).optString("uploadUrl").takeIf { it.isNotBlank() }
        } ?: return@withContext false

        FileInputStream(localFile).use { fis ->
            val buffer = ByteArray(CHUNK_SIZE)
            var offset = 0L
            while (offset < totalSize) {
                currentCoroutineContext().ensureActive()
                if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
                val toRead = minOf(CHUNK_SIZE.toLong(), totalSize - offset).toInt()
                var filled = 0
                while (filled < toRead) {
                    val r = fis.read(buffer, filled, toRead - filled)
                    if (r == -1) break
                    filled += r
                }
                if (filled <= 0) break

                val end = offset + filled - 1
                val chunkBody = buffer.copyOf(filled).toRequestBody("application/octet-stream".toMediaType())
                val chunkReq = Request.Builder()
                    .url(uploadUrl)
                    .header("Content-Range", "bytes $offset-$end/$totalSize")
                    .put(chunkBody)
                    .build()
                val ok = okHttpClient.newCall(chunkReq).execute().use { resp ->
                    resp.isSuccessful || resp.code == 202
                }
                if (!ok) return@withContext false
                offset += filled
                onProgress?.invoke(offset, totalSize)
            }
        }
        true
    }

    suspend fun downloadText(context: Context, remotePath: String): String? = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val token = CloudOAuthHelper.getValidAccessToken(context, SyncProvider.ONEDRIVE) ?: return@withContext null
        val req = Request.Builder()
            .url(itemContentEndpoint(remotePath))
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext null
            resp.body?.string()
        }
    }

    suspend fun uploadJson(context: Context, remotePath: String, json: String): Boolean = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val token = CloudOAuthHelper.getValidAccessToken(context, SyncProvider.ONEDRIVE) ?: return@withContext false
        val clean = normalizePath(remotePath)
        val parentPath = clean.substringBeforeLast('/', "").ifEmpty { "/" }
        ensureDirectory(context, parentPath)
        val body = json.toByteArray(StandardCharsets.UTF_8)
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        val req = Request.Builder()
            .url(itemContentEndpoint(clean))
            .header("Authorization", "Bearer $token")
            .put(body)
            .build()
        okHttpClient.newCall(req).execute().use { resp ->
            resp.isSuccessful
        }
    }

    suspend fun deleteFile(context: Context, remotePath: String): Boolean = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val token = CloudOAuthHelper.getValidAccessToken(context, SyncProvider.ONEDRIVE) ?: return@withContext false
        val req = Request.Builder()
            .url(itemEndpoint(remotePath))
            .header("Authorization", "Bearer $token")
            .delete()
            .build()
        okHttpClient.newCall(req).execute().use { resp ->
            resp.isSuccessful || resp.code == 404
        }
    }
}
