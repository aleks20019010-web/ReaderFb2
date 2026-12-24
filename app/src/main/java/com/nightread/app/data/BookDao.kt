package com.nightread.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class BookImportBatchResult(
    val addedCount: Int,
    val duplicateFilePaths: List<String>
)

data class BookMaintenanceRow(
    val sha1: String,
    val title: String,
    val author: String?,
    val filePath: String?,
    val fileSize: Long,
    val coverPath: String?
)

data class BookSeriesBackfillRow(
    val sha1: String,
    val title: String,
    val filePath: String?,
    val series: String?,
    val seriesIndex: Int?
)

data class BookSeriesBackfillUpdate(
    val sha1: String,
    val series: String?,
    val seriesIndex: Int?
)

data class BookBackupRow(
    val sha1: String,
    val title: String,
    val author: String?,
    val series: String?,
    val seriesIndex: Int?,
    val currentProgressChar: Int,
    val currentPageIndex: Int,
    val totalCharacters: Int,
    val lastReadTime: Long,
    val isFavorite: Boolean,
    val isWantToRead: Boolean,
    val category: String,
    val language: String?
)

data class BookProgressOffsetRow(
    val sha1: String,
    val currentProgressChar: Int
)

@Dao
interface BookDao {
    @Query("SELECT * FROM books ORDER BY lastReadTime DESC")
    fun getAllBooks(): Flow<List<BookEntity>>

    @Query("SELECT * FROM books")
    suspend fun getAllBooksSync(): List<BookEntity>

    @Query("SELECT sha1, title, author, filePath, fileSize, coverPath FROM books")
    suspend fun getBooksForMaintenance(): List<BookMaintenanceRow>

    @Query("SELECT sha1, title, author, series, seriesIndex, currentProgressChar, currentPageIndex, totalCharacters, lastReadTime, isFavorite, isWantToRead, category, language FROM books")
    suspend fun getBooksForBackup(): List<BookBackupRow>

    @Query("SELECT * FROM books WHERE currentProgressChar > 0 OR currentPageIndex > 0 OR lastReadTime > 0")
    suspend fun getBooksWithProgressSync(): List<BookEntity>

    @Query("SELECT sha1, currentProgressChar FROM books WHERE currentProgressChar > 0 OR currentPageIndex > 0")
    suspend fun getStartedBookOffsets(): List<BookProgressOffsetRow>

    @Query("SELECT * FROM books WHERE title LIKE :query OR author LIKE :query ORDER BY lastReadTime DESC")
    fun searchBooks(query: String): Flow<List<BookEntity>>

    @Query("SELECT sha1 FROM books")
    suspend fun getAllSha1s(): List<String>

    @Query("SELECT DISTINCT filePath FROM books WHERE filePath IS NOT NULL")
    suspend fun getAllBookPaths(): List<String>

    @Query("UPDATE books SET filePath = :newPath WHERE sha1 = :sha1")
    suspend fun updateFilePath(sha1: String, newPath: String)

    @Query("UPDATE books SET coverPath = :coverPath WHERE sha1 = :sha1")
    suspend fun updateCoverPath(sha1: String, coverPath: String)

    @Query("SELECT sha1, title, filePath, series, seriesIndex FROM books WHERE series IS NULL OR TRIM(series) = '' OR seriesIndex IS NULL")
    suspend fun getBooksNeedingSeriesBackfill(): List<BookSeriesBackfillRow>

    @Query("UPDATE books SET series = :series, seriesIndex = :seriesIndex WHERE sha1 = :sha1")
    suspend fun updateSeriesMetadata(sha1: String, series: String?, seriesIndex: Int?)

    @androidx.room.Transaction
    suspend fun applySeriesBackfillBatch(updates: List<BookSeriesBackfillUpdate>) {
        for (update in updates) {
            updateSeriesMetadata(update.sha1, update.series, update.seriesIndex)
        }
    }

    @Query("SELECT * FROM books WHERE sha1 = :sha1 LIMIT 1")
    suspend fun getBookBySha1(sha1: String): BookEntity?

    @Query("SELECT * FROM books WHERE sha1 = :sha1")
    suspend fun getBooksBySha1(sha1: String): List<BookEntity>

