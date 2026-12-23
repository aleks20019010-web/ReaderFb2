package com.nightread.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Delete
import kotlinx.coroutines.flow.Flow

@Dao
interface NoteDao {
    @Query("SELECT * FROM notes WHERE isDeleted = 0 ORDER BY timestamp DESC")
    fun getAllNotes(): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes WHERE isDeleted = 0")
    suspend fun getAllNotesSync(): List<NoteEntity>

    @Query("SELECT * FROM notes")
    suspend fun getAllNotesIncludingDeletedSync(): List<NoteEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNotes(notes: List<NoteEntity>)

    @Query("SELECT * FROM notes WHERE bookId = :bookId AND isDeleted = 0 ORDER BY charOffset ASC")
    fun getNotesForBook(bookId: String): Flow<List<NoteEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNote(note: NoteEntity): Long

    @Delete
    suspend fun deleteNote(note: NoteEntity)

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun deleteNoteById(id: Int)

    @Query("UPDATE notes SET isDeleted = 1, updatedAt = :deletedAt WHERE id = :id")
    suspend fun softDeleteNoteById(id: Int, deletedAt: Long)

    @Query("UPDATE notes SET syncUuid = :syncUuid, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateSyncMetadata(id: Int, syncUuid: String, updatedAt: Long)

    @Query("DELETE FROM notes WHERE isDeleted = 1 AND updatedAt > 0 AND updatedAt < :cutoffMs")
    suspend fun purgeOldDeletedNotes(cutoffMs: Long)

    @Query("SELECT * FROM notes WHERE id = :id")
    suspend fun getNoteById(id: Int): NoteEntity?

    @Query("SELECT * FROM notes WHERE syncUuid = :syncUuid LIMIT 1")
    suspend fun getNoteBySyncUuid(syncUuid: String): NoteEntity?
}
