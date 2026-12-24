package com.nightread.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SeriesRecognitionEngineTest {

    @Test
    fun extractSeries_parsesCommonVolumePatterns() {
        val m1 = SeriesRecognitionEngine.extractSeries("Ведьмак Книга 3")
        assertNotNull(m1)
        assertEquals("Ведьмак", m1?.seriesName)
        assertEquals(3f, m1?.seriesIndex)

        val m2 = SeriesRecognitionEngine.extractSeries("Дюна Том 2")
        assertNotNull(m2)
        assertEquals("Дюна", m2?.seriesName)
        assertEquals(2f, m2?.seriesIndex)

        val m3 = SeriesRecognitionEngine.extractSeries("Foundation (4)")
        assertNotNull(m3)
        assertEquals("Foundation", m3?.seriesName)
        assertEquals(4f, m3?.seriesIndex)

        val m4 = SeriesRecognitionEngine.extractSeries("Метро - 01")
        assertNotNull(m4)
        assertEquals("Метро", m4?.seriesName)
        assertEquals(1f, m4?.seriesIndex)
    }

    @Test
    fun extractSeries_fallsBackToFilenameWhenTitleHasNoIndex() {
        val match = SeriesRecognitionEngine.extractSeries("Пробуждение", "expanse #5.epub")
        assertNotNull(match)
        assertEquals("Expanse", match?.seriesName)
        assertEquals(5f, match?.seriesIndex)
    }

    @Test
    fun extractSeries_returnsNullForStandaloneTitle() {
        assertNull(SeriesRecognitionEngine.extractSeries("Мастер и Маргарита"))
    }

    @Test
    fun applyAutoSeries_doesNotOverwriteExistingSeries() {
        val existing = BookEntity(
            sha1 = "abc123",
            title = "Дюна Том 2",
            series = "Моя серия",
            seriesIndex = 9
        )
        val result = SeriesRecognitionEngine.applyAutoSeries(existing)
        assertEquals("Моя серия", result.series)
        assertEquals(9, result.seriesIndex)
    }

    @Test
    fun extractSeries_parsesSubtitlesRomanNumeralsAndTrailingTags() {
        val sub = SeriesRecognitionEngine.extractSeries("Хроники Дюны — Книга 1: Дюна")
        assertNotNull(sub)
        assertEquals("Хроники Дюны", sub?.seriesName)
        assertEquals(1f, sub?.seriesIndex)

        val romanSub = SeriesRecognitionEngine.extractSeries("Ведьмак. Том IV — Крещение огнём")
        assertNotNull(romanSub)
        assertEquals("Ведьмак", romanSub?.seriesName)
        assertEquals(4f, romanSub?.seriesIndex)

        val hashSub = SeriesRecognitionEngine.extractSeries("Ведьмак #3: Кровь эльфов")
        assertNotNull(hashSub)
        assertEquals("Ведьмак", hashSub?.seriesName)
        assertEquals(3f, hashSub?.seriesIndex)

        val bracketRoman = SeriesRecognitionEngine.extractSeries("Основание [III]")
        assertNotNull(bracketRoman)
        assertEquals("Основание", bracketRoman?.seriesName)
        assertEquals(3f, bracketRoman?.seriesIndex)

        val tagged = SeriesRecognitionEngine.extractSeries("Ведьмак Книга 3 [fb2]")
        assertNotNull(tagged)
        assertEquals("Ведьмак", tagged?.seriesName)
        assertEquals(3f, tagged?.seriesIndex)

        assertNull(SeriesRecognitionEngine.extractSeries("Книга - 3"))
    }
}