    @androidx.room.Transaction
    suspend fun insertBookIfUnique(book: BookEntity): Boolean {
        val bySha1 = getBookBySha1(book.sha1)
        if (bySha1 != null) return false
        val allExisting = getAllBooksSync()
        val match = BookDeduplicator.findDuplicate(book, allExisting)
        return if (match == null) {
            insertBook(book)
            true
        } else {
            val merged = BookDeduplicator.mergeDuplicate(match.existing, book)
            if (merged != match.existing) {
                updateBook(merged)
            }
            false
        }
    }

    @androidx.room.Transaction
    suspend fun importOrUpdateBookReturningIsNew(book: BookEntity): Boolean {
        val bySha1 = getBookBySha1(book.sha1)
        if (bySha1 != null) {
            val merged = BookDeduplicator.mergeDuplicate(bySha1, book)
            if (merged != bySha1) {
                updateBook(merged)
            }
            return false
        }
        val allExisting = getAllBooksSync()
        val match = BookDeduplicator.findDuplicate(book, allExisting)
        return if (match != null) {
            android.util.Log.d(
                "BookDao",
                "Duplicate skipped (${match.reason}): '${book.title}' by '${book.author}' matches existing '${match.existing.title}' (${match.existing.sha1})"
            )
            val merged = BookDeduplicator.mergeDuplicate(match.existing, book)
            if (merged != match.existing) {
                updateBook(merged)
            }
            false
        } else {
            insertBook(book)
            true
        }
    }

    @androidx.room.Transaction
    suspend fun importOrUpdateBook(book: BookEntity) {
        importOrUpdateBookReturningIsNew(book)
    }

    @androidx.room.Transaction
    suspend fun importOrUpdateBooksWithResult(books: List<BookEntity>): BookImportBatchResult {
        if (books.isEmpty()) return BookImportBatchResult(0, emptyList())
        val existingBooks = getAllBooksSync()
        val index = BookDeduplicationIndex(existingBooks)
        return importOrUpdateBooksWithIndex(books, index)
    }

    @androidx.room.Transaction
    suspend fun importOrUpdateBooksWithIndex(
        books: List<BookEntity>,
        index: BookDeduplicationIndex
    ): BookImportBatchResult {
        if (books.isEmpty()) return BookImportBatchResult(0, emptyList())
        var addedCount = 0
        val duplicateFilePaths = ArrayList<String>()

        for (book in books) {
            val match = index.findDuplicate(book)
            if (match != null) {
                val merged = BookDeduplicator.mergeDuplicate(match.existing, book)
                if (merged != match.existing) {
                    updateBook(merged)
                    index.addOrUpdate(merged)
                }
                val incomingPath = book.filePath
                val previousExistingPath = match.existing.filePath
                if (!incomingPath.isNullOrBlank() && incomingPath != merged.filePath) {
                    duplicateFilePaths.add(incomingPath)
                }
                if (!previousExistingPath.isNullOrBlank() && previousExistingPath != merged.filePath) {
                    duplicateFilePaths.add(previousExistingPath)
                }
                android.util.Log.d(
                    "BookDao",
                    "Batch duplicate skipped (${match.reason}): '${book.title}' (${book.filePath}) -> existing '${match.existing.title}' (${match.existing.filePath})"
                )
            } else {
                insertBook(book)
                index.addOrUpdate(book)
                addedCount++
            }
        }
        return BookImportBatchResult(addedCount, duplicateFilePaths)
    }

    @androidx.room.Transaction
    suspend fun importOrUpdateBooks(books: List<BookEntity>) {
        importOrUpdateBooksWithResult(books)
    }

    @Query("SELECT * FROM books WHERE author = :author ORDER BY title ASC")
    fun getBooksByAuthor(author: String): Flow<List<BookEntity>>

    @Query("SELECT * FROM books WHERE series = :series ORDER BY seriesIndex ASC, title ASC")
    fun getBooksBySeries(series: String): Flow<List<BookEntity>>

