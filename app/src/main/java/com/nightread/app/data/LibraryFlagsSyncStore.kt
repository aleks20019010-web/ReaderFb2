package com.nightread.app.data

import android.content.Context
import java.io.File

/**
 * Tracks per-book timestamps for Favorite / Want-to-Read flags so cross-device LWW sync
 * can preserve explicit removals without modifying the Room BookEntity schema.
 */
object LibraryFlagsSyncStore {
    private const val PREFS_NAME = "library_flags_sync_prefs"
    private const val KEY_TS_PREFIX = "flags_ts_"
    private const val KEY_GLOBAL_UPDATED_AT = "flags_global_updated_at"

    fun getBookFlagUpdatedAt(context: Context, sha1: String): Long {
        if (sha1.isBlank()) return 0L
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(KEY_TS_PREFIX + sha1, 0L)
    }

    fun getLastUpdatedAt(context: Context): Long {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(KEY_GLOBAL_UPDATED_AT, 0L)
    }

    fun recordFlagChange(
        context: Context,
        sha1: String,
        timestamp: Long = System.currentTimeMillis()
    ) {
        if (sha1.isBlank()) return
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putLong(KEY_TS_PREFIX + sha1, timestamp)
            .putLong(KEY_GLOBAL_UPDATED_AT, timestamp)
            .apply()
        SyncOutboxManager.markLibraryFlagsDirty(appCtx, timestamp)
        runCatching {
            com.nightread.app.service.ProgressSyncWorker.schedulePendingSync(appCtx, delaySeconds = 3L)
        }
    }

    fun recordBatchFlagChanges(
        context: Context,
        sha1s: Collection<String>,
        timestamp: Long = System.currentTimeMillis()
    ) {
        if (sha1s.isEmpty()) return
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        var anyRecorded = false
        for (sha1 in sha1s) {
            if (sha1.isBlank()) continue
            editor.putLong(KEY_TS_PREFIX + sha1, timestamp)
            anyRecorded = true
        }
        if (!anyRecorded) return
        editor.putLong(KEY_GLOBAL_UPDATED_AT, timestamp)
        editor.apply()
        SyncOutboxManager.markLibraryFlagsDirty(appCtx, timestamp)
        runCatching {
            com.nightread.app.service.ProgressSyncWorker.schedulePendingSync(appCtx, delaySeconds = 3L)
        }
    }

    fun exportSyncBundle(context: Context, books: List<BookEntity>): SyncLibraryFlagsBundlePayload {
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        var maxTs = prefs.getLong(KEY_GLOBAL_UPDATED_AT, 0L)

        val items = books.mapNotNull { book ->
            val recordedTs = prefs.getLong(KEY_TS_PREFIX + book.sha1, 0L)
            if (!book.isFavorite && !book.isWantToRead && recordedTs <= 0L) {
                return@mapNotNull null
            }
            val fn = book.filePath?.let { File(it).name } ?: "${book.title}.fb2"
            val syncKey = SyncKeyHelper.getSyncKey(fn, book.sha1)
            if (syncKey.isBlank()) return@mapNotNull null
            val effectiveTs = if (recordedTs > 0L) {
                recordedTs
            } else {
                // Pre-sync favorite/wantToRead seeded with current timestamp and persisted once
                now
            }
            if (effectiveTs > maxTs) maxTs = effectiveTs
            LibraryBookFlagSyncPayload(
                syncKey = syncKey,
                sha1 = book.sha1,
                title = book.title,
                author = book.author,
                isFavorite = book.isFavorite,
                isWantToRead = book.isWantToRead,
                updatedAt = effectiveTs
            )
        }
        return SyncLibraryFlagsBundlePayload(
            version = 1,
            lastUpdated = maxTs,
            items = items
        )
    }

