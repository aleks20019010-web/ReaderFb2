package com.nightread.app.data

import android.content.Context
import kotlin.math.roundToInt

/**
 * Evaluates estimated reading time remaining to the end of the current chapter
 * and the end of the book, adapting smoothly to the user's actual reading pace.
 */
object ReadingTimeEstimator {
    const val DEFAULT_CHARS_PER_MINUTE = 1100
    const val MIN_CHARS_PER_MINUTE = 350
    const val MAX_CHARS_PER_MINUTE = 3500
    private const val AVG_CHARS_PER_WORD = 6.0f
    private const val MARKUP_DENSITY_FACTOR = 0.90f
    private const val MIN_VALID_PAGE_MS = 4_000L
    private const val MAX_VALID_PAGE_MS = 180_000L

    data class Estimate(
        val chapterMinutes: Int,
        val bookMinutes: Int,
        val chapterSeconds: Int,
        val bookSeconds: Int
    )

    fun estimate(
        totalChars: Int,
        currentOffset: Int,
        chapterEndOffset: Int?,
        charsPerMinute: Int
    ): Estimate {
        val safeCpm = charsPerMinute.coerceIn(MIN_CHARS_PER_MINUTE, MAX_CHARS_PER_MINUTE).toFloat()
        val safeTotal = totalChars.coerceAtLeast(0)
        val safeCurrent = currentOffset.coerceIn(0, safeTotal)

        val remainingBookChars = ((safeTotal - safeCurrent) * MARKUP_DENSITY_FACTOR).coerceAtLeast(0f)
        val bookSec = ((remainingBookChars / safeCpm) * 60f).roundToInt().coerceAtLeast(0)

        val targetChapterEnd = (chapterEndOffset ?: safeTotal).coerceIn(safeCurrent, safeTotal)
        val remainingChapterChars = ((targetChapterEnd - safeCurrent) * MARKUP_DENSITY_FACTOR).coerceAtLeast(0f)
        val chapterSec = ((remainingChapterChars / safeCpm) * 60f).roundToInt().coerceAtLeast(0)

        return Estimate(
            chapterMinutes = if (chapterSec == 0) 0 else ((chapterSec + 59) / 60).coerceAtLeast(1),
            bookMinutes = if (bookSec == 0) 0 else ((bookSec + 59) / 60).coerceAtLeast(1),
            chapterSeconds = chapterSec,
            bookSeconds = bookSec
        )
    }

    /**
     * Records a single forward page turn and updates the adaptive reading pace (CPM)
     * with an exponential moving average while filtering idle gaps and fast flips.
     */
    fun recordPageRead(
        context: Context,
        elapsedMs: Long,
        totalChars: Int,
        totalPages: Int
    ) {
        if (totalChars <= 0 || totalPages <= 1) return
        if (elapsedMs !in MIN_VALID_PAGE_MS..MAX_VALID_PAGE_MS) return

        val estPageChars = (totalChars.toFloat() / totalPages.toFloat()) * MARKUP_DENSITY_FACTOR
        if (estPageChars < 80f) return

        val sampleCpm = (estPageChars / (elapsedMs.toFloat() / 60_000f))
        if (sampleCpm < MIN_CHARS_PER_MINUTE || sampleCpm > MAX_CHARS_PER_MINUTE) return

        val prev = SettingsManager.getReadingCharsPerMinute(context).toFloat()
        val blended = (prev * 0.82f + sampleCpm * 0.18f).roundToInt()
            .coerceIn(MIN_CHARS_PER_MINUTE, MAX_CHARS_PER_MINUTE)
        if (kotlin.math.abs(blended - prev.toInt()) >= 10) {
            SettingsManager.setReadingCharsPerMinute(context, blended)
        }
    }

    fun charsPerMinuteToWpm(charsPerMinute: Int): Int {
        val safe = charsPerMinute.coerceIn(MIN_CHARS_PER_MINUTE, MAX_CHARS_PER_MINUTE)
        return (safe / AVG_CHARS_PER_WORD).roundToInt()
    }

    fun formatCompact(minutes: Int, seconds: Int = minutes * 60): String {
        if (seconds <= 0) return "0 м"
        if (seconds < 60) return "<1 м"
        val hours = minutes / 60
        val remMin = minutes % 60
        return when {
            hours == 0 -> "$remMin м"
            remMin == 0 -> "$hours ч"
            else -> "$hours ч $remMin м"
        }
    }

    fun formatStatusBarLabel(
        estimate: Estimate,
        hasMultipleChapters: Boolean
    ): String {
        val bookText = formatCompact(estimate.bookMinutes, estimate.bookSeconds)
        return if (hasMultipleChapters) {
            val chapterText = formatCompact(estimate.chapterMinutes, estimate.chapterSeconds)
            "гл. $chapterText · кн. $bookText"
        } else {
            "ост. $bookText"
        }
    }
}
