package com.nightread.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface BookCacheDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(bookCaches: List<BookCache>)

    @Query("DELETE FROM book_cache WHERE path IN (:paths)")
    suspend fun deleteByPaths(paths: List<String>)

    @Query("SELECT * FROM book_cache")
    suspend fun getAll(): List<BookCache>

    @Query("SELECT * FROM book_cache WHERE fingerprint IN (SELECT fingerprint FROM book_cache GROUP BY fingerprint HAVING COUNT(*) > 1)")
    suspend fun getDuplicateEntries(): List<BookCache>

    @Query("DELETE FROM book_cache")
    suspend fun deleteAll()
}
