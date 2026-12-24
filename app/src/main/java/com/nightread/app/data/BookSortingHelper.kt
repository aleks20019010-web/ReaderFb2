package com.nightread.app.data

import java.text.Collator
import java.util.Locale

/**
 * Locale-aware book sorting helper for library views.
 * Properly handles Cyrillic (including Ё/Е and case-insensitivity), leading punctuation/quotes,
 * unknown authors, and deterministic tie-breakers.
 */
object BookSortingHelper {

    private val LEADING_PUNCT_REGEX = Regex("""^[\s"'«»„“”‘’()\[\]—–\-.,:;!?]+""")
    private val UNKNOWN_AUTHORS = setOf(
        "",
        "неизвестен",
        "неизвестный автор",
        "автор неизвестен",
        "unknown",
        "unknown author"
    )

    private val collatorThreadLocal = ThreadLocal.withInitial {
        Collator.getInstance(Locale("ru", "RU")).apply {
            strength = Collator.SECONDARY
            decomposition = Collator.CANONICAL_DECOMPOSITION
        }
    }

    internal fun normalizeSortKey(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val trimmed = raw.trim()
        val stripped = LEADING_PUNCT_REGEX.replaceFirst(trimmed, "").trim()
        return if (stripped.isNotEmpty()) stripped else trimmed
    }

    internal fun isUnknownAuthor(raw: String?): Boolean {
        val norm = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return norm in UNKNOWN_AUTHORS || BookDeduplicator.isUnknownAuthor(raw)
    }

    private fun compareText(a: String, b: String): Int {
        val collator = collatorThreadLocal.get()
        val primary = collator.compare(a, b)
        if (primary != 0) return primary
        return a.compareTo(b, ignoreCase = true)
    }

    private fun compareTitleAsc(a: BookEntity, b: BookEntity): Int {
        val keyA = normalizeSortKey(a.title)
        val keyB = normalizeSortKey(b.title)
        val blankA = keyA.isEmpty()
        val blankB = keyB.isEmpty()
        if (blankA != blankB) return if (blankA) 1 else -1

        val cmp = compareText(keyA, keyB)
        if (cmp != 0) return cmp

        val rawCmp = compareText(a.title.trim(), b.title.trim())
        if (rawCmp != 0) return rawCmp

        val authorCmp = compareText(normalizeSortKey(a.author), normalizeSortKey(b.author))
        if (authorCmp != 0) return authorCmp
        return a.sha1.compareTo(b.sha1)
    }

    private fun compareAuthorAsc(a: BookEntity, b: BookEntity, descending: Boolean): Int {
        val unknownA = isUnknownAuthor(a.author)
        val unknownB = isUnknownAuthor(b.author)
        if (unknownA != unknownB) {
            return if (unknownA) 1 else -1
        }

        if (!unknownA) {
            val keyA = normalizeSortKey(a.author)
            val keyB = normalizeSortKey(b.author)
            val authorCmp = compareText(keyA, keyB)
            if (authorCmp != 0) return if (descending) -authorCmp else authorCmp
        }

        // Keep books by the same author neatly ordered by series -> volume -> title
        val seriesA = normalizeSortKey(a.series)
        val seriesB = normalizeSortKey(b.series)
        if (seriesA.isNotEmpty() || seriesB.isNotEmpty()) {
            if (seriesA.isEmpty() != seriesB.isEmpty()) {
                return if (seriesA.isEmpty()) 1 else -1
            }
            val seriesCmp = compareText(seriesA, seriesB)
            if (seriesCmp != 0) return seriesCmp
            val idxA = a.seriesIndex ?: Int.MAX_VALUE
            val idxB = b.seriesIndex ?: Int.MAX_VALUE
            if (idxA != idxB) return idxA.compareTo(idxB)
        }
        return compareTitleAsc(a, b)
    }

    fun sortBooks(books: List<BookEntity>, sortOption: String): List<BookEntity> {
        if (books.size <= 1) return books
        return when (sortOption) {
            SettingsManager.SORT_TITLE_ASC -> books.sortedWith { a, b -> compareTitleAsc(a, b) }
            SettingsManager.SORT_TITLE_DESC -> books.sortedWith { a, b ->
                val blankA = normalizeSortKey(a.title).isEmpty()
                val blankB = normalizeSortKey(b.title).isEmpty()
                if (blankA != blankB) {
                    if (blankA) 1 else -1
                } else {
                    compareTitleAsc(b, a)
                }
            }
            SettingsManager.SORT_AUTHOR_ASC -> books.sortedWith { a, b ->
                compareAuthorAsc(a, b, descending = false)
            }
            SettingsManager.SORT_AUTHOR_DESC -> books.sortedWith { a, b ->
                compareAuthorAsc(a, b, descending = true)
            }
            SettingsManager.SORT_DATE_ASC -> books.sortedWith { a, b ->
                val cmp = a.dateAdded.compareTo(b.dateAdded)
                if (cmp != 0) cmp else compareTitleAsc(a, b)
            }
            SettingsManager.SORT_DATE_DESC, SettingsManager.SORT_RECOMMENDED -> books.sortedWith { a, b ->
                val cmp = b.dateAdded.compareTo(a.dateAdded)
                if (cmp != 0) cmp else compareTitleAsc(a, b)
            }
            SettingsManager.SORT_PROGRESS_ASC -> books.sortedWith { a, b ->
                val pA = BookReadingStatus.progressPercentFloat(a)
                val pB = BookReadingStatus.progressPercentFloat(b)
                val cmp = pA.compareTo(pB)
                if (cmp != 0) cmp else compareTitleAsc(a, b)
            }
            SettingsManager.SORT_PROGRESS_DESC -> books.sortedWith { a, b ->
                val pA = BookReadingStatus.progressPercentFloat(a)
                val pB = BookReadingStatus.progressPercentFloat(b)
                val cmp = pB.compareTo(pA)
                if (cmp != 0) cmp
                else {
                    val timeCmp = b.lastReadTime.compareTo(a.lastReadTime)
                    if (timeCmp != 0) timeCmp else compareTitleAsc(a, b)
                }
            }
            else -> books.sortedWith { a, b ->
                val cmp = b.lastReadTime.compareTo(a.lastReadTime)
                if (cmp != 0) cmp else compareTitleAsc(a, b)
            }
        }
    }
}
