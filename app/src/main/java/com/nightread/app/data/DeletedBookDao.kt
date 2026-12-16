package com.nightread.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface DeletedBookDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: DeletedBook)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<DeletedBook>)

    @Query("SELECT sha1 FROM deleted_books")
    suspend fun getAllDeletedSha1s(): List<String>

    @Query("SELECT filePath FROM deleted_books WHERE filePath IS NOT NULL")
    suspend fun getAllDeletedPaths(): List<String>

    @Query("DELETE FROM deleted_books WHERE sha1 IN (:sha1s)")
    suspend fun deleteBySha1s(sha1s: List<String>)

    @Query("DELETE FROM deleted_books WHERE filePath = :filePath")
    suspend fun deleteByPath(filePath: String)

    @Query("DELETE FROM deleted_books")
    suspend fun deleteAllDeletedBooks()
}
