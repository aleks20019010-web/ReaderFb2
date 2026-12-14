package com.nightread.app.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.nio.charset.StandardCharsets

enum class SyncProvider(val id: String) {
    YANDEX_DISK("yandex"),
    KARADAV("karadav");

    companion object {
        fun fromId(id: String?): SyncProvider {
            return values().firstOrNull { it.id.equals(id, ignoreCase = true) } ?: YANDEX_DISK
        }
    }
}

interface SyncBackend {
    val provider: SyncProvider
    val displayName: String

    fun isConfigured(context: Context): Boolean
    fun hasNetworkConnection(context: Context): Boolean
    fun normalizePath(path: String): String
    fun cachePathKey(remotePath: String): String

    fun getSyncFolder(context: Context): String
    fun setSyncFolder(context: Context, folder: String)
    suspend fun resolveSyncFolder(context: Context): String

    suspend fun ensureDirectory(context: Context, path: String): Boolean
    suspend fun listFiles(context: Context, folderPath: String): List<ResourceItem>
    suspend fun listFolders(context: Context, folderPath: String = "/"): List<ResourceItem>

    suspend fun downloadFile(context: Context, remotePath: String, destinationFile: File): Boolean
    suspend fun uploadFile(
        context: Context,
        localFile: File,
        remotePath: String,
        onProgress: ((bytesWritten: Long, totalBytes: Long) -> Unit)? = null
    ): Boolean

    suspend fun deleteFile(context: Context, remotePath: String): Boolean
    suspend fun getFileMetadata(context: Context, remotePath: String): ResourceItem?

    suspend fun downloadText(context: Context, remotePath: String): String?
    suspend fun uploadJson(context: Context, remotePath: String, json: String): Boolean

    fun saveSyncTimestamp(context: Context)
    fun getLastSyncTimestamp(context: Context): Long
}

class YandexSyncBackend(private val context: Context) : SyncBackend {
    override val provider: SyncProvider = SyncProvider.YANDEX_DISK
    override val displayName: String = "Яндекс Диск"
    private val cloudFileService = CloudFileService(context)

    override fun isConfigured(context: Context): Boolean = YandexDiskManager.isAuthorized(context)

    override fun hasNetworkConnection(context: Context): Boolean = SyncNetworkChecker(context).isConnected()

    override fun normalizePath(path: String): String = YandexDiskManager.normalizePath(path)

    override fun cachePathKey(remotePath: String): String = normalizePath(remotePath)

    override fun getSyncFolder(context: Context): String = YandexDiskManager.getSyncFolder(context)

    override fun setSyncFolder(context: Context, folder: String) {
        YandexDiskManager.setSyncFolder(context, folder)
    }

    override suspend fun resolveSyncFolder(context: Context): String {
        val raw = getSyncFolder(context)
        val resolved = try {
            YandexDiskManager.resolveCaseInsensitivePath(context, raw)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            raw
        }
        if (resolved != raw) {
            setSyncFolder(context, resolved)
        }
        return resolved
    }

