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
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * REST-клиент Google Drive API v3 с поддержкой иерархии папок, прогресса загрузки,
 * автоматического обновления OAuth-токенов и кэша Drive ID.
 */
object GoogleDriveManager {
    private const val TAG = "GoogleDriveManager"
    private const val PREFS_NAME = "gdrive_prefs"
    private const val KEY_SYNC_FOLDER = "sync_folder"
    private const val KEY_LAST_SYNC_TIME = "last_sync_time"

    private const val DRIVE_API_BASE = "https://www.googleapis.com/drive/v3"
    private const val DRIVE_UPLOAD_BASE = "https://www.googleapis.com/upload/drive/v3"
    private const val FOLDER_MIME = "application/vnd.google-apps.folder"

    private val folderIdCache = ConcurrentHashMap<String, String>()
    private val fileIdCache = ConcurrentHashMap<String, String>()

    private val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.MINUTES)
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
        CloudOAuthHelper.hasToken(context, SyncProvider.GOOGLE_DRIVE)

    fun clearAuth(context: Context) {
        folderIdCache.clear()
        fileIdCache.clear()
        CloudOAuthHelper.clearAuth(context, SyncProvider.GOOGLE_DRIVE)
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

    suspend fun getAccountInfo(context: Context): CloudAccountInfo = withContext(Dispatchers.IO) {
        val token = CloudOAuthHelper.getValidAccessToken(context, SyncProvider.GOOGLE_DRIVE)
            ?: throw IllegalStateException("Google Drive не авторизован")
        val request = Request.Builder()
            .url("$DRIVE_API_BASE/about?fields=user(displayName,emailAddress),storageQuota(limit,usage)")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            if (response.code == 401) throw IOException("HTTP 401: Токен Google Drive истёк")
            if (!response.isSuccessful) throw IOException("Google Drive HTTP ${response.code}")
            val json = JSONObject(response.body?.string().orEmpty())
            val user = json.optJSONObject("user")
            val quota = json.optJSONObject("storageQuota")
            val email = user?.optString("emailAddress").orEmpty()
            val name = user?.optString("displayName")?.takeIf { it.isNotBlank() } ?: email.ifBlank { "Google Drive" }
            val used = quota?.optString("usage")?.toLongOrNull() ?: 0L
            val limit = quota?.optString("limit")?.toLongOrNull() ?: 0L
            CloudAccountInfo(displayName = name, email = email, usedBytes = used, totalBytes = limit)
        }
    }

    private fun escapeDriveQuery(value: String): String {
        return value.replace("\\", "\\\\").replace("'", "\\'")
    }

    private fun queryChildItem(
        token: String,
        parentId: String,
        name: String,
        foldersOnly: Boolean? = null
    ): Pair<String, JSONObject>? {
        val typeFilter = when (foldersOnly) {
            true -> " and mimeType='$FOLDER_MIME'"
            false -> " and mimeType!='$FOLDER_MIME'"
            null -> ""
        }
        val query = "'$parentId' in parents and name='${escapeDriveQuery(name)}' and trashed=false$typeFilter"
        val url = Uri.parse("$DRIVE_API_BASE/files").buildUpon()
            .appendQueryParameter("q", query)
            .appendQueryParameter("fields", "files(id,name,mimeType,size,modifiedTime,md5Checksum)")
            .appendQueryParameter("pageSize", "10")
            .build()
            .toString()

        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            if (response.code == 401) throw IOException("HTTP 401")
            if (!response.isSuccessful) return null
            val files = JSONObject(response.body?.string().orEmpty()).optJSONArray("files") ?: return null
            if (files.length() == 0) return null
            val obj = files.getJSONObject(0)
            return obj.getString("id") to obj
        }
    }

    private fun resolveFolderId(token: String, path: String, createIfMissing: Boolean): String? {
        val clean = normalizePath(path)
        if (clean == "/") return "root"
        folderIdCache[clean]?.let { return it }

        val segments = clean.split("/").filter { it.isNotEmpty() }
        var currentParentId = "root"
        val builtPath = StringBuilder()

        for (seg in segments) {
            builtPath.append("/").append(seg)
            val subPath = builtPath.toString()
            val cached = folderIdCache[subPath]
            if (cached != null) {
                currentParentId = cached
                continue
            }

            val found = queryChildItem(token, currentParentId, seg, foldersOnly = true)
            if (found != null) {
                currentParentId = found.first
                folderIdCache[subPath] = currentParentId
            } else if (createIfMissing) {
                val createdId = createDriveFolder(token, currentParentId, seg) ?: return null
                currentParentId = createdId
                folderIdCache[subPath] = currentParentId
            } else {
                return null
            }
        }
        return currentParentId
    }

    private fun createDriveFolder(token: String, parentId: String, name: String): String? {
        val payload = JSONObject().apply {
            put("name", name)
            put("mimeType", FOLDER_MIME)
            put("parents", JSONArray().put(parentId))
        }
        val request = Request.Builder()
            .url("$DRIVE_API_BASE/files?fields=id")
            .header("Authorization", "Bearer $token")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                Log.w(TAG, "createDriveFolder '$name' failed HTTP ${response.code}")
                return null
            }
            val json = JSONObject(response.body?.string().orEmpty())
            return json.optString("id").takeIf { it.isNotBlank() }
        }
    }

    private fun resolveFileId(token: String, remotePath: String): Pair<String, JSONObject>? {
        val clean = normalizePath(remotePath)
        val cachedId = fileIdCache[clean]
        if (cachedId != null) {
            val req = Request.Builder()
                .url("$DRIVE_API_BASE/files/$cachedId?fields=id,name,mimeType,size,modifiedTime,md5Checksum,trashed")
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val obj = JSONObject(resp.body?.string().orEmpty())
                    if (!obj.optBoolean("trashed", false)) {
                        return cachedId to obj
                    }
                }
                fileIdCache.remove(clean)
            }
        }

        val lastSlash = clean.lastIndexOf('/')
        val parentPath = if (lastSlash <= 0) "/" else clean.substring(0, lastSlash)
        val fileName = clean.substring(lastSlash + 1)
        if (fileName.isBlank()) return null

        val parentId = resolveFolderId(token, parentPath, createIfMissing = false) ?: return null
        val found = queryChildItem(token, parentId, fileName, foldersOnly = null)
        if (found != null) {
            fileIdCache[clean] = found.first
        }
        return found
    }

    suspend fun ensureDirectory(context: Context, path: String): Boolean = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val token = CloudOAuthHelper.getValidAccessToken(context, SyncProvider.GOOGLE_DRIVE) ?: return@withContext false
        try {
            resolveFolderId(token, path, createIfMissing = true) != null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "ensureDirectory failed for $path", e)
            false
        }
    }

    suspend fun listFolders(
        context: Context,
        folderPath: String = "/",
        throwOnError: Boolean = false
    ): List<ResourceItem> = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val token = CloudOAuthHelper.getValidAccessToken(context, SyncProvider.GOOGLE_DRIVE)
            ?: if (throwOnError) throw IllegalStateException("Google Drive не авторизован") else return@withContext emptyList()
        val cleanFolder = normalizePath(folderPath)
        try {
            val parentId = resolveFolderId(token, cleanFolder, createIfMissing = false)
                ?: return@withContext emptyList()
            val results = mutableListOf<ResourceItem>()
            var pageToken: String? = null
            do {
                currentCoroutineContext().ensureActive()
                val urlBuilder = Uri.parse("$DRIVE_API_BASE/files").buildUpon()
                    .appendQueryParameter("q", "'$parentId' in parents and mimeType='$FOLDER_MIME' and trashed=false")
                    .appendQueryParameter("fields", "nextPageToken,files(id,name,modifiedTime)")
                    .appendQueryParameter("pageSize", "500")
                    .appendQueryParameter("orderBy", "name")
                if (!pageToken.isNullOrBlank()) {
                    urlBuilder.appendQueryParameter("pageToken", pageToken)
                }
                val request = Request.Builder()
                    .url(urlBuilder.build().toString())
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
                okHttpClient.newCall(request).execute().use { response ->
                    if (response.code == 401) throw IOException("HTTP 401: Сессия Google Drive истекла")
                    if (!response.isSuccessful) throw IOException("Google Drive HTTP ${response.code}")
                    val json = JSONObject(response.body?.string().orEmpty())
                    val arr = json.optJSONArray("files") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val name = obj.optString("name")
                        val childPath = if (cleanFolder == "/") "/$name" else "$cleanFolder/$name"
                        folderIdCache[childPath] = obj.optString("id")
                        results.add(
                            ResourceItem(
                                name = name,
                                type = "dir",
                                path = childPath,
                                size = 0L,
                                modified = obj.optString("modifiedTime").takeIf { it.isNotBlank() }
                            )
                        )
                    }
                    pageToken = json.optString("nextPageToken").takeIf { it.isNotBlank() }
                }
            } while (!pageToken.isNullOrBlank())
            results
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
        val token = CloudOAuthHelper.getValidAccessToken(context, SyncProvider.GOOGLE_DRIVE)
            ?: throw IllegalStateException("Google Drive не авторизован")
        val cleanFolder = normalizePath(folderPath)
        val parentId = resolveFolderId(token, cleanFolder, createIfMissing = false) ?: return@withContext emptyList()
        val results = mutableListOf<ResourceItem>()
        var pageToken: String? = null
        do {
            currentCoroutineContext().ensureActive()
            val urlBuilder = Uri.parse("$DRIVE_API_BASE/files").buildUpon()
                .appendQueryParameter("q", "'$parentId' in parents and mimeType!='$FOLDER_MIME' and trashed=false")
                .appendQueryParameter("fields", "nextPageToken,files(id,name,size,modifiedTime,md5Checksum)")
                .appendQueryParameter("pageSize", "1000")
            if (!pageToken.isNullOrBlank()) {
                urlBuilder.appendQueryParameter("pageToken", pageToken)
            }
            val request = Request.Builder()
                .url(urlBuilder.build().toString())
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            okHttpClient.newCall(request).execute().use { response ->
                if (response.code == 401) throw IOException("HTTP 401: Сессия Google Drive истекла")
                if (!response.isSuccessful) throw IOException("Google Drive listFiles HTTP ${response.code}")
                val json = JSONObject(response.body?.string().orEmpty())
                val arr = json.optJSONArray("files") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val name = obj.optString("name")
                    val id = obj.optString("id")
                    val childPath = if (cleanFolder == "/") "/$name" else "$cleanFolder/$name"
                    if (id.isNotBlank()) fileIdCache[childPath] = id
                    results.add(
                        ResourceItem(
                            name = name,
                            type = "file",
                            path = childPath,
                            size = obj.optString("size").toLongOrNull(),
                            md5 = obj.optString("md5Checksum").takeIf { it.isNotBlank() },
                            modified = obj.optString("modifiedTime").takeIf { it.isNotBlank() }
                        )
                    )
                }
                pageToken = json.optString("nextPageToken").takeIf { it.isNotBlank() }
            }
        } while (!pageToken.isNullOrBlank())
        results
    }

    suspend fun getFileMetadata(context: Context, remotePath: String): ResourceItem? = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val token = CloudOAuthHelper.getValidAccessToken(context, SyncProvider.GOOGLE_DRIVE) ?: return@withContext null
        val clean = normalizePath(remotePath)
        val found = resolveFileId(token, clean) ?: return@withContext null
        val obj = found.second
        val isDir = obj.optString("mimeType") == FOLDER_MIME
        ResourceItem(
            name = obj.optString("name"),
            type = if (isDir) "dir" else "file",
            path = clean,
            size = obj.optString("size").toLongOrNull(),
            md5 = obj.optString("md5Checksum").takeIf { it.isNotBlank() },
            modified = obj.optString("modifiedTime").takeIf { it.isNotBlank() }
        )
    }

    suspend fun downloadFile(
        context: Context,
        remotePath: String,
        destinationFile: File
    ): Boolean = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val token = CloudOAuthHelper.getValidAccessToken(context, SyncProvider.GOOGLE_DRIVE) ?: return@withContext false
        val found = resolveFileId(token, remotePath) ?: return@withContext false
        val fileId = found.first
        val request = Request.Builder()
            .url("$DRIVE_API_BASE/files/$fileId?alt=media")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                Log.w(TAG, "downloadFile failed HTTP ${response.code} for $remotePath")
                return@withContext false
            }
            val body = response.body ?: return@withContext false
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
        val token = CloudOAuthHelper.getValidAccessToken(context, SyncProvider.GOOGLE_DRIVE) ?: return@withContext false
        val clean = normalizePath(remotePath)
        val lastSlash = clean.lastIndexOf('/')
        val parentPath = if (lastSlash <= 0) "/" else clean.substring(0, lastSlash)
        val fileName = clean.substring(lastSlash + 1)

        val totalSize = localFile.length()
        val mediaBody = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun contentLength(): Long = totalSize
            override fun writeTo(sink: BufferedSink) {
                FileInputStream(localFile).use { fis ->
                    val buffer = ByteArray(16 * 1024)
                    var read: Int
                    var uploaded = 0L
                    while (fis.read(buffer).also { read = it } != -1) {
                        if (SyncCancellationManager.isCancelled()) throw IOException("Синхронизация отменена")
                        sink.write(buffer, 0, read)
                        uploaded += read
                        onProgress?.invoke(uploaded, totalSize)
                    }
                }
            }
        }

        val existing = resolveFileId(token, clean)
        if (existing != null) {
            val req = Request.Builder()
                .url("$DRIVE_UPLOAD_BASE/files/${existing.first}?uploadType=media&fields=id")
                .header("Authorization", "Bearer $token")
                .patch(mediaBody)
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                return@withContext resp.isSuccessful
            }
        }

        val parentId = resolveFolderId(token, parentPath, createIfMissing = true) ?: return@withContext false
        val metadataJson = JSONObject().apply {
            put("name", fileName)
            put("parents", JSONArray().put(parentId))
        }.toString()

        val multipart = MultipartBody.Builder()
            .setType("multipart/related".toMediaType())
            .addPart(metadataJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .addPart(mediaBody)
            .build()

        val req = Request.Builder()
            .url("$DRIVE_UPLOAD_BASE/files?uploadType=multipart&fields=id")
            .header("Authorization", "Bearer $token")
            .post(multipart)
            .build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                Log.w(TAG, "uploadFile failed HTTP ${resp.code} for $clean")
                return@withContext false
            }
            val id = runCatching { JSONObject(resp.body?.string().orEmpty()).optString("id") }.getOrNull()
            if (!id.isNullOrBlank()) fileIdCache[clean] = id
            true
        }
    }

    suspend fun downloadText(context: Context, remotePath: String): String? = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val token = CloudOAuthHelper.getValidAccessToken(context, SyncProvider.GOOGLE_DRIVE) ?: return@withContext null
        val found = resolveFileId(token, remotePath) ?: return@withContext null
        val request = Request.Builder()
            .url("$DRIVE_API_BASE/files/${found.first}?alt=media")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@withContext null
            response.body?.string()
        }
    }

    suspend fun uploadJson(context: Context, remotePath: String, json: String): Boolean = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val token = CloudOAuthHelper.getValidAccessToken(context, SyncProvider.GOOGLE_DRIVE) ?: return@withContext false
        val clean = normalizePath(remotePath)
        val lastSlash = clean.lastIndexOf('/')
        val parentPath = if (lastSlash <= 0) "/" else clean.substring(0, lastSlash)
        val fileName = clean.substring(lastSlash + 1)

        val jsonBytes = json.toByteArray(StandardCharsets.UTF_8)
        val jsonBody = jsonBytes.toRequestBody("application/json; charset=utf-8".toMediaType())

        val existing = resolveFileId(token, clean)
        if (existing != null) {
            val req = Request.Builder()
                .url("$DRIVE_UPLOAD_BASE/files/${existing.first}?uploadType=media&fields=id")
                .header("Authorization", "Bearer $token")
                .patch(jsonBody)
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                return@withContext resp.isSuccessful
            }
        }

        val parentId = resolveFolderId(token, parentPath, createIfMissing = true) ?: return@withContext false
        val metadataJson = JSONObject().apply {
            put("name", fileName)
            put("parents", JSONArray().put(parentId))
        }.toString()

        val multipart = MultipartBody.Builder()
            .setType("multipart/related".toMediaType())
            .addPart(metadataJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .addPart(jsonBody)
            .build()

        val req = Request.Builder()
            .url("$DRIVE_UPLOAD_BASE/files?uploadType=multipart&fields=id")
            .header("Authorization", "Bearer $token")
            .post(multipart)
            .build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext false
            val id = runCatching { JSONObject(resp.body?.string().orEmpty()).optString("id") }.getOrNull()
            if (!id.isNullOrBlank()) fileIdCache[clean] = id
            true
        }
    }

    suspend fun deleteFile(context: Context, remotePath: String): Boolean = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val token = CloudOAuthHelper.getValidAccessToken(context, SyncProvider.GOOGLE_DRIVE) ?: return@withContext false
        val clean = normalizePath(remotePath)
        val found = resolveFileId(token, clean) ?: return@withContext true
        val req = Request.Builder()
            .url("$DRIVE_API_BASE/files/${found.first}")
            .header("Authorization", "Bearer $token")
            .delete()
            .build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (resp.isSuccessful || resp.code == 404) {
                fileIdCache.remove(clean)
                true
            } else {
                false
            }
        }
    }
}
