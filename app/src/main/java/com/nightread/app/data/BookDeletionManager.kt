package com.nightread.app.data

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class BookDeletionResult(
    val deletedFromLibrary: Int,
    val deletedFiles: Int,
    val missingFiles: Int,
    val failedFiles: Int
)

/**
 * Централизованный менеджер безопасного одиночного и пакетного удаления книг:
 * - удаляет записи из базы данных и чистит кэш/прогресс/обложки;
 * - регистрирует удалённые книги в deleted_books, чтобы автоскан и облачная синхронизация
 *   не возвращали их обратно;
 * - при включённом флаге deleteFromDevice физически удаляет файлы с устройства.
 */
object BookDeletionManager {
    private const val TAG = "BookDeletionManager"

    fun normalizePath(path: String): String {
        val clean = if (path.startsWith("file://")) {
            Uri.parse(path).path ?: path.removePrefix("file://")
        } else {
            path
        }
        return if (clean.startsWith("/sdcard/")) {
            "/storage/emulated/0/" + clean.removePrefix("/sdcard/")
        } else {
            clean
        }
    }

    suspend fun deleteBooks(
        context: Context,
        books: List<BookEntity>,
        deleteFromDevice: Boolean,
        recordAsDeleted: Boolean = true
    ): BookDeletionResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val uniqueBooks = books.distinctBy { it.sha1 }
        if (uniqueBooks.isEmpty()) {
            return@withContext BookDeletionResult(0, 0, 0, 0)
        }

        val db = AppDatabase.getDatabase(appContext)
        val bookDao = db.bookDao()
        val deletedBookDao = db.deletedBookDao()
        val sha1List = uniqueBooks.map { it.sha1 }
        val sha1Set = sha1List.toHashSet()

