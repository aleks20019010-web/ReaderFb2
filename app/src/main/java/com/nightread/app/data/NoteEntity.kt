package com.nightread.app.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "notes",
    indices = [
        Index(name = "index_notes_bookId_charOffset", value = ["bookId", "charOffset"]),
        Index(name = "index_notes_timestamp", value = ["timestamp"])
    ]
)
data class NoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val bookId: String,
    val bookTitle: String,
    val selectedText: String,
    val noteText: String,
    val charOffset: Int,
    val timestamp: Long = System.currentTimeMillis(),
    val locatorJson: String? = null,
    val color: Int = 0xFFFFEE58.toInt()
)
