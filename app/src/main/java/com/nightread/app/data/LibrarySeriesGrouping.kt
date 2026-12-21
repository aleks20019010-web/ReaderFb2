package com.nightread.app.data

import java.io.File
import java.util.Locale

sealed interface LibraryDisplayItem {
    val stableKey: String

    data class SingleBook(val book: BookEntity) : LibraryDisplayItem {
        override val stableKey: String = "book_${book.sha1}"
    }

    data class SeriesGroup(
        val seriesName: String,
        val books: List<BookEntity>,
        val leadBook: BookEntity,
        val finishedCount: Int,
        val readingCount: Int,
        val commonAuthor: String?,
        val stackCoverPaths: List<String>
    ) : LibraryDisplayItem {
        override val stableKey: String = "series_${seriesName.lowercase(Locale.ROOT)}"
    }
}

object LibrarySeriesGrouping {

    fun hasCollapsibleSeries(books: List<BookEntity>): Boolean {
        if (books.size < 2) return false
        val counts = HashMap<String, Int>()
        for (book in books) {
            val raw = book.series?.trim().orEmpty()
            if (raw.isEmpty()) continue
            val key = raw.lowercase(Locale.ROOT)
            val next = (counts[key] ?: 0) + 1
            if (next >= 2) return true
            counts[key] = next
        }
        return false
    }

    fun buildDisplayItems(
        sortedBooks: List<BookEntity>,
        groupBySeries: Boolean
    ): List<LibraryDisplayItem> {
        if (!groupBySeries) {
            return sortedBooks.map { LibraryDisplayItem.SingleBook(it) }
        }

        val grouped = LinkedHashMap<String, MutableList<BookEntity>>()
        val canonicalNames = HashMap<String, String>()
        for (book in sortedBooks) {
            val raw = book.series?.trim().orEmpty()
            if (raw.isEmpty()) continue
            val key = raw.lowercase(Locale.ROOT)
            canonicalNames.putIfAbsent(key, raw)
            grouped.getOrPut(key) { ArrayList() }.add(book)
        }

        val emittedSeries = HashSet<String>()
        val result = ArrayList<LibraryDisplayItem>(sortedBooks.size)

        for (book in sortedBooks) {
            val raw = book.series?.trim().orEmpty()
            val key = raw.lowercase(Locale.ROOT)
            val groupBooks = if (raw.isNotEmpty()) grouped[key] else null
            if (groupBooks == null || groupBooks.size < 2) {
                result.add(LibraryDisplayItem.SingleBook(book))
                continue
            }
            if (!emittedSeries.add(key)) continue

            val orderedBooks = groupBooks.sortedWith(
                compareBy<BookEntity>(
                    { it.seriesIndex ?: Int.MAX_VALUE },
                    { it.title.lowercase(Locale.ROOT) }
                )
            )
            val existingCoverPaths = orderedBooks.mapNotNull { candidate ->
                val path = candidate.coverPath?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val exists = try {
                    val f = File(path)
                    f.exists() && f.length() > 0L
                } catch (_: Exception) {
                    false
                }
                if (exists) path else null
            }.distinct()

            val leadBook = existingCoverPaths.firstOrNull()?.let { leadPath ->
                orderedBooks.firstOrNull { it.coverPath == leadPath }
            } ?: orderedBooks.first()

            val authors = orderedBooks
                .mapNotNull { it.author?.trim()?.takeIf { a -> a.isNotEmpty() && !BookDeduplicator.isUnknownAuthor(a) } }
                .distinct()
            val commonAuthor = when {
                authors.size == 1 -> authors.first()
                authors.isNotEmpty() -> authors.first()
                else -> orderedBooks.firstNotNullOfOrNull { it.author?.trim()?.takeIf { a -> a.isNotEmpty() } }
            }

            result.add(
                LibraryDisplayItem.SeriesGroup(
                    seriesName = canonicalNames[key] ?: raw,
                    books = orderedBooks,
                    leadBook = leadBook,
                    finishedCount = orderedBooks.count { BookReadingStatus.isFinished(it) },
                    readingCount = orderedBooks.count { BookReadingStatus.isReading(it) },
                    commonAuthor = commonAuthor,
                    stackCoverPaths = existingCoverPaths.take(3)
                )
            )
        }
        return result
    }
}
