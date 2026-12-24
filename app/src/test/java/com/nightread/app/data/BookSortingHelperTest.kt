package com.nightread.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class BookSortingHelperTest {

    private fun book(
        sha1: String,
        title: String,
        author: String? = "Автор",
        series: String? = null,
        seriesIndex: Int? = null,
        dateAdded: Long = 1000L,
        lastReadTime: Long = 0L,
        currentProgressChar: Int = 0,
        totalCharacters: Int = 1000
    ): BookEntity = BookEntity(
        sha1 = sha1,
        title = title,
        author = author,
        series = series,
        seriesIndex = seriesIndex,
        dateAdded = dateAdded,
        lastReadTime = lastReadTime,
        currentProgressChar = currentProgressChar,
        totalCharacters = totalCharacters
    )

    @Test
    fun sortTitleAsc_handlesCyrillicYoCaseLeadingQuotesAndBlankTitles() {
        val books = listOf(
            book("1", "Яма", author = "Куприн"),
            book("2", "   ", author = "Без названия"),
            book("3", "Ёжик в тумане", author = "Козлов"),
            book("4", "«Ведьмак»", author = "Сапковский"),
            book("5", "азбука", author = "Толстой"),
            book("6", "Дюна", author = "Герберт"),
            book("7", "Евгений Онегин", author = "Пушкин")
        )

        val sortedTitles = BookSortingHelper.sortBooks(books, SettingsManager.SORT_TITLE_ASC)
            .map { it.title }

        assertEquals(
            listOf(
                "азбука",
                "«Ведьмак»",
                "Дюна",
                "Евгений Онегин",
                "Ёжик в тумане",
                "Яма",
                "   "
            ),
            sortedTitles
        )
    }

    @Test
    fun sortTitleDesc_reversesAlphabetAndKeepsBlankTitlesLast() {
        val books = listOf(
            book("1", "Азбука"),
            book("2", ""),
            book("3", "Яма"),
            book("4", "«Ведьмак»")
        )

        val sortedTitles = BookSortingHelper.sortBooks(books, SettingsManager.SORT_TITLE_DESC)
            .map { it.title }

        assertEquals(listOf("Яма", "«Ведьмак»", "Азбука", ""), sortedTitles)
    }

    @Test
    fun sortAuthorAsc_placesUnknownAuthorsLastAndOrdersSameAuthorBySeriesAndIndex() {
        val books = listOf(
            book("1", "Кровь эльфов", author = "Сапковский", series = "Ведьмак", seriesIndex = 3),
            book("2", "Неизвестная книга", author = "Неизвестен"),
            book("3", "Последнее желание", author = "Сапковский", series = "Ведьмак", seriesIndex = 1),
            book("4", "Аэлита", author = "Алексей Толстой"),
            book("5", "Без автора 2", author = ""),
            book("6", "Меч Предназначения", author = "Сапковский", series = "Ведьмак", seriesIndex = 2),
            book("7", "Пустая книга", author = null)
        )

        val sortedIds = BookSortingHelper.sortBooks(books, SettingsManager.SORT_AUTHOR_ASC)
            .map { it.sha1 }

        assertEquals(
            listOf("4", "3", "6", "1", "5", "2", "7"),
            sortedIds
        )
    }

    @Test
    fun sortAuthorDesc_reversesNamedAuthorsAndKeepsUnknownAuthorsLast() {
        val books = listOf(
            book("1", "Книга А", author = "Алексей Толстой"),
            book("2", "Книга Н", author = "Неизвестный автор"),
            book("3", "Книга Я", author = "Ян Козлов"),
            book("4", "Книга Б", author = "Борис Акунин")
        )

        val sortedIds = BookSortingHelper.sortBooks(books, SettingsManager.SORT_AUTHOR_DESC)
            .map { it.sha1 }

        assertEquals(listOf("3", "4", "1", "2"), sortedIds)
    }

    @Test
    fun sortDateAndProgress_orderBooksStrictly() {
        val books = listOf(
            book("1", "Старая", dateAdded = 100L, currentProgressChar = 500, totalCharacters = 1000, lastReadTime = 10L),
            book("2", "Новая", dateAdded = 300L, currentProgressChar = 100, totalCharacters = 1000, lastReadTime = 20L),
            book("3", "Средняя", dateAdded = 200L, currentProgressChar = 900, totalCharacters = 1000, lastReadTime = 30L)
        )

        assertEquals(
            listOf("2", "3", "1"),
            BookSortingHelper.sortBooks(books, SettingsManager.SORT_DATE_DESC).map { it.sha1 }
        )
        assertEquals(
            listOf("1", "3", "2"),
            BookSortingHelper.sortBooks(books, SettingsManager.SORT_DATE_ASC).map { it.sha1 }
        )
        assertEquals(
            listOf("3", "1", "2"),
            BookSortingHelper.sortBooks(books, SettingsManager.SORT_PROGRESS_DESC).map { it.sha1 }
        )
    }
}
