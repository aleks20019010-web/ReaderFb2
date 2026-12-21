package com.nightread.app.data

import android.content.Context
import java.util.Locale

/**
 * Хранилище фонового отслеживания серий для автоматической подкачки следующих томов
 * без вопросов и запросов к пользователю.
 */
object SeriesTrackingStore {

    private const val PREFS_NAME = "series_tracking_prefs"
    private const val KEY_MUTED_SERIES = "muted_series_list"

    data class TrackedSeriesTarget(
        val seriesName: String,
        val nextExpectedIndex: Int?,
        val authorHint: String?,
        val lastReadTimestamp: Long
    )

    fun getActiveTrackingTargets(allBooks: List<BookEntity>): List<TrackedSeriesTarget> {
        val uniqueBooks = allBooks.distinctBy { it.sha1 }
        if (uniqueBooks.isEmpty()) return emptyList()

        val bySeries = LinkedHashMap<String, MutableList<BookEntity>>()
        for (book in uniqueBooks) {
            val s = book.series?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            bySeries.getOrPut(s.lowercase(Locale.ROOT)) { ArrayList() }.add(book)
        }

        val targets = ArrayList<TrackedSeriesTarget>()
        for ((_, group) in bySeries) {
            val canonicalSeries = group.firstNotNullOfOrNull { it.series?.trim()?.takeIf { s -> s.isNotEmpty() } } ?: continue
            val existingIndices = group.mapNotNull { it.seriesIndex }.toHashSet()

            // Находим самую актуальную прочитанную или активно читаемую книгу серии
            val sortedBooks = group.sortedWith(
                compareByDescending<BookEntity> { BookReadingStatus.isFinished(it) }
                    .thenByDescending { it.lastReadTime }
                    .thenByDescending { it.seriesIndex ?: 0 }
            )

            val topAnchor = sortedBooks.firstOrNull() ?: continue
            val anchorIdx = topAnchor.seriesIndex
            val nextIdx = anchorIdx?.let { it + 1 } ?: (existingIndices.maxOrNull()?.let { it + 1 })

            // Проверяем, есть ли уже этот следующий том в библиотеке
            val hasNextAlready = nextIdx != null && nextIdx in existingIndices
            if (hasNextAlready) continue

            val authorHint = group
                .mapNotNull { it.author?.trim()?.takeIf { a -> a.isNotEmpty() && !BookDeduplicator.isUnknownAuthor(a) } }
                .firstOrNull()

            targets.add(
                TrackedSeriesTarget(
                    seriesName = canonicalSeries,
                    nextExpectedIndex = nextIdx,
                    authorHint = authorHint,
                    lastReadTimestamp = topAnchor.lastReadTime
                )
            )
        }

        return targets.sortedByDescending { it.lastReadTimestamp }
    }
}
