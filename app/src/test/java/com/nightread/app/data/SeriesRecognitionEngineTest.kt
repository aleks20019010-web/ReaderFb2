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
}
