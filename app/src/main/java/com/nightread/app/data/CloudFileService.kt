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
        val token = YandexDiskManager.getToken(context) ?: return false
        val authHeader = "OAuth $token"
        val cleanPath = YandexDiskManager.normalizePath(remotePath)
        return try {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            val linkResponse = api.getDownloadLink(authHeader, cleanPath)
            val responseBody = api.downloadFile(linkResponse.href)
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
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpException) {
            if (e.code() == 401) {
                Log.e(TAG, "Token expired while downloading $cleanPath. Clearing token.")
                YandexDiskManager.clearToken(context)
            }
            Log.e(TAG, "HTTP ${e.code()} downloading $cleanPath", e)
            false
        } catch (e: Exception) {
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            Log.e(TAG, "Failed to download $cleanPath", e)
            false
        }
    }

    suspend fun uploadFile(
        localFile: File,
        remotePath: String,
        onProgress: ((bytesWritten: Long, totalBytes: Long) -> Unit)? = null
    ): Boolean {
        val token = YandexDiskManager.getToken(context) ?: return false
        val authHeader = "OAuth $token"
        val cleanPath = YandexDiskManager.normalizePath(remotePath)
        return try {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            val linkResponse = api.getUploadLink(authHeader, cleanPath)
            val baseBody = localFile.asRequestBody("application/octet-stream".toMediaType())
            val requestBody = if (onProgress != null) {
                val totalSize = localFile.length()
                var lastUpdateBytes = 0L
                val updateThreshold = 50L * 1024L
                ProgressRequestBody(baseBody) { bytesWritten, total ->
                    val currentTotal = if (total > 0) total else totalSize
                    if (bytesWritten - lastUpdateBytes >= updateThreshold || bytesWritten == currentTotal) {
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
                false
            } else {
                true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpException) {
            if (e.code() == 401) {
                Log.e(TAG, "Token expired getting upload link for $cleanPath. Clearing token.")
                YandexDiskManager.clearToken(context)
            }
            Log.e(TAG, "HTTP ${e.code()} uploading $cleanPath", e)
            false
        } catch (e: Exception) {
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            Log.e(TAG, "Failed to upload $cleanPath", e)
            false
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
            if (!response.isSuccessful) {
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
