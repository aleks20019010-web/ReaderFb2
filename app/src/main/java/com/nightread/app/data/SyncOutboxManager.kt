package com.nightread.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Durable offline outbox queue for background sync.
 *
 * Persists every book with unsynced reading progress (and a dirty flag for notes)
 * in atomic SharedPreferences JSON so nothing is lost when switching between books
 * offline, hitting temporary network errors, or restarting the process.
 */
object SyncOutboxManager {
    private const val PREFS_NAME = "sync_outbox_prefs"
    private const val KEY_PROGRESS_ENTRIES = "pending_progress_entries"
    private const val KEY_META_DIRTY_BOOKS = "pending_meta_books"
    private const val KEY_NOTES_DIRTY = "notes_dirty"
    private const val KEY_NOTES_DIRTY_TS = "notes_dirty_ts"
    private const val KEY_BOOKMARKS_DIRTY = "bookmarks_dirty"
    private const val KEY_BOOKMARKS_DIRTY_TS = "bookmarks_dirty_ts"
    private const val KEY_PROFILE_DIRTY = "profile_dirty"
    private const val KEY_PROFILE_DIRTY_TS = "profile_dirty_ts"
    private const val KEY_LIBRARY_FLAGS_DIRTY = "library_flags_dirty"
    private const val KEY_LIBRARY_FLAGS_DIRTY_TS = "library_flags_dirty_ts"
    private const val KEY_TTS_DICT_DIRTY = "tts_dict_dirty"
    private const val KEY_TTS_DICT_DIRTY_TS = "tts_dict_dirty_ts"
    private const val KEY_STATS_DIRTY = "reading_stats_dirty"
    private const val KEY_STATS_DIRTY_TS = "reading_stats_dirty_ts"
    private const val KEY_BOOK_META_DIRTY = "book_meta_dirty"
    private const val KEY_BOOK_META_DIRTY_TS = "book_meta_dirty_ts"
    private const val MAX_ENTRIES = 128

    private val lock = Any()

    data class PendingProgressEntry(
        val sha1: String,
        val charOffset: Int,
        val timestamp: Long,
        val attempts: Int = 0,
        val lastError: String? = null
    )

    data class OutboxSummary(
        val progressEntries: List<PendingProgressEntry>,
        val notesDirty: Boolean,
        val notesDirtyTs: Long,
        val bookmarksDirty: Boolean,
        val bookmarksDirtyTs: Long,
        val dirtyMetaBookIds: Set<String> = emptySet(),
        val profileDirty: Boolean = false,
        val profileDirtyTs: Long = 0L,
        val libraryFlagsDirty: Boolean = false,
        val libraryFlagsDirtyTs: Long = 0L,
        val ttsDictionaryDirty: Boolean = false,
        val ttsDictionaryDirtyTs: Long = 0L,
        val readingStatsDirty: Boolean = false,
        val readingStatsDirtyTs: Long = 0L,
        val bookMetadataDirty: Boolean = false,
        val bookMetadataDirtyTs: Long = 0L
    ) {
        val totalCount: Int
            get() = progressEntries.size +
                (if (notesDirty) 1 else 0) +
                (if (bookmarksDirty) 1 else 0) +
                (if (profileDirty) 1 else 0) +
                (if (libraryFlagsDirty) 1 else 0) +
                (if (ttsDictionaryDirty) 1 else 0) +
                (if (readingStatsDirty) 1 else 0) +
                (if (bookMetadataDirty) 1 else 0)
    }

    private val _pendingCountFlow = MutableStateFlow(0)
    val pendingCountFlow: StateFlow<Int> = _pendingCountFlow.asStateFlow()

