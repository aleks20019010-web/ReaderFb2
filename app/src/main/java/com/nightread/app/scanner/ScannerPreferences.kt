package com.nightread.app.scanner

import android.content.Context
import android.content.SharedPreferences
import android.os.Environment
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

class ScannerPreferences(private val context: Context) {
    private val prefs: SharedPreferences = 
        context.getSharedPreferences("scanner_prefs", Context.MODE_PRIVATE)
    
    companion object {
        private const val TAG = "ScannerPreferences"
        private const val KEY_LAST_SCAN_TIME = "last_scan_time"
        private const val KEY_LAST_SCAN_COUNT = "last_scan_count"
        private const val KEY_LIBRARY_HASH = "library_hash"
        private const val KEY_TOTAL_BOOKS = "total_books"
        private const val KEY_LAST_SCAN_DURATION = "last_scan_duration"
        private const val KEY_CHECKED_NO_COVER = "checked_no_cover_sha1s"
        private const val KEY_NON_BOOK_ZIPS = "non_book_zip_cache"
        private const val KEY_DUPLICATE_SKIPPED_FILES = "duplicate_skipped_files_cache"
        private const val KEY_AUTO_SERIES_BACKFILL_VERSION = "auto_series_backfill_version"
        private const val MAX_NON_BOOK_ZIP_CACHE = 2000
        private const val MAX_DUPLICATE_SKIPPED_CACHE = 20000
    }
    
    fun saveLastScanTime(time: Long) {
        try {
            prefs.edit().putLong(KEY_LAST_SCAN_TIME, time).apply()
        } catch (e: Exception) {
            Log.e(TAG, "Error saving last scan time", e)
        }
    }
    
    fun getLastScanTime(): Long {
        return try {
            prefs.getLong(KEY_LAST_SCAN_TIME, 0)
        } catch (e: Exception) {
            0
        }
    }
    
    fun saveLastScanCount(count: Int) {
        try {
            prefs.edit().putInt(KEY_LAST_SCAN_COUNT, count).apply()
        } catch (e: Exception) {
            Log.e(TAG, "Error saving scan count", e)
        }
    }
    
    fun getLastScanCount(): Int {
        return try {
            prefs.getInt(KEY_LAST_SCAN_COUNT, 0)
        } catch (e: Exception) {
            0
        }
    }
    
    fun saveLibraryHash(hash: String) {
        try {
            prefs.edit().putString(KEY_LIBRARY_HASH, hash).apply()
        } catch (e: Exception) {
            Log.e(TAG, "Error saving library hash", e)
        }
    }
    
    fun getLibraryHash(): String? {
        return try {
            prefs.getString(KEY_LIBRARY_HASH, null)
        } catch (e: Exception) {
            null
        }
    }
    
    fun saveTotalBooks(count: Int) {
        try {
            prefs.edit().putInt(KEY_TOTAL_BOOKS, count).apply()
        } catch (e: Exception) {
            Log.e(TAG, "Error saving total books", e)
        }
    }
    
    fun getTotalBooks(): Int {
        return try {
            prefs.getInt(KEY_TOTAL_BOOKS, 0)
        } catch (e: Exception) {
            0
        }
    }
    
    fun saveLastScanDuration(duration: Long) {
        try {
            prefs.edit().putLong(KEY_LAST_SCAN_DURATION, duration).apply()
        } catch (e: Exception) {
            Log.e(TAG, "Error saving scan duration", e)
        }
    }
    
    fun getLastScanDuration(): Long {
        return try {
            prefs.getLong(KEY_LAST_SCAN_DURATION, 0)
        } catch (e: Exception) {
            0
        }
    }

    fun getCheckedNoCoverSha1s(): MutableSet<String> {
        return try {
            HashSet(prefs.getStringSet(KEY_CHECKED_NO_COVER, emptySet()) ?: emptySet())
        } catch (_: Exception) {
            HashSet()
        }
    }

    fun markCheckedNoCover(sha1s: Collection<String>) {
        if (sha1s.isEmpty()) return
        try {
            val current = getCheckedNoCoverSha1s()
            current.addAll(sha1s)
            prefs.edit().putStringSet(KEY_CHECKED_NO_COVER, current).apply()
        } catch (e: Exception) {
            Log.e(TAG, "Error saving checked no-cover cache", e)
        }
    }

    fun getNonBookZipCache(): MutableSet<String> {
        return try {
            HashSet(prefs.getStringSet(KEY_NON_BOOK_ZIPS, emptySet()) ?: emptySet())
        } catch (_: Exception) {
            HashSet()
        }
    }

    fun saveNonBookZipCache(entries: Set<String>) {
        try {
            val trimmed = if (entries.size > MAX_NON_BOOK_ZIP_CACHE) {
                entries.toList().takeLast(MAX_NON_BOOK_ZIP_CACHE).toSet()
            } else {
                HashSet(entries)
            }
            prefs.edit().putStringSet(KEY_NON_BOOK_ZIPS, trimmed).apply()
        } catch (e: Exception) {
            Log.e(TAG, "Error saving non-book zip cache", e)
        }
    }

