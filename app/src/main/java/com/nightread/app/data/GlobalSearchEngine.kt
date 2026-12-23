package com.nightread.app.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.util.Locale

enum class GlobalSearchFilter(val label: String) {
    ALL("Все"),
    BOOKS("Книги"),
    NOTES("Заметки"),
    BOOKMARKS("Закладки")
}

data class SnippetMatch(
    val text: String,
    val matchStart: Int,
    val matchEnd: Int
)

sealed class GlobalSearchResult {
    abstract val score: Int
    abstract val timestamp: Long

    data class BookHit(
        val book: BookEntity,
        val matchedFieldLabel: String?,
        val snippet: SnippetMatch?,
        override val score: Int,
        override val timestamp: Long
    ) : GlobalSearchResult()

    data class NoteHit(
        val note: NoteEntity,
        val resolvedBookSha1: String,
        val isQuoteOnly: Boolean,
        val snippet: SnippetMatch,
        val secondarySnippet: SnippetMatch?,
        override val score: Int,
        override val timestamp: Long
    ) : GlobalSearchResult()

    data class BookmarkHit(
        val bookmark: BookmarkEntity,
        val displayBookTitle: String,
        val snippet: SnippetMatch,
        override val score: Int,
        override val timestamp: Long
    ) : GlobalSearchResult()
}

data class GlobalSearchOutput(
    val query: String,
    val books: List<GlobalSearchResult.BookHit> = emptyList(),
    val notes: List<GlobalSearchResult.NoteHit> = emptyList(),
    val bookmarks: List<GlobalSearchResult.BookmarkHit> = emptyList()
) {
    val totalCount: Int get() = books.size + notes.size + bookmarks.size

    fun filtered(filter: GlobalSearchFilter): List<GlobalSearchResult> {
        return when (filter) {
            GlobalSearchFilter.ALL -> (books + notes + bookmarks).sortedWith(
                compareByDescending<GlobalSearchResult> { it.score }
                    .thenByDescending { it.timestamp }
            )
            GlobalSearchFilter.BOOKS -> books
            GlobalSearchFilter.NOTES -> notes
            GlobalSearchFilter.BOOKMARKS -> bookmarks
        }
    }
}

/**
 * Unified local search engine across books (title, author, series, category),
 * notes & quotes (selectedText, noteText, bookTitle), and bookmarks (snippet, bookTitle).
 */
object GlobalSearchEngine {
    private const val PREFS_NAME = "global_search_prefs"
    private const val KEY_RECENT_QUERIES = "recent_queries"
    private const val MAX_RECENT_QUERIES = 8
    private const val MAX_PER_GROUP = 60

    fun normalizeForSearch(raw: String): String {
        if (raw.isEmpty()) return ""
        val sb = StringBuilder(raw.length)
        var prevSpace = true
        for (ch in raw) {
            val lower = ch.lowercaseChar()
            val mapped = if (lower == 'ё') 'е' else lower
            if (mapped.isWhitespace()) {
                if (!prevSpace) {
                    sb.append(' ')
                    prevSpace = true
                }
            } else {
                sb.append(mapped)
                prevSpace = false
            }
        }
        return sb.toString().trim()
    }

    /**
     * Finds the first normalized match inside rawText and maps start/end back
     * to exact character indices in rawText (handles case & ё/е differences).
     */
    fun findMatchRange(rawText: String, normalizedQuery: String): IntRange? {
        if (rawText.isEmpty() || normalizedQuery.isEmpty()) return null
        val normChars = StringBuilder(rawText.length)
        val rawIndices = IntArray(rawText.length)
        var prevSpace = true
        var len = 0
        for (i in rawText.indices) {
            val ch = rawText[i].lowercaseChar()
            val mapped = if (ch == 'ё') 'е' else ch
            if (mapped.isWhitespace()) {
                if (!prevSpace && len > 0) {
                    normChars.append(' ')
                    rawIndices[len] = i
                    len++
                    prevSpace = true
                }
            } else {
                normChars.append(mapped)
                rawIndices[len] = i
                len++
                prevSpace = false
            }
        }
        if (len == 0) return null
        val normStr = normChars.toString()
        val matchIdx = normStr.indexOf(normalizedQuery)
        if (matchIdx < 0) return null
        val endNormIdx = (matchIdx + normalizedQuery.length - 1).coerceAtMost(len - 1)
        val rawStart = rawIndices[matchIdx]
        val rawEnd = (rawIndices[endNormIdx] + 1).coerceAtMost(rawText.length)
        return rawStart until rawEnd
    }

