package com.nightread.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BookShelvesHelperTest {

    @Test
    fun sanitizeShelfName_removesSeparatorsCollapsesSpacesAndTruncates() {
        assertEquals("В дорогу", BookShelvesHelper.sanitizeShelfName("  В, дорогу; |  "))
        val longName = "Очень длинное название книжной полки которое превышает лимит"
        assertEquals(32, BookShelvesHelper.sanitizeShelfName(longName).length)
    }

    @Test
    fun parseAndFormatShelves_deduplicatesCaseInsensitivelyPreservingFirstCase() {
        val parsed = BookShelvesHelper.parseShelves("Фантастика, дорога; ФАНТАСТИКА | Дорога , ")
        assertEquals(listOf("Фантастика", "дорога"), parsed)
        assertEquals("Фантастика, дорога", BookShelvesHelper.formatShelves(parsed))
        assertNull(BookShelvesHelper.formatShelves(listOf("  ", ",,,")))
    }

    @Test
    fun shelfMutations_addRemoveToggleAndHasShelfWorkCaseInsensitively() {
        var tags: String? = "Любимое"
        tags = BookShelvesHelper.addShelf(tags, "На вечер")
        assertEquals("Любимое, На вечер", tags)

        // Duplicate ignored case-insensitively
        tags = BookShelvesHelper.addShelf(tags, "на вечер")
        assertEquals("Любимое, На вечер", tags)

        val book = BookEntity(sha1 = "s1", title = "Книга", tags = tags)
        assertTrue(BookShelvesHelper.hasShelf(book, "любимое"))
        assertFalse(BookShelvesHelper.hasShelf(book, "Учебное"))

        tags = BookShelvesHelper.toggleShelf(tags, "ЛЮБИМОЕ")
        assertEquals("На вечер", tags)

        tags = BookShelvesHelper.toggleShelf(tags, "В дорогу")
        assertEquals("На вечер, В дорогу", tags)

        tags = BookShelvesHelper.removeShelf(tags, "на вечер")
        assertEquals("В дорогу", tags)

        tags = BookShelvesHelper.removeShelf(tags, "в дорогу")
        assertNull(tags)
    }

    @Test
    fun collectAllShelves_sortsByBookCountDescThenAlphabetically() {
        val books = listOf(
            BookEntity(sha1 = "1", title = "A", tags = "Фантастика, Перечитать"),
            BookEntity(sha1 = "2", title = "B", tags = "фантастика, Детектив"),
            BookEntity(sha1 = "3", title = "C", tags = "Детектив, Классика"),
            BookEntity(sha1 = "4", title = "D", tags = "Фантастика, Архив")
        )
        val collected = BookShelvesHelper.collectAllShelves(books)
        assertEquals(listOf("Фантастика", "Детектив", "Архив", "Классика", "Перечитать"), collected)
    }
}
