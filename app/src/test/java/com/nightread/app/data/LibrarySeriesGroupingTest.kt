package com.nightread.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LibrarySeriesGroupingTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun book(
        sha1: String,
        title: String,
        author: String? = "Автор",
        series: String? = null,
        seriesIndex: Int? = null,
        coverPath: String? = null,
        currentProgressChar: Int = 0,
        totalCharacters: Int = 1000
    ): BookEntity = BookEntity(
        sha1 = sha1,
        title = title,
        author = author,
        series = series,
        seriesIndex = seriesIndex,
        coverPath = coverPath,
        currentProgressChar = currentProgressChar,
        totalCharacters = totalCharacters
    )

    @Test
    fun hasCollapsibleSeries_detectsMultiBookSeriesIgnoringCaseAndYo() {
        val noSeries = listOf(
            book("1", "Книга 1", series = "Серия А"),
            book("2", "Книга 2", series = "Серия Б")
        )
        assertFalse(LibrarySeriesGrouping.hasCollapsibleSeries(noSeries))

        val collapsible = listOf(
            book("1", "Ёлка 1", series = "Ёжики"),
            book("2", "Ёлка 2", series = "ежики")
        )
        assertTrue(LibrarySeriesGrouping.hasCollapsibleSeries(collapsible))
    }

    @Test
    fun buildDisplayItems_collapsesSeriesSortsVolumesSelectsValidCoverAndCountsProgress() {
        val validCoverFile = tempFolder.newFile("cover2.jpg").apply {
            writeBytes(byteArrayOf(1, 2, 3, 4))
        }
        val vol3 = book(
            sha1 = "b3",
            title = "Том 3",
            author = "Фрэнк Герберт",
            series = "хроники дюны",
            seriesIndex = 3,
            currentProgressChar = 500,
            totalCharacters = 1000
        )
        val vol1 = book(
            sha1 = "b1",
            title = "Том 1",
            author = "Фрэнк Герберт",
            series = "Хроники Дюны",
            seriesIndex = 1,
            coverPath = "/nonexistent/missing_cover.jpg",
            currentProgressChar = 990,
            totalCharacters = 1000
        )
        val vol2 = book(
            sha1 = "b2",
            title = "Том 2",
            author = "Фрэнк Герберт",
            series = "Хроники Дюны",
            seriesIndex = 2,
            coverPath = validCoverFile.absolutePath,
            currentProgressChar = 0,
            totalCharacters = 1000
        )
        val standalone = book("s1", "Одиночная книга", series = "Уникальная серия")

        val flat = LibrarySeriesGrouping.buildDisplayItems(listOf(vol3, standalone, vol1, vol2), groupBySeries = false)
        assertEquals(4, flat.size)
        assertTrue(flat.all { it is LibraryDisplayItem.SingleBook })

        val grouped = LibrarySeriesGrouping.buildDisplayItems(listOf(vol3, standalone, vol1, vol2), groupBySeries = true)
        assertEquals(2, grouped.size)

        val seriesGroup = grouped[0] as LibraryDisplayItem.SeriesGroup
        assertEquals("Хроники Дюны", seriesGroup.seriesName)
        assertEquals(listOf("b1", "b2", "b3"), seriesGroup.books.map { it.sha1 })
        assertEquals("b2", seriesGroup.leadBook.sha1)
        assertEquals(1, seriesGroup.finishedCount)
        assertEquals(1, seriesGroup.readingCount)
        assertEquals("Фрэнк Герберт", seriesGroup.commonAuthor)
        assertEquals(listOf(validCoverFile.absolutePath), seriesGroup.stackCoverPaths)

        val single = grouped[1] as LibraryDisplayItem.SingleBook
        assertEquals("s1", single.book.sha1)
    }
}