    override suspend fun ensureDirectory(context: Context, path: String): Boolean {
        val token = YandexDiskManager.getToken(context) ?: return false
        return try {
            val resp = YandexDiskManager.api.createDirectory("OAuth $token", normalizePath(path))
            if (resp.code() == 401) YandexDiskManager.clearToken(context)
            resp.isSuccessful || resp.code() == 409
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun listFiles(context: Context, folderPath: String): List<ResourceItem> {
        val token = YandexDiskManager.getToken(context)
            ?: throw IllegalStateException("Ошибка авторизации Яндекс Диска: отсутствует токен")
        return YandexDiskManager.getAllFilesFromFolder(
            context = context,
            authHeader = "OAuth $token",
            path = normalizePath(folderPath),
            throwOnError = true
        )
    }

    override suspend fun listFolders(context: Context, folderPath: String): List<ResourceItem> {
        return YandexDiskManager.getFolders(context, normalizePath(folderPath))
    }

    override suspend fun downloadFile(context: Context, remotePath: String, destinationFile: File): Boolean {
        return cloudFileService.downloadFile(normalizePath(remotePath), destinationFile)
    }

    override suspend fun uploadFile(
        context: Context,
        localFile: File,
        remotePath: String,
        onProgress: ((bytesWritten: Long, totalBytes: Long) -> Unit)?
    ): Boolean {
        return cloudFileService.uploadFile(localFile, normalizePath(remotePath), onProgress)
    }

    override suspend fun deleteFile(context: Context, remotePath: String): Boolean {
        return cloudFileService.deleteFile(normalizePath(remotePath))
    }

    override suspend fun getFileMetadata(context: Context, remotePath: String): ResourceItem? {
        val token = YandexDiskManager.getToken(context) ?: return null
        return try {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            val clean = normalizePath(remotePath)
            val meta = YandexDiskManager.api.getResource("OAuth $token", clean, limit = 1)
            ResourceItem(
                name = meta.name,
                type = meta.type,
                path = meta.path,
                size = meta.size,
                modified = meta.modified
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun downloadText(context: Context, remotePath: String): String? {
        val token = YandexDiskManager.getToken(context) ?: return null
        return try {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            val clean = normalizePath(remotePath)
            val link = YandexDiskManager.api.getDownloadLink("OAuth $token", clean)
            YandexDiskManager.api.downloadFile(link.href).string()
        } catch (e: CancellationException) {
            throw e
        } catch (e: retrofit2.HttpException) {
            if (e.code() == 401) YandexDiskManager.clearToken(context)
            null
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun uploadJson(context: Context, remotePath: String, json: String): Boolean {
        val token = YandexDiskManager.getToken(context) ?: return false
        val authHeader = "OAuth $token"
        val cleanPath = normalizePath(remotePath)
        return try {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            val link = try {
                YandexDiskManager.api.getUploadLink(authHeader, cleanPath)
            } catch (e: CancellationException) {
                throw e
            } catch (e: retrofit2.HttpException) {
                if (e.code() == 401) {
                    YandexDiskManager.clearToken(context)
                    return false
                }
                if (e.code() == 404 || e.code() == 409) {
                    val syncFolder = getSyncFolder(context)
                    ensureDirectory(context, syncFolder)
                    ensureDirectory(context, "$syncFolder/Progress")
                    YandexDiskManager.api.getUploadLink(authHeader, cleanPath)
                } else {
                    throw e
                }
            }
            val resp = YandexDiskManager.api.uploadFile(
                link.href,
                json.toByteArray(StandardCharsets.UTF_8).toRequestBody("application/json".toMediaType())
            )
            if (resp.code() == 401) YandexDiskManager.clearToken(context)
            resp.isSuccessful
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    override fun saveSyncTimestamp(context: Context) {
        YandexDiskManager.saveSyncTimestamp(context)
    }

    override fun getLastSyncTimestamp(context: Context): Long {
        return YandexDiskManager.getLastSyncTimestamp(context)
    }
}

class KaraDavSyncBackend(private val context: Context) : SyncBackend {
    override val provider: SyncProvider = SyncProvider.KARADAV
    override val displayName: String = "KaraDAV"

    override fun isConfigured(context: Context): Boolean = KaraDavManager.isConfigured(context)

    override fun hasNetworkConnection(context: Context): Boolean =
        SyncNetworkChecker(context).isLocalOrInternetConnected()

    override fun normalizePath(path: String): String = KaraDavManager.normalizePath(path)

    override fun cachePathKey(remotePath: String): String = "karadav:${normalizePath(remotePath)}"

    override fun getSyncFolder(context: Context): String = KaraDavManager.getSyncFolder(context)

    override fun setSyncFolder(context: Context, folder: String) {
        KaraDavManager.setSyncFolder(context, folder)
    }

    override suspend fun resolveSyncFolder(context: Context): String = normalizePath(getSyncFolder(context))

    override suspend fun ensureDirectory(context: Context, path: String): Boolean {
        return KaraDavManager.ensureDirectory(context, normalizePath(path))
    }

    override suspend fun listFiles(context: Context, folderPath: String): List<ResourceItem> {
        return KaraDavManager.listFiles(context, normalizePath(folderPath))
    }

    override suspend fun listFolders(context: Context, folderPath: String): List<ResourceItem> {
        return KaraDavManager.listFolders(context, normalizePath(folderPath))
    }

    override suspend fun downloadFile(context: Context, remotePath: String, destinationFile: File): Boolean {
        return KaraDavManager.downloadFile(context, normalizePath(remotePath), destinationFile)
    }

    override suspend fun uploadFile(
        context: Context,
        localFile: File,
        remotePath: String,
        onProgress: ((bytesWritten: Long, totalBytes: Long) -> Unit)?
    ): Boolean {
        return KaraDavManager.uploadFile(context, localFile, normalizePath(remotePath), onProgress)
    }

    override suspend fun deleteFile(context: Context, remotePath: String): Boolean {
        return KaraDavManager.deleteFile(context, normalizePath(remotePath))
    }

    override suspend fun getFileMetadata(context: Context, remotePath: String): ResourceItem? {
        return KaraDavManager.getFileMetadata(context, normalizePath(remotePath))
    }

    override suspend fun downloadText(context: Context, remotePath: String): String? {
        return KaraDavManager.downloadText(context, normalizePath(remotePath))
    }

    override suspend fun uploadJson(context: Context, remotePath: String, json: String): Boolean {
        return KaraDavManager.uploadJson(context, normalizePath(remotePath), json)
    }

    override fun saveSyncTimestamp(context: Context) {
        KaraDavManager.saveSyncTimestamp(context)
    }

    override fun getLastSyncTimestamp(context: Context): Long {
        return KaraDavManager.getLastSyncTimestamp(context)
    }
}

object SyncBackendFactory {
    fun create(context: Context, provider: SyncProvider): SyncBackend {
        val appCtx = context.applicationContext
        return when (provider) {
            SyncProvider.YANDEX_DISK -> YandexSyncBackend(appCtx)
            SyncProvider.KARADAV -> KaraDavSyncBackend(appCtx)
        }
    }

    fun getConfiguredBackends(context: Context): List<SyncBackend> {
        val appCtx = context.applicationContext
        val list = mutableListOf<SyncBackend>()
        if (YandexDiskManager.isAuthorized(appCtx)) {
            list.add(YandexSyncBackend(appCtx))
        }
        if (KaraDavManager.isConfigured(appCtx)) {
            list.add(KaraDavSyncBackend(appCtx))
        }
        return list
    }

    fun getLastSyncTimestampAcrossProviders(context: Context): Long {
        return maxOf(
            YandexDiskManager.getLastSyncTimestamp(context),
            KaraDavManager.getLastSyncTimestamp(context)
        )
    }
}

/**
 * Единый helper для отправки и загрузки прогресса чтения на все настроенные провайдеры
 * (Яндекс Диск и/или KaraDAV).
 */
object CloudProgressSyncHelper {
    private const val TAG = "CloudProgressSyncHelper"

    suspend fun pushProgressToConfiguredBackends(
        context: Context,
        sha1: String,
        progressChar: Int
    ) = withContext(Dispatchers.IO) {
        val backends = SyncBackendFactory.getConfiguredBackends(context)
        if (backends.isEmpty()) return@withContext

        val database = AppDatabase.getDatabase(context)
        val book = database.bookDao().getBookBySha1(sha1) ?: return@withContext
        val effectiveChar = maxOf(progressChar, book.currentProgressChar)
        if (effectiveChar <= 0 && book.currentPageIndex <= 0) {
            Log.d(TAG, "Skipping progress push for unstarted book $sha1")
            return@withContext
        }

        val fileName = book.filePath?.let { File(it).name } ?: "${book.title}.fb2"
        val syncKey = SyncKeyHelper.getSyncKey(fileName, sha1)
        val payload = BookReadingStatus.buildCloudPayload(book, syncKey, overrideCharOffset = effectiveChar)
        val progressAdapter = YandexDiskManager.moshi.adapter(BookProgressPayload::class.java)
        val json = progressAdapter.toJson(payload)

        var anySucceeded = false
        var lastError: Exception? = null

        for (backend in backends) {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            if (!backend.hasNetworkConnection(context)) {
                Log.d(TAG, "Skipping progress push to ${backend.displayName}: no network")
                continue
            }
            try {
                val folder = backend.resolveSyncFolder(context)
                val progressPath = backend.normalizePath("$folder/Progress/$syncKey.json")
                if (!backend.uploadJson(context, progressPath, json)) {
                    backend.ensureDirectory(context, folder)
                    backend.ensureDirectory(context, "$folder/Progress")
                    if (backend.uploadJson(context, progressPath, json)) {
                        anySucceeded = true
                        Log.d(TAG, "Pushed progress to ${backend.displayName} for $syncKey (${payload.progress}%)")
                    }
                } else {
                    anySucceeded = true
                    Log.d(TAG, "Pushed progress to ${backend.displayName} for $syncKey (${payload.progress}%)")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed pushing progress to ${backend.displayName}: ${e.message}")
                lastError = e
            }
        }

        if (!anySucceeded && lastError != null) {
            throw lastError
        }
    }

    suspend fun downloadProgressFromBackend(
        context: Context,
        backend: SyncBackend
    ) = withContext(Dispatchers.IO) {
        if (!backend.isConfigured(context) || !backend.hasNetworkConnection(context)) return@withContext
        try {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            val database = AppDatabase.getDatabase(context)
            val syncFolder = backend.resolveSyncFolder(context)
            val progressFolder = "$syncFolder/Progress"
            val progressItems = backend.listFiles(context, progressFolder)
            if (progressItems.isEmpty()) return@withContext

            val progressAdapter = YandexDiskManager.moshi.adapter(BookProgressPayload::class.java)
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

            val readerPrefs = context.getSharedPreferences("reader_prefs", Context.MODE_PRIVATE)
            val safeProgressManager = SafeProgressManager.getInstance(context)

            for (item in progressItems) {
                currentCoroutineContext().ensureActive()
                if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
                val itemName = item.name
                if (!itemName.endsWith(".json", ignoreCase = true)) continue
                try {
                    val cleanPath = backend.normalizePath(item.path.ifBlank { "$progressFolder/$itemName" })
                    val jsonStr = backend.downloadText(context, cleanPath)
                    if (!jsonStr.isNullOrBlank()) {
                        val cloudProgress = progressAdapter.fromJson(jsonStr) ?: continue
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
                                readerPrefs.edit()
                                    .putInt("book_page_${localBook.sha1}", resolved.pageIndex)
                                    .putInt("book_char_offset_${localBook.sha1}", resolved.charOffset)
                                    .putLong("book_last_timestamp_${localBook.sha1}", resolved.lastReadTime)
                                    .apply()
                                safeProgressManager.saveProgressWithTimestamp(
                                    bookId = localBook.sha1,
                                    pageIndex = resolved.pageIndex,
                                    totalPages = 0,
                                    textOffset = resolved.charOffset,
                                    timestamp = resolved.lastReadTime
                                )
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Error downloading progress file $itemName from ${backend.displayName}: ${e.message}")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed downloading progress from ${backend.displayName}: ${e.message}")
        }
    }
}
