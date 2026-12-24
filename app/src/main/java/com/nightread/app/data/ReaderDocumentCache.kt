package com.nightread.app.data

import android.content.ComponentCallbacks2
import android.util.LruCache
import com.nightread.app.ui.customlayout.ReaderChapter

/**
 * Memory-budgeted in-memory LRU cache for parsed book contents, extracted chapters, and notes.
 * Dynamically caps memory usage relative to the process heap and trims gracefully on memory pressure.
 */
object ReaderDocumentCache {
    private const val MIN_RAW_BUDGET_BYTES = 6 * 1024 * 1024   // 6 MB
    private const val MAX_RAW_BUDGET_BYTES = 24 * 1024 * 1024  // 24 MB
    private const val CHAPTERS_BUDGET_BYTES = 2 * 1024 * 1024  // 2 MB
    private const val NOTES_BUDGET_BYTES = 2 * 1024 * 1024     // 2 MB

    private val rawBudgetBytes: Int = run {
        val maxHeap = Runtime.getRuntime().maxMemory().coerceAtLeast(32L * 1024L * 1024L)
        (maxHeap / 16L).coerceIn(MIN_RAW_BUDGET_BYTES.toLong(), MAX_RAW_BUDGET_BYTES.toLong()).toInt()
    }

    private fun estimateStringBytes(s: String): Int =
        (s.length.toLong() * 2L + 40L).coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()

    private data class CachedBodyHtml(
        val contentLength: Int,
        val contentHash: Int,
        val html: String
    )

    private val rawContentCache = object : LruCache<String, String>(rawBudgetBytes) {
        override fun sizeOf(key: String, value: String): Int = estimateStringBytes(value)
    }

    private val bodyHtmlCache = object : LruCache<String, CachedBodyHtml>(rawBudgetBytes) {
        override fun sizeOf(key: String, value: CachedBodyHtml): Int = estimateStringBytes(value.html)
    }

    private val chaptersCache = object : LruCache<String, List<ReaderChapter>>(CHAPTERS_BUDGET_BYTES) {
        override fun sizeOf(key: String, value: List<ReaderChapter>): Int {
            var bytes = 64L
            for (chapter in value) {
                bytes += estimateStringBytes(chapter.title).toLong() + 64L
            }
            return bytes.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
        }
    }

    private val notesCache = object : LruCache<String, Map<String, String>>(NOTES_BUDGET_BYTES) {
        override fun sizeOf(key: String, value: Map<String, String>): Int {
            var bytes = 64L
            for ((k, v) in value) {
                bytes += estimateStringBytes(k).toLong() + estimateStringBytes(v).toLong() + 32L
            }
            return bytes.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
        }
    }

    @Synchronized
    fun getRawContent(sha1OrPath: String): String? {
        if (sha1OrPath.isEmpty()) return null
        return rawContentCache.get(sha1OrPath)
    }

    @Synchronized
    fun putRawContent(sha1OrPath: String, content: String) {
        if (sha1OrPath.isEmpty() || content.isEmpty()) return
        val estimated = estimateStringBytes(content)
        // Skip caching single documents larger than 60% of the total budget to avoid thrashing
        if (estimated > (rawBudgetBytes * 0.6f).toInt()) return
        rawContentCache.put(sha1OrPath, content)
    }

    @Synchronized
    fun getBodyHtml(sha1OrPath: String, rawText: String): String? {
        if (sha1OrPath.isEmpty() || rawText.isEmpty()) return null
        val entry = bodyHtmlCache.get(sha1OrPath) ?: return null
        return if (entry.contentLength == rawText.length && entry.contentHash == rawText.hashCode()) {
            entry.html
        } else {
            bodyHtmlCache.remove(sha1OrPath)
            null
        }
    }

    @Synchronized
    fun putBodyHtml(sha1OrPath: String, rawText: String, bodyHtml: String) {
        if (sha1OrPath.isEmpty() || rawText.isEmpty() || bodyHtml.isEmpty()) return
        val estimated = estimateStringBytes(bodyHtml)
        if (estimated > (rawBudgetBytes * 0.6f).toInt()) return
        bodyHtmlCache.put(sha1OrPath, CachedBodyHtml(rawText.length, rawText.hashCode(), bodyHtml))
    }

    @Synchronized
    fun getNotes(sha1OrPath: String): Map<String, String>? {
        if (sha1OrPath.isEmpty()) return null
        return notesCache.get(sha1OrPath)
    }

    @Synchronized
    fun putNotes(sha1OrPath: String, notes: Map<String, String>) {
        if (sha1OrPath.isNotEmpty() && notes.isNotEmpty()) {
            notesCache.put(sha1OrPath, notes)
        }
    }

    @Synchronized
    fun getChapters(key: String): List<ReaderChapter>? {
        if (key.isEmpty()) return null
        return chaptersCache.get(key)
    }

    @Synchronized
    fun putChapters(key: String, chapters: List<ReaderChapter>) {
        if (key.isNotEmpty()) {
            chaptersCache.put(key, chapters)
        }
    }

    @Synchronized
    fun invalidate(sha1OrPath: String) {
        if (sha1OrPath.isEmpty()) return
        rawContentCache.remove(sha1OrPath)
        bodyHtmlCache.remove(sha1OrPath)
        chaptersCache.remove(sha1OrPath)
        notesCache.remove(sha1OrPath)
    }

    @Synchronized
    fun clear() {
        rawContentCache.evictAll()
        bodyHtmlCache.evictAll()
        chaptersCache.evictAll()
        notesCache.evictAll()
    }

    /**
     * Releases cached book payloads proportionally when Android signals memory pressure.
     */
    @Synchronized
    fun onTrimMemory(level: Int) {
        when (level) {
            ComponentCallbacks2.TRIM_MEMORY_COMPLETE,
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> {
                rawContentCache.evictAll()
                bodyHtmlCache.evictAll()
                chaptersCache.evictAll()
                notesCache.evictAll()
            }
            ComponentCallbacks2.TRIM_MEMORY_MODERATE,
            ComponentCallbacks2.TRIM_MEMORY_BACKGROUND,
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
                rawContentCache.trimToSize(rawBudgetBytes / 3)
                bodyHtmlCache.trimToSize(rawBudgetBytes / 3)
                chaptersCache.trimToSize(CHAPTERS_BUDGET_BYTES / 2)
                notesCache.trimToSize(NOTES_BUDGET_BYTES / 2)
            }
            ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> {
                rawContentCache.trimToSize(rawBudgetBytes / 2)
                bodyHtmlCache.trimToSize(rawBudgetBytes / 2)
            }
        }
    }
}
