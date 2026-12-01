package com.nightread.app.data

import android.content.Context
import android.os.Environment
import android.util.Log
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

data class DuplicateFile(
    val filePath: String,
    val size: Long,
    val isRecommended: Boolean,
    var isSelected: Boolean = false
)

data class DuplicateGroup(
    val sha1: String,
    val title: String,
    val author: String,
    val files: List<DuplicateFile>
)

class CleanupManager(
    private val context: Context,
    private val bookDao: BookDao
) {
    private val TAG = "CleanupManager"

    suspend fun findDuplicates(
        onProgress: (current: Int, total: Int, status: String) -> Unit
    ): List<DuplicateGroup> = withContext(Dispatchers.IO) {
        onProgress(0, 0, "Сбор списка файлов...")
        
        val paths = listOf(
            Environment.getExternalStorageDirectory(),
            File(Environment.getExternalStorageDirectory(), "Download"),
            File(Environment.getExternalStorageDirectory(), "Documents"),
            File(Environment.getExternalStorageDirectory(), "Books")
        )

        val filesToProcess = mutableListOf<File>()
        val gatheredPaths = HashSet<String>()
        for (path in paths) {
            try {
                if (path.exists() && path.isDirectory && path.canRead()) {
                    val tempFileList = mutableListOf<File>()
                    gatherFilesRecursive(path, tempFileList, 0)
                    for (file in tempFileList) {
                        val canonical = file.canonicalPath
                        if (!gatheredPaths.contains(canonical)) {
                            gatheredPaths.add(canonical)
                            filesToProcess.add(file)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error gathering files from path: ${path.absolutePath}", e)
            }
        }

        val totalFiles = filesToProcess.size
        if (totalFiles == 0) {
            return@withContext emptyList<DuplicateGroup>()
        }

        // Get all books from DB to match metadata
        val allBooks = try {
            bookDao.getAllBooks().first()
        } catch (e: Exception) {
            Log.e(TAG, "Error fetching books from database", e)
            emptyList()
        }
        val booksMap = allBooks.associateBy { it.sha1 }
        val booksByPath = HashMap<String, BookEntity>(allBooks.size * 2)
        for (b in allBooks) {
            val p = b.filePath ?: continue
            booksByPath[p] = b
            try {
                booksByPath[File(p).canonicalPath] = b
            } catch (_: Throwable) {}
        }

        fun findDbBook(file: File): BookEntity? {
            return booksByPath[file.absolutePath] ?: try {
                booksByPath[file.canonicalPath]
            } catch (_: Throwable) {
                null
            }
        }

        fun computeSha256(file: File): String? = try {
            val md = java.security.MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buf = ByteArray(16384)
                var read = input.read(buf)
                while (read != -1) {
                    md.update(buf, 0, read)
                    read = input.read(buf)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            null
        }

        // 1. Group by exact SHA-256 / content SHA-1 hash
        val hashGroups = mutableMapOf<String, MutableList<File>>()
        val fileToSyntheticEntity = HashMap<String, BookEntity>(totalFiles)
        for ((index, file) in filesToProcess.withIndex()) {
            val progressText = "Анализ файла [${index + 1}/$totalFiles]: ${file.name}"
            onProgress(index + 1, totalFiles, progressText)

            val sha256 = computeSha256(file)
            val key = sha256 ?: Sha1Helper.computeSha1FromContent(file)
            if (key != null) {
                hashGroups.getOrPut(key) { mutableListOf() }.add(file)
            }

            val dbBook = findDbBook(file)
            val entity = dbBook?.copy(
                filePath = file.absolutePath,
                fileSize = if (dbBook.fileSize > 0L) dbBook.fileSize else file.length()
            ) ?: BookEntity(
                sha1 = key ?: file.absolutePath,
                title = BookDeduplicator.normalizeFilenameStem(file.name).ifBlank { file.nameWithoutExtension },
                author = "Неизвестен",
                filePath = file.absolutePath,
                fileSize = file.length()
            )
            fileToSyntheticEntity[file.absolutePath] = entity
        }

        val fileGroups = LinkedHashMap<String, MutableList<File>>()
        val groupedPaths = HashSet<String>()
        for ((hashKey, files) in hashGroups) {
            if (files.size > 1) {
                fileGroups[hashKey] = files
                files.forEach { groupedPaths.add(it.absolutePath) }
            }
        }

        // 2. Group remaining files with different SHA-1 via BookDeduplicator
        // (normalized title + author, series + index, annotation, exact size + filename stem)
        val dedupIndex = BookDeduplicationIndex()
        val metaGroupRepresentativeBySha1 = HashMap<String, String>() // representative sha1 -> groupKey
        val metaGroups = LinkedHashMap<String, MutableList<File>>()
        var metaGroupCounter = 0

        for (file in filesToProcess) {
            if (groupedPaths.contains(file.absolutePath)) continue
            val entity = fileToSyntheticEntity[file.absolutePath] ?: continue
            val match = dedupIndex.findDuplicate(entity)
            if (match != null) {
                val repSha1 = match.existing.sha1
                val groupKey = metaGroupRepresentativeBySha1.getOrPut(repSha1) {
                    metaGroupCounter++
                    "meta:$metaGroupCounter"
                }
                val groupList = metaGroups.getOrPut(groupKey) {
                    val existingFile = match.existing.filePath?.let { File(it) }
                    if (existingFile != null && existingFile.absolutePath != file.absolutePath) {
                        mutableListOf(existingFile)
                    } else {
                        mutableListOf()
                    }
                }
                if (groupList.none { it.absolutePath == file.absolutePath }) {
                    groupList.add(file)
                }
            } else {
                dedupIndex.addOrUpdate(entity)
            }
        }
        for ((metaKey, files) in metaGroups) {
            if (files.size > 1) {
                fileGroups[metaKey] = files
                files.forEach { groupedPaths.add(it.absolutePath) }
            }
        }

        // 3. Fallback: remaining files with identical normalized filename stem (length >= 5) and no conflicting known authors
        val stemGroups = LinkedHashMap<String, MutableList<File>>()
        for (file in filesToProcess) {
            if (groupedPaths.contains(file.absolutePath)) continue
            val stem = BookDeduplicator.normalizeFilenameStem(file.name)
            if (stem.length >= 5) {
                stemGroups.getOrPut(stem) { mutableListOf() }.add(file)
            }
        }
        for ((stemKey, files) in stemGroups) {
            if (files.size > 1) {
                // Verify we aren't merging two books with different known authors
                val knownAuthors = files.mapNotNull { f ->
                    findDbBook(f)?.author?.takeIf { !BookDeduplicator.isUnknownAuthor(it) }
                }
                val authorsConflict = knownAuthors.size >= 2 && knownAuthors.drop(1).any { other ->
                    !BookDeduplicator.authorsMatch(knownAuthors.first(), other)
                }
                if (!authorsConflict) {
                    fileGroups["name:$stemKey"] = files
                }
            }
        }

        // Filter groups with size > 1
        val duplicateGroups = mutableListOf<DuplicateGroup>()
        for ((groupKey, files) in fileGroups) {
            if (files.size > 1) {
                val dbBook = booksMap[groupKey] ?: files.firstNotNullOfOrNull { findDbBook(it) }
                val title = dbBook?.title ?: files.first().nameWithoutExtension
                val author = dbBook?.author ?: "Неизвестен"

                // Decide recommendation: prefer file with DB reading progress, then /Books/ folder, then shorter path
                var recommendedFileIndex = 0
                var maxScore = Int.MIN_VALUE
                for ((i, file) in files.withIndex()) {
                    var score = 0
                    val bookForFile = findDbBook(file)
                    if (bookForFile != null) {
                        if (bookForFile.currentProgressChar > 0 || bookForFile.currentPageIndex > 0) score += 30
                        if (bookForFile.isFavorite) score += 15
                    }
                    if (file.absolutePath.lowercase().contains("/books/")) {
                        score += 10
                    } else if (file.absolutePath.lowercase().contains("books")) {
                        score += 5
                    }
                    score -= file.absolutePath.length / 10
                    if (score > maxScore) {
                        maxScore = score
                        recommendedFileIndex = i
                    }
                }

                val duplicateFiles = files.mapIndexed { i, file ->
                    val isRec = i == recommendedFileIndex
                    DuplicateFile(
                        filePath = file.absolutePath,
                        size = file.length(),
                        isRecommended = isRec,
                        isSelected = !isRec
                    )
                }

                duplicateGroups.add(
                    DuplicateGroup(
                        sha1 = groupKey,
                        title = title,
                        author = author,
                        files = duplicateFiles
                    )
                )
            }
        }

        duplicateGroups
    }

    private fun gatherFilesRecursive(dir: File, list: MutableList<File>, depth: Int) {
        if (depth > 6) return
        if (!dir.exists() || !dir.isDirectory || !dir.canRead()) return
        val files = dir.listFiles() ?: return
        for (file in files) {
            if (file.isDirectory) {
                val name = file.name.lowercase()
                if (name.startsWith(".") || 
                    name == "android" || 
                    name == "data" || 
                    name == "obb" || 
                    name == "system" || 
                    name == "vendor" || 
                    name == "cache" || 
                    name == "temp" || 
                    name == "dcim" || 
                    name == "pictures" || 
                    name == "alarms" || 
                    name == "notifications" || 
                    name == "ringtones" || 
                    name == "podcasts"
                ) {
                    continue
                }
                gatherFilesRecursive(file, list, depth + 1)
            } else {
                val ext = file.extension.lowercase()
                if (ext == "fb2" || ext == "fb3" || ext == "zip" || ext == "epub" ||
                    ext == "mobi" || ext == "azw" || ext == "azw3" || ext == "fbz"
                ) {
                    if (file.length() > 0 && file.length() < 100 * 1024 * 1024) {
                        list.add(file)
                    }
                }
            }
        }
    }

    /**
     * Deletes the specified files, updates database records (including non-SHA1 meta/name groups).
     * Returns Pair(deletedCount, freedSpaceBytes)
     */
    suspend fun executeCleanup(
        filesToDelete: List<DuplicateFile>,
        groups: List<DuplicateGroup>
    ): Pair<Int, Long> = withContext(Dispatchers.IO) {
        var deletedCount = 0
        var freedSpace = 0L

        val allBooks = try { bookDao.getAllBooksSync() } catch (_: Exception) { emptyList() }
        val booksByPath = HashMap<String, BookEntity>(allBooks.size * 2)
        for (b in allBooks) {
            val p = b.filePath ?: continue
            booksByPath[p] = b
            try { booksByPath[File(p).canonicalPath] = b } catch (_: Throwable) {}
        }

        // Group files to delete by group key
        val deletePathsByGroup = filesToDelete.groupBy { df ->
            groups.find { g -> g.files.any { f -> f.filePath == df.filePath } }?.sha1 ?: ""
        }

        for ((groupKey, dfs) in deletePathsByGroup) {
            if (groupKey.isEmpty()) continue

            val group = groups.find { it.sha1 == groupKey } ?: continue
            val deletedPaths = dfs.map { it.filePath }.toSet()
            val survivingFiles = group.files.filter { !deletedPaths.contains(it.filePath) }

            // Physically delete selected files
            for (df in dfs) {
                val file = File(df.filePath)
                if (file.exists()) {
                    val size = file.length()
                    try {
                        if (file.delete()) {
                            freedSpace += size
                            deletedCount++
                        } else {
                            Log.e(TAG, "Failed physical delete: ${df.filePath}")
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Error physically deleting file ${df.filePath}", e)
                    }
                } else {
                    deletedCount++
                }
            }

            // Database updates: handle both same-SHA1 and cross-SHA1 (meta:/name:) groups properly
            val survivingBook = survivingFiles.firstNotNullOfOrNull { sf ->
                booksByPath[sf.filePath]
            } ?: bookDao.getBookBySha1(groupKey)

            val deletedPathBooks = deletedPaths.mapNotNull { dp -> booksByPath[dp] }
                .distinctBy { it.sha1 }

            if (survivingFiles.isEmpty()) {
                for (b in deletedPathBooks) {
                    bookDao.deleteBookBySha1(b.sha1)
                }
                if (deletedPathBooks.isEmpty()) {
                    bookDao.getBookBySha1(groupKey)?.let { bookDao.deleteBookBySha1(it.sha1) }
                }
            } else {
                val primarySurvivingPath = survivingFiles.first().filePath
                for (deletedBook in deletedPathBooks) {
                    if (survivingBook != null && survivingBook.sha1 != deletedBook.sha1) {
                        // Merge progress/favorites from deleted duplicate onto surviving book, then remove duplicate row
                        val merged = BookDeduplicator.mergeDuplicate(
                            survivingBook.copy(filePath = survivingBook.filePath ?: primarySurvivingPath),
                            deletedBook.copy(filePath = null)
                        )
                        try {
                            bookDao.updateBook(merged)
                            bookDao.deleteBookBySha1(deletedBook.sha1)
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed merging/deleting duplicate DB row ${deletedBook.sha1}", e)
                        }
                    } else {
                        // Same book record pointed to the deleted path -> repoint to surviving path
                        try {
                            bookDao.updateFilePath(deletedBook.sha1, primarySurvivingPath)
                            Log.d(TAG, "Updated database path for book ${deletedBook.sha1} to $primarySurvivingPath")
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed database path update for book ${deletedBook.sha1}", e)
                        }
                    }
                }
            }
        }

        try {
            com.nightread.app.scanner.ScannerPreferences(context).clearDuplicateSkippedCache()
        } catch (_: Throwable) {}

        Pair(deletedCount, freedSpace)
    }
}
