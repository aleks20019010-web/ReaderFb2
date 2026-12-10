package com.nightread.app.data

import androidx.compose.runtime.Immutable
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Immutable
@Entity(
    tableName = "books",
    indices = [
        Index(name = "index_books_lastReadTime", value = ["lastReadTime"]),
        Index(name = "index_books_dateAdded", value = ["dateAdded"]),
        Index(name = "index_books_author_title", value = ["author", "title"]),
        Index(name = "index_books_series_seriesIndex", value = ["series", "seriesIndex"]),
        Index(name = "index_books_isFavorite", value = ["isFavorite"]),
        Index(name = "index_books_isWantToRead", value = ["isWantToRead"]),
        Index(name = "index_books_isNew", value = ["isNew"]),
        Index(name = "index_books_filePath", value = ["filePath"]),
        Index(name = "index_books_title", value = ["title"])
    ]
)
data class BookEntity(
    @PrimaryKey val sha1: String,
    val title: String,
    val author: String? = "Неизвестен",
    val coverGradientStart: String = "#FF6B6B",
    val coverGradientEnd: String = "#4D96FF",
    val category: String = "Классика",
    val currentProgressChar: Int = 0,
    val totalCharacters: Int = 0,
    val lastReadTime: Long = 0L,
    val filePath: String? = null,
    val series: String? = null,
    val language: String? = "ru",
    val fileSize: Long = 0L,
    val review: String? = null,
    val isFavorite: Boolean = false,
    val coverPath: String? = null,
    val seriesIndex: Int? = null,
    val annotation: String? = null,
    val currentPageIndex: Int = 0,
    val isNew: Boolean = false,
    val summary: String? = null,
    val characters: String? = null,
    val chapterDescriptions: String? = null,
    val tags: String? = null,
    val isWantToRead: Boolean = false,
    val dateAdded: Long = System.currentTimeMillis()
)

fun getRandomGradientStartColor(): String {
    return listOf("#1A1A2E", "#16213E", "#0F3460", "#3B0066").random()
}

fun getRandomGradientEndColor(): String {
    return listOf("#E94560", "#00ADB5", "#FF2E63", "#FF9F43").random()
}

