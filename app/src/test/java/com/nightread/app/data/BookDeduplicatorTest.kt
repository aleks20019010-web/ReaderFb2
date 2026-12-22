package com.nightread.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BookDeduplicatorTest {

    @Test
    fun normalizeTitle_stripsExtensionsCopySuffixesAndNormalizesYo() {
        assertEquals("война и мир", BookDeduplicator.normalizeTitle("Война и мир.fb2.zip"))
        assertEquals("ежик в тумане", BookDeduplicator.normalizeTitle("Ёжик в тумане (1).epub"))
        assertEquals("дюна", BookDeduplicator.normalizeTitle("Дюна (копия).fb2"))
        assertEquals("дюна", BookDeduplicator.normalizeTitle("  Дюна_copy.mobi "))
        assertEquals("", BookDeduplicator.normalizeTitle("   "))
    }

    @Test
    fun normalizeAuthorRaw_detectsUnknownAuthors() {
        assertTrue(BookDeduplicator.isUnknownAuthor(null))
        assertTrue(BookDeduplicator.isUnknownAuthor(""))
        assertTrue(BookDeduplicator.isUnknownAuthor("Неизвестный автор"))
        assertTrue(BookDeduplicator.isUnknownAuthor("Unknown Author"))
        assertFalse(BookDeduplicator.isUnknownAuthor("Лев Толстой"))
    }

    @Test
    fun authorsMatch_handlesOrderPatronymicInitialsAndRejectsHomonyms() {
        assertTrue(BookDeduplicator.authorsMatch("Лев Толстой", "Толстой Лев"))
        assertTrue(BookDeduplicator.authorsMatch("Лев Толстой", "Лев Николаевич Толстой"))
        assertTrue(BookDeduplicator.authorsMatch("Л. Н. Толстой", "Лев Николаевич Толстой"))
        assertTrue(BookDeduplicator.authorsMatch("Пётр Петров", "Петр Петров"))

        assertFalse(BookDeduplicator.authorsMatch("Лев Толстой", "Алексей Толстой"))
        assertFalse(BookDeduplicator.authorsMatch("Толстой", "Лев Толстой"))
        assertFalse(BookDeduplicator.authorsMatch("Неизвестен", "Неизвестен"))
    }

    @Test
    fun normalizeSeries_cleansPunctuationAndCase() {
        assertEquals("властелин колец", BookDeduplicator.normalizeSeries("  Властелин Колец! "))
        assertEquals("ведьмак", BookDeduplicator.normalizeSeries("ВЕДЬМАК"))
    }
}
