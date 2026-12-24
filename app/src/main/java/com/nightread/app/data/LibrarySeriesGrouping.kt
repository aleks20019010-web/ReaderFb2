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
        override val stableKey: String = "series_${BookDeduplicator.normalizeSeries(seriesName).ifEmpty { seriesName.lowercase(Locale.ROOT) }}"
    }
}

object CoverUriCache {
    private data class CacheEntry(val valid: Boolean, val checkedAtMs: Long)
    private const val MISSING_TTL_MS = 15_000L
    private val cache = android.util.LruCache<String, CacheEntry>(2048)

    fun peekValidUri(path: String?): android.net.Uri? {
        if (path.isNullOrBlank()) return null
        val entry = cache.get(path) ?: return null
        return if (entry.valid) android.net.Uri.fromFile(File(path)) else null
    }

    fun hasFreshResult(path: String?): Boolean {
        if (path.isNullOrBlank()) return true
        val entry = cache.get(path) ?: return false
        if (entry.valid) return true
        return (System.currentTimeMillis() - entry.checkedAtMs) < MISSING_TTL_MS
    }

    fun resolveOnIo(path: String?): android.net.Uri? {
        if (path.isNullOrBlank()) return null
        val existing = cache.get(path)
        val now = System.currentTimeMillis()
        if (existing != null && (existing.valid || (now - existing.checkedAtMs) < MISSING_TTL_MS)) {
            return if (existing.valid) android.net.Uri.fromFile(File(path)) else null
        }
        val valid = try {
            val f = File(path)
            f.exists() && f.length() > 0L
        } catch (_: Exception) {
            false
        }
        cache.put(path, CacheEntry(valid, now))
        return if (valid) android.net.Uri.fromFile(File(path)) else null
    }

    fun existsOnIo(path: String?): Boolean {
        return resolveOnIo(path) != null
    }
}

object LibrarySeriesGrouping {

    private fun normalizeSeriesKey(raw: String?): String {
        return BookDeduplicator.normalizeSeries(raw)
    }

    private fun chooseCanonicalName(existing: String?, candidate: String): String {
        if (existing.isNullOrBlank()) return candidate
        val existingHasUpper = existing.any { it.isUpperCase() }
        val candidateHasUpper = candidate.any { it.isUpperCase() }
        if (!existingHasUpper && candidateHasUpper) return candidate
        val existingHasYo = existing.contains('ё', ignoreCase = true)
        val candidateHasYo = candidate.contains('ё', ignoreCase = true)
        if (!existingHasYo && candidateHasYo && candidateHasUpper) return candidate
        return existing
    }

    fun hasCollapsibleSeries(books: List<BookEntity>): Boolean {
        if (books.size < 2) return false
        val counts = HashMap<String, Int>()
        for (book in books) {
            val key = normalizeSeriesKey(book.series)
            if (key.isEmpty()) continue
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
            val key = normalizeSeriesKey(raw)
            if (key.isEmpty()) continue
            canonicalNames[key] = chooseCanonicalName(canonicalNames[key], raw)
            grouped.getOrPut(key) { ArrayList() }.add(book)
        }

        val emittedSeries = HashSet<String>()
        val result = ArrayList<LibraryDisplayItem>(sortedBooks.size)

        for (book in sortedBooks) {
            val raw = book.series?.trim().orEmpty()
            val key = normalizeSeriesKey(raw)
            val groupBooks = if (key.isNotEmpty()) grouped[key] else null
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
                if (CoverUriCache.existsOnIo(path)) path else null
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
