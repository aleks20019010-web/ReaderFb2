package com.nightread.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingTimeEstimatorTest {

    @Test
    fun estimate_handlesCompletedAndZeroLengthBooks() {
        val empty = ReadingTimeEstimator.estimate(
            totalChars = 0,
            currentOffset = 0,
            chapterEndOffset = null,
            charsPerMinute = 1100
        )
        assertEquals(0, empty.bookSeconds)
        assertEquals(0, empty.chapterSeconds)
        assertEquals(0, empty.bookMinutes)

        val done = ReadingTimeEstimator.estimate(
            totalChars = 10_000,
            currentOffset = 15_000,
            chapterEndOffset = 10_000,
            charsPerMinute = 1100
        )
        assertEquals(0, done.bookSeconds)
        assertEquals(0, done.chapterSeconds)
    }

    @Test
    fun estimate_clampsCpmAndChapterEnd() {
        val est = ReadingTimeEstimator.estimate(
            totalChars = 100_000,
            currentOffset = 10_000,
            chapterEndOffset = 20_000,
            charsPerMinute = 10 // clamped to MIN_CHARS_PER_MINUTE (350)
        )
        assertTrue(est.chapterSeconds > 0)
        assertTrue(est.bookSeconds > est.chapterSeconds)
        assertTrue(est.bookMinutes >= est.chapterMinutes)
    }

    @Test
    fun charsPerMinuteToWpm_clampsRange() {
        assertEquals(58, ReadingTimeEstimator.charsPerMinuteToWpm(100))
        assertEquals(183, ReadingTimeEstimator.charsPerMinuteToWpm(1100))
        assertEquals(583, ReadingTimeEstimator.charsPerMinuteToWpm(9999))
    }

    @Test
    fun formatCompact_andStatusBarLabel_formatExpectedStrings() {
        assertEquals("0 м", ReadingTimeEstimator.formatCompact(0, 0))
        assertEquals("<1 м", ReadingTimeEstimator.formatCompact(1, 30))
        assertEquals("25 м", ReadingTimeEstimator.formatCompact(25))
        assertEquals("2 ч", ReadingTimeEstimator.formatCompact(120))
        assertEquals("1 ч 15 м", ReadingTimeEstimator.formatCompact(75))

        val est = ReadingTimeEstimator.Estimate(
            chapterMinutes = 12,
            bookMinutes = 90,
            chapterSeconds = 720,
            bookSeconds = 5400
        )
        assertEquals("гл. 12 м · кн. 1 ч 30 м", ReadingTimeEstimator.formatStatusBarLabel(est, true))
        assertEquals("ост. 1 ч 30 м", ReadingTimeEstimator.formatStatusBarLabel(est, false))
    }
}
