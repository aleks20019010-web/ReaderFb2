package com.nightread.app.data

import android.util.LruCache
import com.nightread.app.ui.customlayout.ReaderChapter

/**
 * Fast in-memory LRU cache for parsed book contents and extracted chapters.
 * Provides instant (<10ms) reopening for recently read books.
 */
object ReaderDocumentCache {
    private const val MAX_CACHE_ENTRIES = 5

    private val rawContentCache = object : LruCache<String, String>(MAX_CACHE_ENTRIES) {}
    private val chaptersCache = object : LruCache<String, List<ReaderChapter>>(MAX_CACHE_ENTRIES) {}
    private val notesCache = object : LruCache<String, Map<String, String>>(MAX_CACHE_ENTRIES) {}

    @Synchronized
    fun getRawContent(sha1OrPath: String): String? {
        if (sha1OrPath.isEmpty()) return null
        return rawContentCache.get(sha1OrPath)
    }

    @Synchronized
    fun putRawContent(sha1OrPath: String, content: String) {
        if (sha1OrPath.isNotEmpty() && content.isNotEmpty()) {
            rawContentCache.put(sha1OrPath, content)
        }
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
        chaptersCache.remove(sha1OrPath)
        notesCache.remove(sha1OrPath)
    }

    @Synchronized
    fun clear() {
        rawContentCache.evictAll()
        chaptersCache.evictAll()
        notesCache.evictAll()
    }
}
