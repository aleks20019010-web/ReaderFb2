package com.nightread.app.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(
    tableName = "bookmarks",
    indices = [
        Index(name = "index_bookmarks_bookSha1", value = ["bookSha1"]),
        Index(name = "index_bookmarks_syncUuid", value = ["syncUuid"])
    ]
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val bookSha1: String,
    val bookTitle: String,
    val charOffset: Int,
    val pageIndex: Int,
    val snippet: String,
    val timestamp: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "") val syncUuid: String = UUID.randomUUID().toString(),
    @ColumnInfo(defaultValue = "0") val updatedAt: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "0") val isDeleted: Boolean = false,
    @ColumnInfo(defaultValue = "") val anchorSnippet: String = ""
)
