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
    private const val KEY_NOTES_DIRTY = "notes_dirty"
    private const val KEY_NOTES_DIRTY_TS = "notes_dirty_ts"
    private const val MAX_ENTRIES = 128

    private val lock = Any()

    data class PendingProgressEntry(
        val sha1: String,
        val charOffset: Int,
        val timestamp: Long,
        val attempts: Int = 0,
        val lastError: String? = null
    )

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
        // Keep newest entries if queue ever grows beyond MAX_ENTRIES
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
        prefs.edit().putString(KEY_PROGRESS_ENTRIES, arr.toString()).apply()
        val notesDirty = prefs.getBoolean(KEY_NOTES_DIRTY, false)
        _pendingCountFlow.value = trimmed.size + if (notesDirty) 1 else 0
    }

    private fun refreshCountLocked(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val count = readEntriesLocked(context).size + if (prefs.getBoolean(KEY_NOTES_DIRTY, false)) 1 else 0
        _pendingCountFlow.value = count
    }

    fun refreshPendingCount(context: Context): Int = synchronized(lock) {
        refreshCountLocked(context)
        _pendingCountFlow.value
    }

    fun getPendingCount(context: Context): Int = synchronized(lock) {
        refreshCountLocked(context)
        _pendingCountFlow.value
    }

    /**
     * Adds or updates a dirty reading progress entry in the outbox.
     * Newer timestamps always win; equal timestamps never overwrite a further offset with 0.
     */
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
                    // Preserve newer queued entry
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

    /**
     * Removes a progress entry only if the uploaded snapshot is at least as new
     * as what is currently queued, preventing race conditions with concurrent page turns.
     */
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

    fun markNotesDirty(context: Context, timestamp: Long = System.currentTimeMillis()) = synchronized(lock) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(KEY_NOTES_DIRTY, true)
            .putLong(KEY_NOTES_DIRTY_TS, timestamp)
            .apply()
        refreshCountLocked(context)
    }

    fun markNotesSynced(context: Context, syncedAtMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val dirtyTs = prefs.getLong(KEY_NOTES_DIRTY_TS, 0L)
        if (dirtyTs <= syncedAtMs) {
            prefs.edit()
                .putBoolean(KEY_NOTES_DIRTY, false)
                .apply()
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

    fun hasPending(context: Context): Boolean = synchronized(lock) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        readEntriesLocked(context).isNotEmpty() || prefs.getBoolean(KEY_NOTES_DIRTY, false)
    }
}