    fun getDuplicateSkippedCache(): MutableSet<String> {
        return try {
            HashSet(prefs.getStringSet(KEY_DUPLICATE_SKIPPED_FILES, emptySet()) ?: emptySet())
        } catch (_: Exception) {
            HashSet()
        }
    }

    fun addDuplicateSkippedEntries(entries: Collection<String>) {
        if (entries.isEmpty()) return
        try {
            val current = getDuplicateSkippedCache()
            current.addAll(entries)
            val trimmed = if (current.size > MAX_DUPLICATE_SKIPPED_CACHE) {
                current.toList().takeLast(MAX_DUPLICATE_SKIPPED_CACHE).toSet()
            } else {
                current
            }
            prefs.edit().putStringSet(KEY_DUPLICATE_SKIPPED_FILES, trimmed).apply()
        } catch (e: Exception) {
            Log.e(TAG, "Error saving duplicate skipped cache", e)
        }
    }

    fun clearDuplicateSkippedCache() {
        try {
            prefs.edit().remove(KEY_DUPLICATE_SKIPPED_FILES).apply()
        } catch (e: Exception) {
            Log.e(TAG, "Error clearing duplicate skipped cache", e)
        }
    }

    fun getAutoSeriesBackfillVersion(): Int {
        return try {
            prefs.getInt(KEY_AUTO_SERIES_BACKFILL_VERSION, 0)
        } catch (_: Exception) {
            0
        }
    }

    fun setAutoSeriesBackfillVersion(version: Int) {
        try {
            prefs.edit().putInt(KEY_AUTO_SERIES_BACKFILL_VERSION, version).apply()
        } catch (e: Exception) {
            Log.e(TAG, "Error saving auto series backfill version", e)
        }
    }
    
    fun isLibraryChanged(currentHash: String): Boolean {
        return try {
            val savedHash = getLibraryHash()
            savedHash != currentHash
        } catch (e: Exception) {
            true
        }
    }
    
    suspend fun calculateMediaStoreHash(): String {
        return withContext(Dispatchers.IO) {
            try {
                val sb = StringBuilder()
                val uri = android.provider.MediaStore.Files.getContentUri("external")
                val projection = arrayOf(
                    android.provider.MediaStore.Files.FileColumns.DATA,
                    android.provider.MediaStore.Files.FileColumns.SIZE,
                    android.provider.MediaStore.Files.FileColumns.DATE_MODIFIED
                )
                val selection = buildString {
                    append("${android.provider.MediaStore.Files.FileColumns.DATA} LIKE '%.fb2' OR ")
                    append("${android.provider.MediaStore.Files.FileColumns.DATA} LIKE '%.epub' OR ")
                    append("${android.provider.MediaStore.Files.FileColumns.DATA} LIKE '%.fb3' OR ")
                    append("${android.provider.MediaStore.Files.FileColumns.DATA} LIKE '%.mobi' OR ")
                    append("${android.provider.MediaStore.Files.FileColumns.DATA} LIKE '%.azw' OR ")
                    append("${android.provider.MediaStore.Files.FileColumns.DATA} LIKE '%.azw3' OR ")
                    append("${android.provider.MediaStore.Files.FileColumns.DATA} LIKE '%.fbz' OR ")
                    append("${android.provider.MediaStore.Files.FileColumns.DATA} LIKE '%.zip'")
                }
                context.contentResolver.query(uri, projection, selection, null, null)?.use { cursor ->
                    val dataIdx = cursor.getColumnIndex(android.provider.MediaStore.Files.FileColumns.DATA)
                    val sizeIdx = cursor.getColumnIndex(android.provider.MediaStore.Files.FileColumns.SIZE)
                    val modIdx = cursor.getColumnIndex(android.provider.MediaStore.Files.FileColumns.DATE_MODIFIED)
                    while (cursor.moveToNext() && sb.length < 150_000) {
                        val path = if (dataIdx >= 0) cursor.getString(dataIdx) else null
                        if (!path.isNullOrBlank()) {
                            val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                            val mod = if (modIdx >= 0) cursor.getLong(modIdx) else 0L
                            sb.append(path).append('_').append(size).append('_').append(mod).append('|')
                        }
                    }
                }
                val input = if (sb.isNotEmpty()) sb.toString() else System.currentTimeMillis().toString()
                MessageDigest.getInstance("SHA-1")
                    .digest(input.toByteArray())
                    .joinToString("") { "%02x".format(it) }
            } catch (e: Exception) {
                Log.e(TAG, "Error calculating MediaStore hash", e)
                System.currentTimeMillis().toString()
            }
        }
    }
    
    fun clear() {
        try {
            prefs.edit().clear().apply()
        } catch (e: Exception) {
            Log.e(TAG, "Error clearing prefs", e)
        }
    }
}