    @Query("SELECT * FROM books WHERE series = :series ORDER BY CASE WHEN seriesIndex IS NULL THEN 999999 ELSE seriesIndex END ASC, title ASC")
    suspend fun getBooksBySeriesSync(series: String): List<BookEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBook(book: BookEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBooks(books: List<BookEntity>)
    
    suspend fun insertBookSafely(book: BookEntity): Boolean {
        return try {
            importOrUpdateBookReturningIsNew(book)
            true
        } catch (e: Exception) {
            android.util.Log.e("BookDao", "Error inserting book ${book.title}: ${e.message}")
            false
        }
    }

    @Update
    suspend fun updateBook(book: BookEntity)

    @Update
    suspend fun updateBooks(books: List<BookEntity>)

    @Query("UPDATE books SET currentProgressChar = :charOffset, lastReadTime = :timestamp WHERE sha1 = :sha1")
    suspend fun updateProgress(sha1: String, charOffset: Int, timestamp: Long)

    @Query("UPDATE books SET currentProgressChar = :charOffset, currentPageIndex = :pageIndex, totalCharacters = :totalChars, lastReadTime = :timestamp WHERE sha1 = :sha1")
    suspend fun updateProgressAndPage(sha1: String, charOffset: Int, pageIndex: Int, totalChars: Int, timestamp: Long)

    @Query("DELETE FROM books WHERE sha1 = :sha1")
    suspend fun deleteBookBySha1(sha1: String)

    @Query("DELETE FROM books WHERE sha1 IN (:sha1s)")
    suspend fun deleteBooksBySha1s(sha1s: List<String>)

    @androidx.room.Transaction
    suspend fun applyDeduplicationBatch(
        survivorsToUpdate: List<BookEntity>,
        duplicateSha1sToDelete: List<String>
    ) {
        if (survivorsToUpdate.isNotEmpty()) {
            updateBooks(survivorsToUpdate)
        }
        if (duplicateSha1sToDelete.isNotEmpty()) {
            duplicateSha1sToDelete.chunked(200).forEach { chunk ->
                deleteBooksBySha1s(chunk)
            }
        }
    }

    @Query("SELECT COUNT(*) FROM books")
    suspend fun getBooksCount(): Int

    @Query("SELECT * FROM books WHERE lastReadTime > 0 ORDER BY lastReadTime DESC LIMIT 1")
    suspend fun getLastReadBook(): BookEntity?

    @Query("SELECT * FROM books WHERE (currentProgressChar > 0 OR currentPageIndex > 0) AND (totalCharacters <= 0 OR (CAST(currentProgressChar AS REAL) * 100.0 / totalCharacters) < 98.0) ORDER BY lastReadTime DESC LIMIT 1")
    suspend fun getLastActiveReadingBook(): BookEntity?

    @Query("DELETE FROM books")
    suspend fun deleteAllBooks()

    @Query("SELECT * FROM books WHERE (currentProgressChar > 0 OR currentPageIndex > 0) AND (totalCharacters <= 0 OR (CAST(currentProgressChar AS REAL) * 100.0 / totalCharacters) < 98.0) ORDER BY lastReadTime DESC")
    fun getReadingBooks(): Flow<List<BookEntity>>

    @Query("SELECT * FROM books WHERE totalCharacters > 0 AND (CAST(currentProgressChar AS REAL) * 100.0 / totalCharacters) >= 98.0 ORDER BY lastReadTime DESC")
    fun getReadBooks(): Flow<List<BookEntity>>

    @Query("SELECT * FROM books WHERE isFavorite = 1 ORDER BY title ASC")
    fun getFavoriteBooks(): Flow<List<BookEntity>>

    @Query("SELECT * FROM books WHERE isWantToRead = 1 ORDER BY title ASC")
    fun getWantToReadBooks(): Flow<List<BookEntity>>

    @Query("UPDATE books SET isWantToRead = :isWantToRead WHERE sha1 = :sha1")
    suspend fun updateWantToRead(sha1: String, isWantToRead: Boolean)

    @Query("DELETE FROM cloud_file_cache")
    suspend fun deleteAllScannedFiles()

    @Query("SELECT * FROM books WHERE isNew = 1 ORDER BY title ASC")
    suspend fun getNewBooks(): List<BookEntity>

    @Query("UPDATE books SET isNew = 0 WHERE isNew = 1")
    suspend fun clearNewBooksFlag()

    @Query("SELECT * FROM books ORDER BY dateAdded DESC LIMIT 30")
    suspend fun getRecentlyAddedBooks(): List<BookEntity>
}