    fun buildSnippet(rawText: String, normalizedQuery: String, maxLen: Int = 140): SnippetMatch {
        val cleaned = rawText.replace(Regex("[\\r\\n\\t]+"), " ").replace(Regex(" {2,}"), " ").trim()
        if (cleaned.isEmpty()) return SnippetMatch("", -1, -1)
        val matchRange = findMatchRange(cleaned, normalizedQuery)
        if (matchRange == null) {
            val truncated = if (cleaned.length > maxLen) cleaned.take(maxLen - 1).trimEnd() + "…" else cleaned
            return SnippetMatch(truncated, -1, -1)
        }
        if (cleaned.length <= maxLen) {
            return SnippetMatch(cleaned, matchRange.first, matchRange.last + 1)
        }
        val matchLen = (matchRange.last - matchRange.first + 1).coerceAtLeast(1)
        val contextEach = ((maxLen - matchLen) / 2).coerceAtLeast(24)
        var start = (matchRange.first - contextEach).coerceAtLeast(0)
        var end = (matchRange.last + 1 + contextEach).coerceAtMost(cleaned.length)
        if (start > 0) {
            val nextSpace = cleaned.indexOf(' ', start)
            if (nextSpace in (start + 1) until matchRange.first) {
                start = nextSpace + 1
            }
        }
        if (end < cleaned.length) {
            val prevSpace = cleaned.lastIndexOf(' ', end)
            if (prevSpace > matchRange.last) {
                end = prevSpace
            }
        }
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < cleaned.length) "…" else ""
        val snippetText = prefix + cleaned.substring(start, end).trim() + suffix
        val adjustedRange = findMatchRange(snippetText, normalizedQuery)
        return if (adjustedRange != null) {
            SnippetMatch(snippetText, adjustedRange.first, adjustedRange.last + 1)
        } else {
            SnippetMatch(snippetText, -1, -1)
        }
    }

    suspend fun searchAll(context: Context, rawQuery: String): GlobalSearchOutput = withContext(Dispatchers.IO) {
        val normQuery = normalizeForSearch(rawQuery)
        if (normQuery.isEmpty()) return@withContext GlobalSearchOutput(query = rawQuery)

        val appCtx = context.applicationContext
        val db = AppDatabase.getDatabase(appCtx)
        val bookmarkDb = BookmarkDatabase.getDatabase(appCtx)

        val allBooks = runCatching { db.bookDao().getAllBooksSync() }.getOrDefault(emptyList())
        val allNotes = runCatching { db.noteDao().getAllNotesSync() }.getOrDefault(emptyList())
        val allBookmarks = runCatching { bookmarkDb.bookmarkDao().getAllBookmarksSync() }.getOrDefault(emptyList())

        val booksBySha1 = allBooks.associateBy { it.sha1 }
        val booksByTitle = allBooks
            .filter { it.title.isNotBlank() }
            .associateBy { it.title.trim().lowercase(Locale.ROOT) }

        val bookHits = ArrayList<GlobalSearchResult.BookHit>()
        for (book in allBooks) {
            val titleRange = findMatchRange(book.title, normQuery)
            val authorStr = book.author.orEmpty()
            val authorRange = findMatchRange(authorStr, normQuery)
            val seriesStr = book.series.orEmpty()
            val seriesRange = findMatchRange(seriesStr, normQuery)
            val categoryRange = findMatchRange(book.category, normQuery)

            if (titleRange == null && authorRange == null && seriesRange == null && categoryRange == null) {
                continue
            }

            var score = 0
            var matchedField: String? = null
            var snippet: SnippetMatch? = null

            if (titleRange != null) {
                score += if (titleRange.first == 0) 120 else 95
                snippet = SnippetMatch(book.title, titleRange.first, titleRange.last + 1)
            }
            if (authorRange != null) {
                score += 65
                if (matchedField == null) matchedField = "Автор"
                if (snippet == null) snippet = SnippetMatch(authorStr, authorRange.first, authorRange.last + 1)
            }
            if (seriesRange != null) {
                score += 55
                if (matchedField == null) matchedField = "Серия"
                if (snippet == null) snippet = SnippetMatch(seriesStr, seriesRange.first, seriesRange.last + 1)
            }
            if (categoryRange != null) {
                score += 35
                if (matchedField == null) matchedField = "Категория"
                if (snippet == null) snippet = SnippetMatch(book.category, categoryRange.first, categoryRange.last + 1)
            }
            if (book.lastReadTime > 0L) score += 8

            bookHits.add(
                GlobalSearchResult.BookHit(
                    book = book,
                    matchedFieldLabel = matchedField,
                    snippet = snippet,
                    score = score,
                    timestamp = maxOf(book.lastReadTime, book.dateAdded)
                )
            )
        }
        bookHits.sortWith(compareByDescending<GlobalSearchResult.BookHit> { it.score }.thenByDescending { it.timestamp })

        val noteHits = ArrayList<GlobalSearchResult.NoteHit>()
        for (note in allNotes) {
            val quoteMatch = findMatchRange(note.selectedText, normQuery)
            val commentMatch = findMatchRange(note.noteText, normQuery)
            val titleMatch = findMatchRange(note.bookTitle, normQuery)
            if (quoteMatch == null && commentMatch == null && titleMatch == null) continue

            val score = (if (commentMatch != null) 80 else 0) +
                (if (quoteMatch != null) 70 else 0) +
                (if (titleMatch != null) 30 else 0)

            val resolvedSha1 = booksBySha1[note.bookId]?.sha1
                ?: booksByTitle[note.bookTitle.trim().lowercase(Locale.ROOT)]?.sha1
                ?: note.bookId

            val isQuoteOnly = note.noteText.isBlank()
            val primaryText = when {
                commentMatch != null -> note.noteText
                note.selectedText.isNotBlank() -> note.selectedText
                else -> note.noteText
            }
            val primarySnippet = buildSnippet(primaryText, normQuery, maxLen = 140)
            val secondarySnippet = when {
                commentMatch != null && note.selectedText.isNotBlank() -> buildSnippet(note.selectedText, normQuery, maxLen = 110)
                commentMatch == null && note.noteText.isNotBlank() -> buildSnippet(note.noteText, normQuery, maxLen = 110)
                else -> null
            }

            noteHits.add(
                GlobalSearchResult.NoteHit(
                    note = note,
                    resolvedBookSha1 = resolvedSha1,
                    isQuoteOnly = isQuoteOnly,
                    snippet = primarySnippet,
                    secondarySnippet = secondarySnippet,
                    score = score,
                    timestamp = note.timestamp
                )
            )
        }
        noteHits.sortWith(compareByDescending<GlobalSearchResult.NoteHit> { it.score }.thenByDescending { it.timestamp })

        val bookmarkHits = ArrayList<GlobalSearchResult.BookmarkHit>()
        for (bm in allBookmarks) {
            val resolvedTitle = booksBySha1[bm.bookSha1]?.title ?: bm.bookTitle
            val snippetMatch = findMatchRange(bm.snippet, normQuery)
            val titleMatch = findMatchRange(resolvedTitle, normQuery)
            if (snippetMatch == null && titleMatch == null) continue

            val score = (if (snippetMatch != null) 60 else 0) + (if (titleMatch != null) 35 else 0)
            val displaySnippet = if (bm.snippet.isNotBlank()) {
                buildSnippet(bm.snippet, normQuery, maxLen = 130)
            } else {
                SnippetMatch("Закладка · стр. ${bm.pageIndex + 1}", -1, -1)
            }

            bookmarkHits.add(
                GlobalSearchResult.BookmarkHit(
                    bookmark = bm,
                    displayBookTitle = resolvedTitle,
                    snippet = displaySnippet,
                    score = score,
                    timestamp = bm.timestamp
                )
            )
        }
        bookmarkHits.sortWith(compareByDescending<GlobalSearchResult.BookmarkHit> { it.score }.thenByDescending { it.timestamp })

        GlobalSearchOutput(
            query = rawQuery,
            books = bookHits.take(MAX_PER_GROUP),
            notes = noteHits.take(MAX_PER_GROUP),
            bookmarks = bookmarkHits.take(MAX_PER_GROUP)
        )
    }

    fun getRecentQueries(context: Context): List<String> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_RECENT_QUERIES, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val item = arr.optString(i, "").trim()
                    if (item.isNotEmpty()) add(item)
                }
            }
        }.getOrDefault(emptyList())
    }

    fun addRecentQuery(context: Context, query: String) {
        val cleaned = query.trim()
        if (cleaned.length < 2) return
        val current = getRecentQueries(context).toMutableList()
        current.removeAll { it.equals(cleaned, ignoreCase = true) }
        current.add(0, cleaned)
        val trimmed = current.take(MAX_RECENT_QUERIES)
        val arr = JSONArray()
        trimmed.forEach { arr.put(it) }
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RECENT_QUERIES, arr.toString())
            .apply()
    }

    fun clearRecentQueries(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_RECENT_QUERIES)
            .apply()
    }
}
