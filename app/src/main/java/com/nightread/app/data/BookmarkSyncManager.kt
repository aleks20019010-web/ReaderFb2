package com.nightread.app.data

import android.content.Context
import java.util.Locale

/**
 * Tracks stable sync keys and local deletion tombstones for bookmarks so
 * cloud sync merges bookmarks across devices without resurrecting deleted ones.
 */
object BookmarkSyncManager {
    private const val SYNC_PREFS = "bookmark_sync_prefs"
    private const val KEY_DELETED_BOOKMARKS = "deleted_bookmark_keys"

    fun buildSyncKey(
        bookTitle: String,
        charOffset: Int,
        snippet: String
    ): String {
        return "${bookTitle.trim().lowercase(Locale.ROOT)}|$charOffset|${snippet.trim()}"
    }

    fun deterministicLegacyUuid(
        bookTitle: String,
        charOffset: Int,
        snippet: String
    ): String {
        val seed = "nr_bookmark_v1|${buildSyncKey(bookTitle, charOffset, snippet)}"
        return java.util.UUID.nameUUIDFromBytes(seed.toByteArray(Charsets.UTF_8)).toString()
    }

    fun getDeletedKeys(context: Context): Set<String> {
        val prefs = context.applicationContext.getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE)
        return prefs.getStringSet(KEY_DELETED_BOOKMARKS, emptySet())?.toSet() ?: emptySet()
    }

    fun markDeletedKey(context: Context, key: String) {
        val prefs = context.applicationContext.getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE)
        val updated = prefs.getStringSet(KEY_DELETED_BOOKMARKS, emptySet())?.toMutableSet() ?: mutableSetOf()
        if (updated.add(key)) {
            prefs.edit().putStringSet(KEY_DELETED_BOOKMARKS, updated).apply()
        }
    }

    fun unmarkDeletedKey(context: Context, key: String) {
        val prefs = context.applicationContext.getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE)
        val current = prefs.getStringSet(KEY_DELETED_BOOKMARKS, emptySet()) ?: return
        if (key in current) {
            val updated = current.toMutableSet().apply { remove(key) }
            prefs.edit().putStringSet(KEY_DELETED_BOOKMARKS, updated).apply()
        }
    }
}