    /**
     * Merges remote library flags bundle against local BookEntity rows.
     * Returns Pair(localBooksUpdated, remoteNeedsUpload).
     */
    suspend fun mergeRemoteBundle(
        context: Context,
        remote: SyncLibraryFlagsBundlePayload,
        bookDao: BookDao
    ): Pair<Boolean, Boolean> {
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val localBooks = runCatching { bookDao.getAllBooksSync() }.getOrDefault(emptyList())
        if (localBooks.isEmpty()) {
            return false to false
        }

        val bySha1 = HashMap<String, BookEntity>(localBooks.size)
        val bySyncKey = HashMap<String, BookEntity>(localBooks.size)
        for (book in localBooks) {
            if (book.sha1.isNotBlank()) bySha1[book.sha1] = book
            val fn = book.filePath?.let { File(it).name } ?: "${book.title}.fb2"
            val sk = SyncKeyHelper.getSyncKey(fn, book.sha1)
            if (sk.isNotBlank()) bySyncKey[sk] = book
        }
        val dedupIndex = BookDeduplicationIndex(localBooks)

        val remoteBySyncKey = LinkedHashMap<String, LibraryBookFlagSyncPayload>()
        for (item in remote.items) {
            val key = item.syncKey.ifBlank { item.sha1 }
            if (key.isBlank()) continue
            val prev = remoteBySyncKey[key]
            if (prev == null || item.updatedAt > prev.updatedAt) {
                remoteBySyncKey[key] = item
            }
        }

        val booksToUpdate = ArrayList<BookEntity>()
        val editor = prefs.edit()
        val consumedSha1s = HashSet<String>()
        var localChanged = false
        var remoteNeedsUpload = false
        var maxGlobalTs = prefs.getLong(KEY_GLOBAL_UPDATED_AT, 0L)

        for (r in remoteBySyncKey.values) {
            val matched = bySha1[r.sha1]
                ?: bySyncKey[r.syncKey]
                ?: dedupIndex.findDuplicate(BookEntity(sha1 = r.sha1, title = r.title, author = r.author))?.existing

            if (matched == null) continue
            consumedSha1s.add(matched.sha1)
            val localTs = prefs.getLong(KEY_TS_PREFIX + matched.sha1, 0L)

            if (r.updatedAt > localTs) {
                val hasInitialLocalTrueWithoutTs = localTs == 0L &&
                    ((matched.isFavorite && !r.isFavorite) || (matched.isWantToRead && !r.isWantToRead))
                if (hasInitialLocalTrueWithoutTs) {
                    // Never clobber pre-existing local flags during the very first cloud sync
                    val nextFav = matched.isFavorite || r.isFavorite
                    val nextWant = matched.isWantToRead || r.isWantToRead
                    if (nextFav != matched.isFavorite || nextWant != matched.isWantToRead) {
                        booksToUpdate.add(matched.copy(isFavorite = nextFav, isWantToRead = nextWant))
                        localChanged = true
                    }
                    val nowTs = maxOf(r.updatedAt, System.currentTimeMillis())
                    editor.putLong(KEY_TS_PREFIX + matched.sha1, nowTs)
                    if (nowTs > maxGlobalTs) maxGlobalTs = nowTs
                    remoteNeedsUpload = true
                } else {
                    if (matched.isFavorite != r.isFavorite || matched.isWantToRead != r.isWantToRead) {
                        booksToUpdate.add(
                            matched.copy(
                                isFavorite = r.isFavorite,
                                isWantToRead = r.isWantToRead
                            )
                        )
                        localChanged = true
                    }
                    editor.putLong(KEY_TS_PREFIX + matched.sha1, r.updatedAt)
                    if (r.updatedAt > maxGlobalTs) maxGlobalTs = r.updatedAt
                }
            } else if (localTs > r.updatedAt ||
                matched.isFavorite != r.isFavorite ||
                matched.isWantToRead != r.isWantToRead
            ) {
                remoteNeedsUpload = true
            }
        }

        // Check any local flagged books missing from remote
        for (book in localBooks) {
            if (book.sha1 in consumedSha1s) continue
            val localTs = prefs.getLong(KEY_TS_PREFIX + book.sha1, 0L)
            if (book.isFavorite || book.isWantToRead || localTs > 0L) {
                remoteNeedsUpload = true
                break
            }
        }

        if (booksToUpdate.isNotEmpty()) {
            booksToUpdate.chunked(200).forEach { chunk ->
                bookDao.updateBooks(chunk)
            }
        }
        if (localChanged || maxGlobalTs > prefs.getLong(KEY_GLOBAL_UPDATED_AT, 0L)) {
            editor.putLong(KEY_GLOBAL_UPDATED_AT, maxGlobalTs)
            editor.apply()
        }
        return localChanged to remoteNeedsUpload
    }
}
