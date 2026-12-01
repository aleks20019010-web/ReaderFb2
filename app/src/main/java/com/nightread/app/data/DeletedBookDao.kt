package com.nightread.app.data

import androidx.room.Dao
import androidx.room.Query

@Dao
interface DeletedBookDao {
    @Query("DELETE FROM deleted_books")
    suspend fun deleteAllDeletedBooks()
}