        // Собираем пути файлов, которые всё ещё используются другими книгами в библиотеке
        val remainingReferencedPaths = HashSet<String>()
        try {
            val allBooks = bookDao.getAllBooksSync()
            for (b in allBooks) {
                if (b.sha1 !in sha1Set && !b.filePath.isNullOrBlank()) {
                    remainingReferencedPaths.add(normalizePath(b.filePath))
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to inspect remaining books before deletion", e)
        }

        val now = System.currentTimeMillis()
        if (recordAsDeleted) {
            val deletedRecords = uniqueBooks.map { book ->
                DeletedBook(
                    sha1 = book.sha1,
                    filePath = book.filePath?.takeIf { it.isNotBlank() }?.let { normalizePath(it) },
                    deletedAt = now
                )
            }
            deletedRecords.chunked(200).forEach { chunk ->
                try {
                    deletedBookDao.insertAll(chunk)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed recording deleted_books chunk", e)
                }
            }
        }

        // Удаляем книги из таблицы books
        sha1List.chunked(200).forEach { chunk ->
            try {
                bookDao.deleteBooksBySha1s(chunk)
            } catch (e: Exception) {
                Log.e(TAG, "Failed deleting books chunk from DB", e)
            }
        }

        // Удаляем кэш сканера для соответствующих путей (исходных и нормализованных)
        val pathsToUncache = uniqueBooks
            .mapNotNull { it.filePath?.takeIf { p -> p.isNotBlank() } }
            .flatMap { raw -> listOf(raw, normalizePath(raw)) }
            .distinct()
        if (pathsToUncache.isNotEmpty()) {
            pathsToUncache.chunked(200).forEach { chunk ->
                try {
                    db.bookCacheDao().deleteByPaths(chunk)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed cleaning book_cache chunk", e)
                }
            }
        }

        // Чистим прогресс чтения и SharedPreferences
        try {
            SafeProgressManager.getInstance(appContext).clearProgress(sha1List)
        } catch (e: Exception) {
            Log.w(TAG, "Failed clearing SafeProgressManager entries", e)
        }

        try {
            val readerPrefs = appContext.getSharedPreferences("reader_prefs", Context.MODE_PRIVATE)
            val editor = readerPrefs.edit()
            val lastReadSha1 = readerPrefs.getString(SettingsManager.KEY_LAST_READ_BOOK_SHA1, null)
            if (lastReadSha1 != null && lastReadSha1 in sha1Set) {
                editor.remove(SettingsManager.KEY_LAST_READ_BOOK_SHA1)
            }
            for (sha1 in sha1List) {
                editor.remove("book_page_$sha1")
                    .remove("book_total_pages_$sha1")
                    .remove("book_char_offset_$sha1")
                    .remove("book_last_timestamp_$sha1")
            }
            editor.apply()
        } catch (e: Exception) {
            Log.w(TAG, "Failed clearing reader_prefs", e)
        }

        // Чистим кэш документов, временные HTML/content и обложки
        try {
            ReaderDocumentCache.clear()
        } catch (e: Throwable) {
            Log.w(TAG, "Failed clearing ReaderDocumentCache", e)
        }

        val filesRoot = runCatching { appContext.filesDir.canonicalPath }.getOrDefault(appContext.filesDir.absolutePath)
        val cacheRoot = runCatching { appContext.cacheDir.canonicalPath }.getOrDefault(appContext.cacheDir.absolutePath)

        for (book in uniqueBooks) {
            val sha1 = book.sha1
            deleteQuietly(File(appContext.cacheDir, "$sha1.html"))
            deleteQuietly(File(appContext.cacheDir, "$sha1.content"))
            for (suffix in BookHtmlCleaner.LEGACY_CACHE_SUFFIXES) {
                deleteQuietly(File(appContext.cacheDir, "$sha1$suffix"))
            }
            deleteQuietly(File(appContext.cacheDir, "$sha1${BookHtmlCleaner.RICH_CACHE_SUFFIX}"))
            deleteQuietly(BookMediaHelper.getNotesCacheFile(appContext, sha1))
            val safeSha1 = sha1.ifBlank { "default" }.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val mediaDir = File(appContext.cacheDir, "reader_media/$safeSha1")
            if (mediaDir.exists()) {
                runCatching { mediaDir.deleteRecursively() }
            }
            deleteQuietly(File(appContext.filesDir, "covers/cover_$sha1.jpg"))
            deleteQuietly(File(appContext.filesDir, "covers/$sha1.jpg"))

            book.coverPath?.takeIf { it.isNotBlank() }?.let { coverPath ->
                try {
                    val coverFile = File(coverPath)
                    val coverCanonical = coverFile.canonicalPath
                    if (coverCanonical.startsWith(filesRoot) || coverCanonical.startsWith(cacheRoot)) {
                        deleteQuietly(coverFile)
                    }
                } catch (e: Throwable) {
                    Log.w(TAG, "Failed cleaning cover file: $coverPath", e)
                }
            }
        }

        var deletedFiles = 0
        var missingFiles = 0
        var failedFiles = 0
        val unlinkedFilePaths = ArrayList<String>()

        if (deleteFromDevice) {
            val candidateFilePaths = LinkedHashSet<String>()
            val candidateContentUris = LinkedHashSet<String>()

            for (book in uniqueBooks) {
                val rawPath = book.filePath?.takeIf { it.isNotBlank() }
                if (rawPath != null) {
                    if (rawPath.startsWith("content://")) {
                        candidateContentUris.add(rawPath)
                    } else {
                        val normalized = normalizePath(rawPath)
                        if (normalized !in remainingReferencedPaths) {
                            candidateFilePaths.add(normalized)
                        }
                    }
                }

                // Также проверяем внутренние копии в filesDir/books и filesDir/imported по SHA-1
                listOf("books", "imported").forEach { subDirName ->
                    val dir = File(appContext.filesDir, subDirName)
                    if (dir.exists() && dir.isDirectory) {
                        dir.listFiles()?.forEach { child ->
                            if (child.isFile && child.name.startsWith("${book.sha1}.")) {
                                val normChild = normalizePath(child.absolutePath)
                                if (normChild !in remainingReferencedPaths) {
                                    candidateFilePaths.add(normChild)
                                }
                            }
                        }
                    }
                }
            }

            for (path in candidateFilePaths) {
                val f = File(path)
                if (!f.exists()) {
                    missingFiles++
                    continue
                }
                try {
                    if (f.delete()) {
                        deletedFiles++
                        unlinkedFilePaths.add(f.absolutePath)
                    } else {
                        failedFiles++
                        Log.w(TAG, "Failed to delete file from device: $path")
                    }
                } catch (e: Exception) {
                    failedFiles++
                    Log.e(TAG, "Security/IO error deleting file: $path", e)
                }
            }

            for (uriStr in candidateContentUris) {
                try {
                    val uri = Uri.parse(uriStr)
                    val doc = DocumentFile.fromSingleUri(appContext, uri)
                    if (doc == null || !doc.exists()) {
                        missingFiles++
                    } else if (doc.delete()) {
                        deletedFiles++
                    } else {
                        failedFiles++
                    }
                } catch (e: Exception) {
                    failedFiles++
                    Log.e(TAG, "Failed deleting SAF document URI: $uriStr", e)
                }
            }

            if (unlinkedFilePaths.isNotEmpty()) {
                try {
                    MediaScannerConnection.scanFile(appContext, unlinkedFilePaths.toTypedArray(), null, null)
                } catch (e: Exception) {
                    Log.w(TAG, "MediaScannerConnection notification failed", e)
                }
            }
        }

        // Удаляем книги из настроенных облачных хранилищ (Яндекс Диск / WebDAV), если устройство в сети
        try {
            deleteFromConfiguredCloudBackends(appContext, uniqueBooks, db.cloudFileDao())
        } catch (e: Exception) {
            Log.w(TAG, "Failed deleting books from cloud backends", e)
        }

        Log.d(
            TAG,
            "Deleted ${uniqueBooks.size} books from library (deleteFromDevice=$deleteFromDevice: deletedFiles=$deletedFiles, missingFiles=$missingFiles, failedFiles=$failedFiles)"
        )

        BookDeletionResult(
            deletedFromLibrary = uniqueBooks.size,
            deletedFiles = deletedFiles,
            missingFiles = missingFiles,
            failedFiles = failedFiles
        )
    }

    private suspend fun deleteFromConfiguredCloudBackends(
        context: Context,
        books: List<BookEntity>,
        cloudFileDao: CloudFileDao
    ) {
        val backends = try {
            SyncBackendFactory.getConfiguredBackends(context)
        } catch (e: Exception) {
            Log.w(TAG, "Failed retrieving configured backends for cloud deletion", e)
            emptyList()
        }
        if (backends.isEmpty()) return

        for (backend in backends) {
            if (!backend.hasNetworkConnection(context)) {
                Log.d(TAG, "Skipping immediate cloud deletion on ${backend.displayName}: no network")
                continue
            }
            try {
                val syncFolder = runCatching { backend.resolveSyncFolder(context) }.getOrNull()
                if (syncFolder.isNullOrBlank()) continue
                val progressFolder = backend.normalizePath("$syncFolder/Progress")
                val metaFolder = backend.normalizePath("$syncFolder/Meta")

                for (book in books) {
                    val sha1 = book.sha1
                    val rawPath = book.filePath
                    val originalName = rawPath?.let { File(it).name } ?: "${book.title}.fb2"
                    val syncKey = SyncKeyHelper.getSyncKey(originalName, sha1)

                    val remotePathsToDelete = LinkedHashSet<String>()
                    // Cached paths for this sha1
                    try {
                        val cached = cloudFileDao.getBySha1(sha1)
                        for (c in cached) {
                            if (c.path.isNotBlank()) remotePathsToDelete.add(c.path)
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Error looking up cloud cache for $sha1", e)
                    }

                    // Standard paths in sync folder
                    remotePathsToDelete.add(backend.normalizePath("$syncFolder/$originalName"))
                    if (originalName.endsWith(".fb2", ignoreCase = true)) {
                        remotePathsToDelete.add(backend.normalizePath("$syncFolder/$originalName.zip"))
                    } else if (originalName.endsWith(".fb2.zip", ignoreCase = true)) {
                        remotePathsToDelete.add(backend.normalizePath("$syncFolder/${originalName.removeSuffix(".zip")}"))
                    }
                    if (book.title.isNotBlank()) {
                        remotePathsToDelete.add(backend.normalizePath("$syncFolder/${book.title}.fb2"))
                        remotePathsToDelete.add(backend.normalizePath("$syncFolder/${book.title}.fb2.zip"))
                        remotePathsToDelete.add(backend.normalizePath("$syncFolder/${book.title}.epub"))
                    }

                    for (rPath in remotePathsToDelete) {
                        try {
                            backend.deleteFile(context, rPath)
                            cloudFileDao.deleteByPath(rPath)
                            cloudFileDao.deleteByPath(backend.cachePathKey(rPath))
                        } catch (e: Exception) {
                            Log.w(TAG, "Failed deleting $rPath on ${backend.displayName}", e)
                        }
                    }

                    // Remote Progress files
                    if (syncKey.isNotBlank()) {
                        runCatching { backend.deleteFile(context, backend.normalizePath("$progressFolder/$syncKey.json")) }
                    }
                    if (sha1.isNotBlank()) {
                        runCatching { backend.deleteFile(context, backend.normalizePath("$progressFolder/$sha1.json")) }
                    }

                    // Remote Meta files (notes / bookmarks)
                    if (syncKey.isNotBlank()) {
                        runCatching { backend.deleteFile(context, backend.normalizePath("$metaFolder/$syncKey.json")) }
                    }
                    if (sha1.isNotBlank()) {
                        runCatching { backend.deleteFile(context, backend.normalizePath("$metaFolder/$sha1.json")) }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error performing cloud deletion on ${backend.displayName}", e)
            }
        }
    }

    private fun deleteQuietly(file: File) {
        try {
            if (file.exists()) file.delete()
        } catch (_: Throwable) {}
    }
}
