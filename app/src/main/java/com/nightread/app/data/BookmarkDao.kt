package com.nightread.app.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks WHERE bookSha1 = :bookSha1 AND isDeleted = 0 ORDER BY charOffset ASC")
    fun getBookmarksForBook(bookSha1: String): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks WHERE isDeleted = 0 ORDER BY timestamp DESC")
    suspend fun getAllBookmarksSync(): List<BookmarkEntity>

    @Query("SELECT * FROM bookmarks")
    suspend fun getAllBookmarksIncludingDeletedSync(): List<BookmarkEntity>

    @Query("SELECT * FROM bookmarks WHERE isDeleted = 0 ORDER BY timestamp DESC")
    fun getAllBookmarksFlow(): Flow<List<BookmarkEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBookmark(bookmark: BookmarkEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBookmarks(bookmarks: List<BookmarkEntity>)

    @Delete
    suspend fun deleteBookmark(bookmark: BookmarkEntity)

    @Query("DELETE FROM bookmarks WHERE bookSha1 = :bookSha1 AND charOffset = :charOffset")
    suspend fun deleteBookmarkAtOffset(bookSha1: String, charOffset: Int)

    @Query("UPDATE bookmarks SET isDeleted = 1, updatedAt = :deletedAt WHERE id = :id")
    suspend fun softDeleteBookmarkById(id: Int, deletedAt: Long)

    @Query("UPDATE bookmarks SET isDeleted = 1, updatedAt = :deletedAt WHERE bookSha1 = :bookSha1 AND charOffset = :charOffset AND isDeleted = 0")
    suspend fun softDeleteBookmarkAtOffset(bookSha1: String, charOffset: Int, deletedAt: Long)

    @Query("UPDATE bookmarks SET syncUuid = :syncUuid, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateSyncMetadata(id: Int, syncUuid: String, updatedAt: Long)

    @Query("DELETE FROM bookmarks WHERE isDeleted = 1 AND updatedAt > 0 AND updatedAt < :cutoffMs")
    suspend fun purgeOldDeletedBookmarks(cutoffMs: Long)
}
