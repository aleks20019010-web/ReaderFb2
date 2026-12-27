package com.nightread.app.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.asRequestBody
import retrofit2.HttpException
import java.io.File

class CloudFileService(private val context: Context) {
    private val api = YandexDiskManager.api
    private val TAG = "CloudFileService"

    suspend fun getFileList(path: String): List<ResourceItem> {
        val token = YandexDiskManager.getToken(context) ?: return emptyList()
        val authHeader = "OAuth $token"
        val allFiles = YandexDiskManager.getAllFilesFromFolder(context, authHeader, path)
        return allFiles.filter { item ->
            val name = item.name.lowercase()
            com.nightread.app.data.BookFormatHelper.isSupported(name) || name.endsWith(".zip")
        }
    }

    suspend fun downloadFile(remotePath: String, destinationFile: File): Boolean {
        val token = YandexDiskManager.getToken(context)
            ?: throw java.io.IOException("Ошибка авторизации Яндекс Диска: отсутствует токен")
        val authHeader = "OAuth $token"
        val cleanPath = YandexDiskManager.normalizePath(remotePath)
        try {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            val linkResponse = api.getDownloadLink(authHeader, cleanPath)
            val responseBody = api.downloadFile(linkResponse.href)
            destinationFile.parentFile?.let { if (!it.exists()) it.mkdirs() }
            destinationFile.outputStream().use { output ->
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
            return true
        } catch (e: CancellationException) {
            runCatching { if (destinationFile.exists()) destinationFile.delete() }
            throw e
        } catch (e: HttpException) {
            runCatching { if (destinationFile.exists()) destinationFile.delete() }
            if (e.code() == 401) {
                Log.e(TAG, "Token expired while downloading $cleanPath. Clearing token.")
                YandexDiskManager.clearToken(context)
            }
            Log.e(TAG, "HTTP ${e.code()} downloading $cleanPath", e)
            throw e
        } catch (e: Exception) {
            runCatching { if (destinationFile.exists()) destinationFile.delete() }
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            Log.e(TAG, "Failed to download $cleanPath", e)
            throw e
        }
    }

    suspend fun uploadFile(
        localFile: File,
        remotePath: String,
        onProgress: ((bytesWritten: Long, totalBytes: Long) -> Unit)? = null
    ): Boolean {
        val token = YandexDiskManager.getToken(context)
            ?: throw java.io.IOException("Ошибка авторизации Яндекс Диска: отсутствует токен")
        val authHeader = "OAuth $token"
        val cleanPath = YandexDiskManager.normalizePath(remotePath)
        try {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            val linkResponse = try {
                api.getUploadLink(authHeader, cleanPath)
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpException) {
                if (e.code() == 404 || e.code() == 409) {
                    val parent = cleanPath.substringBeforeLast("/", "")
                    if (parent.isNotEmpty()) {
                        YandexSyncBackend(context.applicationContext).ensureDirectory(context.applicationContext, parent)
                        api.getUploadLink(authHeader, cleanPath)
                    } else {
                        throw e
                    }
                } else {
                    throw e
                }
            }
            val baseBody = localFile.asRequestBody("application/octet-stream".toMediaType())
            val requestBody = if (onProgress != null) {
                val totalSize = localFile.length()
                var lastUpdateBytes = 0L
                val updateThreshold = 50L * 1024L
                ProgressRequestBody(baseBody) { bytesWritten, total ->
                    val currentTotal = if (total > 0) total else totalSize
                    if (bytesWritten < lastUpdateBytes) {
                        lastUpdateBytes = 0L
                    }
                    if (bytesWritten - lastUpdateBytes >= updateThreshold || bytesWritten >= currentTotal) {
                        lastUpdateBytes = bytesWritten
                        onProgress(bytesWritten, currentTotal)
                    }
                }
            } else {
                baseBody
            }
            val response = api.uploadFile(linkResponse.href, requestBody)
            if (!response.isSuccessful) {
                if (response.code() == 401) {
                    Log.e(TAG, "Token expired while uploading $cleanPath. Clearing token.")
                    YandexDiskManager.clearToken(context)
                }
                Log.e(TAG, "Upload failed for $cleanPath with HTTP ${response.code()}")
                throw HttpException(response)
            }
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpException) {
            if (e.code() == 401) {
                Log.e(TAG, "Token expired getting upload link for $cleanPath. Clearing token.")
                YandexDiskManager.clearToken(context)
            }
            Log.e(TAG, "HTTP ${e.code()} uploading $cleanPath", e)
            throw e
        } catch (e: Exception) {
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            Log.e(TAG, "Failed to upload $cleanPath", e)
            throw e
        }
    }

    suspend fun deleteFile(remotePath: String): Boolean {
        val token = YandexDiskManager.getToken(context) ?: return false
        val authHeader = "OAuth $token"
        val cleanPath = YandexDiskManager.normalizePath(remotePath)
        return try {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            val response = api.deleteResource(authHeader, cleanPath)
            if (response.code() == 404) {
                Log.d(TAG, "Delete resource $cleanPath: already removed (HTTP 404)")
                true
            } else if (!response.isSuccessful) {
                if (response.code() == 401) {
                    YandexDiskManager.clearToken(context)
                }
                Log.e(TAG, "Delete failed for $cleanPath with HTTP ${response.code()}")
                false
            } else {
                true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpException) {
            if (e.code() == 404) {
                Log.d(TAG, "Delete resource $cleanPath: already removed (HTTP 404)")
                return true
            }
            if (e.code() == 401) {
                YandexDiskManager.clearToken(context)
            }
            Log.e(TAG, "HTTP ${e.code()} deleting $cleanPath", e)
            false
        } catch (e: Exception) {
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            Log.e(TAG, "Failed to delete $cleanPath", e)
            false
        }
    }
}