    private fun readEntriesLocked(context: Context): LinkedHashMap<String, PendingProgressEntry> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_PROGRESS_ENTRIES, null)
        val map = LinkedHashMap<String, PendingProgressEntry>()
        if (raw.isNullOrBlank()) return map
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val sha1 = obj.optString("sha1", "").trim()
                val offset = obj.optInt("charOffset", -1)
                val ts = obj.optLong("timestamp", 0L)
                val attempts = obj.optInt("attempts", 0)
                val lastError = obj.optString("lastError", "").takeIf { it.isNotBlank() }
                if (sha1.isNotEmpty() && offset > 0) {
                    map[sha1] = PendingProgressEntry(
                        sha1 = sha1,
                        charOffset = offset,
                        timestamp = ts,
                        attempts = attempts,
                        lastError = lastError
                    )
                }
            }
        }
        return map
    }

    private fun writeEntriesLocked(context: Context, entries: LinkedHashMap<String, PendingProgressEntry>) {
        val trimmed = if (entries.size > MAX_ENTRIES) {
            val sorted = entries.values.sortedByDescending { it.timestamp }.take(MAX_ENTRIES)
            LinkedHashMap<String, PendingProgressEntry>().apply {
                sorted.forEach { put(it.sha1, it) }
            }
        } else {
            entries
        }
        val arr = JSONArray()
        for (entry in trimmed.values) {
            val obj = JSONObject()
                .put("sha1", entry.sha1)
                .put("charOffset", entry.charOffset)
                .put("timestamp", entry.timestamp)
                .put("attempts", entry.attempts)
            if (!entry.lastError.isNullOrBlank()) {
                obj.put("lastError", entry.lastError.take(200))
            }
            arr.put(obj)
        }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_PROGRESS_ENTRIES, arr.toString()).commit()
        _pendingCountFlow.value = computeCountLocked(prefs, trimmed.size)
    }

    private fun computeCountLocked(prefs: android.content.SharedPreferences, progressCount: Int): Int {
        return progressCount +
            (if (prefs.getBoolean(KEY_NOTES_DIRTY, false)) 1 else 0) +
            (if (prefs.getBoolean(KEY_BOOKMARKS_DIRTY, false)) 1 else 0) +
            (if (prefs.getBoolean(KEY_PROFILE_DIRTY, false)) 1 else 0) +
            (if (prefs.getBoolean(KEY_LIBRARY_FLAGS_DIRTY, false)) 1 else 0) +
            (if (prefs.getBoolean(KEY_TTS_DICT_DIRTY, false)) 1 else 0) +
            (if (prefs.getBoolean(KEY_STATS_DIRTY, false)) 1 else 0) +
            (if (prefs.getBoolean(KEY_BOOK_META_DIRTY, false)) 1 else 0)
    }

    private fun refreshCountLocked(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _pendingCountFlow.value = computeCountLocked(prefs, readEntriesLocked(context).size)
    }

    fun refreshPendingCount(context: Context): Int = synchronized(lock) {
        refreshCountLocked(context)
        _pendingCountFlow.value
    }

    fun getPendingCount(context: Context): Int = synchronized(lock) {
        refreshCountLocked(context)
        _pendingCountFlow.value
    }

    fun enqueueProgress(
        context: Context,
        sha1: String,
        charOffset: Int,
        timestamp: Long = 0L
    ) {
        if (sha1.isBlank() || charOffset <= 0) return
        val effectiveTs = if (timestamp > 0L) timestamp else System.currentTimeMillis()
        synchronized(lock) {
            val entries = readEntriesLocked(context)
            val existing = entries[sha1]
            if (existing != null) {
                if (effectiveTs < existing.timestamp) {
                    refreshCountLocked(context)
                    return
                }
                if (effectiveTs == existing.timestamp && charOffset == existing.charOffset) {
                    refreshCountLocked(context)
                    return
                }
            }
            entries[sha1] = PendingProgressEntry(
                sha1 = sha1,
                charOffset = charOffset,
                timestamp = effectiveTs,
                attempts = 0,
                lastError = null
            )
            writeEntriesLocked(context, entries)
        }
    }

    fun markProgressUploaded(
        context: Context,
        sha1: String,
        charOffset: Int,
        timestamp: Long
    ) {
        if (sha1.isBlank()) return
        synchronized(lock) {
            val entries = readEntriesLocked(context)
            val existing = entries[sha1] ?: run {
                refreshCountLocked(context)
                return
            }
            val matchesOrOlder = (timestamp > 0L && existing.timestamp <= timestamp) ||
                (existing.charOffset == charOffset && existing.timestamp <= timestamp.coerceAtLeast(existing.timestamp))
            if (matchesOrOlder) {
                entries.remove(sha1)
                writeEntriesLocked(context, entries)
            } else {
                refreshCountLocked(context)
            }
        }
    }

    fun recordAttemptFailure(context: Context, sha1: String, reason: String?) {
        if (sha1.isBlank()) return
        synchronized(lock) {
            val entries = readEntriesLocked(context)
            val existing = entries[sha1] ?: return
            entries[sha1] = existing.copy(
                attempts = (existing.attempts + 1).coerceAtMost(999),
                lastError = reason?.take(200)
            )
            writeEntriesLocked(context, entries)
        }
    }

    fun getPendingProgressEntries(context: Context): List<PendingProgressEntry> = synchronized(lock) {
        readEntriesLocked(context).values.sortedByDescending { it.timestamp }
    }

    fun markBookMetaDirty(context: Context, bookSha1OrId: String, timestamp: Long = System.currentTimeMillis()) = synchronized(lock) {
        if (bookSha1OrId.isBlank()) return@synchronized
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val current = prefs.getStringSet(KEY_META_DIRTY_BOOKS, emptySet())?.toMutableSet() ?: mutableSetOf()
        current.add(bookSha1OrId.trim())
        prefs.edit()
            .putStringSet(KEY_META_DIRTY_BOOKS, current)
            .commit()
        refreshCountLocked(context)
    }

    fun getDirtyMetaBookIds(context: Context): Set<String> = synchronized(lock) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getStringSet(KEY_META_DIRTY_BOOKS, emptySet())
            ?.toSet()
            ?: emptySet()
    }

    fun markBookMetaSynced(context: Context, bookId: String, syncedAtMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val current = prefs.getStringSet(KEY_META_DIRTY_BOOKS, emptySet())?.toMutableSet() ?: mutableSetOf()
        current.remove(bookId.trim())
        val editor = prefs.edit().putStringSet(KEY_META_DIRTY_BOOKS, current)
        if (current.isEmpty()) {
            if (prefs.getLong(KEY_NOTES_DIRTY_TS, 0L) <= syncedAtMs) {
                editor.putBoolean(KEY_NOTES_DIRTY, false)
            }
            if (prefs.getLong(KEY_BOOKMARKS_DIRTY_TS, 0L) <= syncedAtMs) {
                editor.putBoolean(KEY_BOOKMARKS_DIRTY, false)
            }
        }
        editor.commit()
        refreshCountLocked(context)
    }

    fun markNotesDirty(
        context: Context,
        timestamp: Long = System.currentTimeMillis(),
        bookId: String? = null
    ) = synchronized(lock) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
            .putBoolean(KEY_NOTES_DIRTY, true)
            .putLong(KEY_NOTES_DIRTY_TS, timestamp)
        if (!bookId.isNullOrBlank()) {
            val books = prefs.getStringSet(KEY_META_DIRTY_BOOKS, emptySet())?.toMutableSet() ?: mutableSetOf()
            books.add(bookId.trim())
            editor.putStringSet(KEY_META_DIRTY_BOOKS, books)
        }
        editor.commit()
        refreshCountLocked(context)
    }

    fun markNotesSynced(context: Context, syncedAtMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val dirtyTs = prefs.getLong(KEY_NOTES_DIRTY_TS, 0L)
        if (dirtyTs <= syncedAtMs) {
            val editor = prefs.edit().putBoolean(KEY_NOTES_DIRTY, false)
            if (!prefs.getBoolean(KEY_BOOKMARKS_DIRTY, false)) {
                editor.remove(KEY_META_DIRTY_BOOKS)
            }
            editor.commit()
        }
        refreshCountLocked(context)
    }

    fun isNotesDirty(context: Context): Boolean = synchronized(lock) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_NOTES_DIRTY, false)
    }

    fun getNotesDirtyTimestamp(context: Context): Long = synchronized(lock) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong(KEY_NOTES_DIRTY_TS, 0L)
    }

    fun markBookmarksDirty(
        context: Context,
        timestamp: Long = System.currentTimeMillis(),
        bookSha1: String? = null
    ) = synchronized(lock) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
            .putBoolean(KEY_BOOKMARKS_DIRTY, true)
            .putLong(KEY_BOOKMARKS_DIRTY_TS, timestamp)
        if (!bookSha1.isNullOrBlank()) {
            val books = prefs.getStringSet(KEY_META_DIRTY_BOOKS, emptySet())?.toMutableSet() ?: mutableSetOf()
            books.add(bookSha1.trim())
            editor.putStringSet(KEY_META_DIRTY_BOOKS, books)
        }
        editor.commit()
        refreshCountLocked(context)
    }

    fun markBookmarksSynced(context: Context, syncedAtMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val dirtyTs = prefs.getLong(KEY_BOOKMARKS_DIRTY_TS, 0L)
        if (dirtyTs <= syncedAtMs) {
            val editor = prefs.edit().putBoolean(KEY_BOOKMARKS_DIRTY, false)
            if (!prefs.getBoolean(KEY_NOTES_DIRTY, false)) {
                editor.remove(KEY_META_DIRTY_BOOKS)
            }
            editor.commit()
        }
        refreshCountLocked(context)
    }

    fun isBookmarksDirty(context: Context): Boolean = synchronized(lock) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_BOOKMARKS_DIRTY, false)
    }

    fun getBookmarksDirtyTimestamp(context: Context): Long = synchronized(lock) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong(KEY_BOOKMARKS_DIRTY_TS, 0L)
    }

    fun markProfileDirty(context: Context, timestamp: Long = System.currentTimeMillis()) = synchronized(lock) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(KEY_PROFILE_DIRTY, true)
            .putLong(KEY_PROFILE_DIRTY_TS, timestamp)
            .commit()
        refreshCountLocked(context)
    }

    fun markProfileSynced(context: Context, syncedAtMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getLong(KEY_PROFILE_DIRTY_TS, 0L) <= syncedAtMs) {
            prefs.edit().putBoolean(KEY_PROFILE_DIRTY, false).commit()
        }
        refreshCountLocked(context)
    }

    fun isProfileDirty(context: Context): Boolean = synchronized(lock) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_PROFILE_DIRTY, false)
    }

    fun markLibraryFlagsDirty(context: Context, timestamp: Long = System.currentTimeMillis()) = synchronized(lock) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(KEY_LIBRARY_FLAGS_DIRTY, true)
            .putLong(KEY_LIBRARY_FLAGS_DIRTY_TS, timestamp)
            .commit()
        refreshCountLocked(context)
    }

    fun markLibraryFlagsSynced(context: Context, syncedAtMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getLong(KEY_LIBRARY_FLAGS_DIRTY_TS, 0L) <= syncedAtMs) {
            prefs.edit().putBoolean(KEY_LIBRARY_FLAGS_DIRTY, false).commit()
        }
        refreshCountLocked(context)
    }

    fun isLibraryFlagsDirty(context: Context): Boolean = synchronized(lock) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_LIBRARY_FLAGS_DIRTY, false)
    }

    fun markTtsDictionaryDirty(context: Context, timestamp: Long = System.currentTimeMillis()) = synchronized(lock) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(KEY_TTS_DICT_DIRTY, true)
            .putLong(KEY_TTS_DICT_DIRTY_TS, timestamp)
            .commit()
        refreshCountLocked(context)
    }

    fun markTtsDictionarySynced(context: Context, syncedAtMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getLong(KEY_TTS_DICT_DIRTY_TS, 0L) <= syncedAtMs) {
            prefs.edit().putBoolean(KEY_TTS_DICT_DIRTY, false).commit()
        }
        refreshCountLocked(context)
    }

    fun isTtsDictionaryDirty(context: Context): Boolean = synchronized(lock) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_TTS_DICT_DIRTY, false)
    }

    fun markReadingStatsDirty(context: Context, timestamp: Long = System.currentTimeMillis()) = synchronized(lock) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(KEY_STATS_DIRTY, true)
            .putLong(KEY_STATS_DIRTY_TS, timestamp)
            .commit()
        refreshCountLocked(context)
    }

    fun markReadingStatsSynced(context: Context, syncedAtMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getLong(KEY_STATS_DIRTY_TS, 0L) <= syncedAtMs) {
            prefs.edit().putBoolean(KEY_STATS_DIRTY, false).commit()
        }
        refreshCountLocked(context)
    }

    fun isReadingStatsDirty(context: Context): Boolean = synchronized(lock) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_STATS_DIRTY, false)
    }

    fun markBookMetadataDirty(context: Context, timestamp: Long = System.currentTimeMillis()) = synchronized(lock) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(KEY_BOOK_META_DIRTY, true)
            .putLong(KEY_BOOK_META_DIRTY_TS, timestamp)
            .commit()
        refreshCountLocked(context)
    }

    fun markBookMetadataSynced(context: Context, syncedAtMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getLong(KEY_BOOK_META_DIRTY_TS, 0L) <= syncedAtMs) {
            prefs.edit().putBoolean(KEY_BOOK_META_DIRTY, false).commit()
        }
        refreshCountLocked(context)
    }

    fun isBookMetadataDirty(context: Context): Boolean = synchronized(lock) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_BOOK_META_DIRTY, false)
    }

    fun getOutboxSummary(context: Context): OutboxSummary = synchronized(lock) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val entries = readEntriesLocked(context).values.sortedByDescending { it.timestamp }
        OutboxSummary(
            progressEntries = entries,
            notesDirty = prefs.getBoolean(KEY_NOTES_DIRTY, false),
            notesDirtyTs = prefs.getLong(KEY_NOTES_DIRTY_TS, 0L),
            bookmarksDirty = prefs.getBoolean(KEY_BOOKMARKS_DIRTY, false),
            bookmarksDirtyTs = prefs.getLong(KEY_BOOKMARKS_DIRTY_TS, 0L),
            dirtyMetaBookIds = prefs.getStringSet(KEY_META_DIRTY_BOOKS, emptySet())?.toSet() ?: emptySet(),
            profileDirty = prefs.getBoolean(KEY_PROFILE_DIRTY, false),
            profileDirtyTs = prefs.getLong(KEY_PROFILE_DIRTY_TS, 0L),
            libraryFlagsDirty = prefs.getBoolean(KEY_LIBRARY_FLAGS_DIRTY, false),
            libraryFlagsDirtyTs = prefs.getLong(KEY_LIBRARY_FLAGS_DIRTY_TS, 0L),
            ttsDictionaryDirty = prefs.getBoolean(KEY_TTS_DICT_DIRTY, false),
            ttsDictionaryDirtyTs = prefs.getLong(KEY_TTS_DICT_DIRTY_TS, 0L),
            readingStatsDirty = prefs.getBoolean(KEY_STATS_DIRTY, false),
            readingStatsDirtyTs = prefs.getLong(KEY_STATS_DIRTY_TS, 0L),
            bookMetadataDirty = prefs.getBoolean(KEY_BOOK_META_DIRTY, false),
            bookMetadataDirtyTs = prefs.getLong(KEY_BOOK_META_DIRTY_TS, 0L)
        )
    }

    fun clearProgressEntry(context: Context, sha1: String) = synchronized(lock) {
        if (sha1.isBlank()) return@synchronized
        val entries = readEntriesLocked(context)
        if (entries.remove(sha1) != null) {
            writeEntriesLocked(context, entries)
        } else {
            refreshCountLocked(context)
        }
    }

    fun clearAll(context: Context) = synchronized(lock) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .remove(KEY_PROGRESS_ENTRIES)
            .remove(KEY_META_DIRTY_BOOKS)
            .putBoolean(KEY_NOTES_DIRTY, false)
            .putBoolean(KEY_BOOKMARKS_DIRTY, false)
            .putBoolean(KEY_PROFILE_DIRTY, false)
            .putBoolean(KEY_LIBRARY_FLAGS_DIRTY, false)
            .putBoolean(KEY_TTS_DICT_DIRTY, false)
            .putBoolean(KEY_STATS_DIRTY, false)
            .putBoolean(KEY_BOOK_META_DIRTY, false)
            .commit()
        _pendingCountFlow.value = 0
    }

    fun hasPending(context: Context): Boolean = synchronized(lock) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        readEntriesLocked(context).isNotEmpty() ||
            prefs.getBoolean(KEY_NOTES_DIRTY, false) ||
            prefs.getBoolean(KEY_BOOKMARKS_DIRTY, false) ||
            prefs.getBoolean(KEY_PROFILE_DIRTY, false) ||
            prefs.getBoolean(KEY_LIBRARY_FLAGS_DIRTY, false) ||
            prefs.getBoolean(KEY_TTS_DICT_DIRTY, false) ||
            prefs.getBoolean(KEY_STATS_DIRTY, false) ||
            prefs.getBoolean(KEY_BOOK_META_DIRTY, false)
    }
}
