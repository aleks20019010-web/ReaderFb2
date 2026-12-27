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
    private const val KEY_REMOTE_FLAGS_CACHE = "remote_flags_cache"

    fun getBookFlagUpdatedAt(context: Context, sha1: String): Long {
        if (sha1.isBlank()) return 0L
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(KEY_TS_PREFIX + sha1, 0L)
    }

    fun getLastUpdatedAt(context: Context): Long {
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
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
        val nextGlobal = maxOf(prefs.getLong(KEY_GLOBAL_UPDATED_AT, 0L), timestamp)
        prefs.edit()
            .putLong(KEY_TS_PREFIX + sha1, timestamp)
            .putLong(KEY_GLOBAL_UPDATED_AT, nextGlobal)
            .commit()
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
        val nextGlobal = maxOf(prefs.getLong(KEY_GLOBAL_UPDATED_AT, 0L), timestamp)
        editor.putLong(KEY_GLOBAL_UPDATED_AT, nextGlobal)
        editor.commit()
        SyncOutboxManager.markLibraryFlagsDirty(appCtx, timestamp)
        runCatching {
            com.nightread.app.service.ProgressSyncWorker.schedulePendingSync(appCtx, delaySeconds = 3L)
        }
    }

    fun exportSyncBundle(context: Context, books: List<BookEntity>): SyncLibraryFlagsBundlePayload {
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        val now = System.currentTimeMillis()
        val initialGlobalTs = prefs.getLong(KEY_GLOBAL_UPDATED_AT, 0L)
        var maxTs = initialGlobalTs
        var seededPrefs = false

        val items = ArrayList<LibraryBookFlagSyncPayload>()
        val exportedSha1s = HashSet<String>()
        val exportedSyncKeys = HashSet<String>()

        for (book in books) {
            val recordedTs = prefs.getLong(KEY_TS_PREFIX + book.sha1, 0L)
            if (!book.isFavorite && !book.isWantToRead && recordedTs <= 0L) {
                continue
            }
            val fn = book.filePath?.let { File(it).name } ?: "${book.title}.fb2"
            val syncKey = SyncKeyHelper.getSyncKey(fn, book.sha1)
            if (syncKey.isBlank()) continue
            val effectiveTs = if (recordedTs > 0L) {
                recordedTs
            } else {
                // Pre-sync favorite/wantToRead seeded with current timestamp and persisted once
                editor.putLong(KEY_TS_PREFIX + book.sha1, now)
                seededPrefs = true
                now
            }
            if (effectiveTs > maxTs) maxTs = effectiveTs
            if (book.sha1.isNotBlank()) exportedSha1s.add(book.sha1)
            exportedSyncKeys.add(syncKey)
            items.add(
                LibraryBookFlagSyncPayload(
                    syncKey = syncKey,
                    sha1 = book.sha1,
                    title = book.title,
                    author = book.author,
                    isFavorite = book.isFavorite,
                    isWantToRead = book.isWantToRead,
                    updatedAt = effectiveTs
                )
            )
        }

        // Preserve cached remote flags for books not present on this device (e.g., before download
        // or in progress-and-notes-only mode) so uploads never wipe cloud flags for other devices.
        for (cached in readCachedRemoteFlags(appCtx)) {
            val key = cached.syncKey.ifBlank { cached.sha1 }
            if ((cached.sha1.isNotBlank() && cached.sha1 in exportedSha1s) ||
                (key.isNotBlank() && key in exportedSyncKeys)
            ) {
                continue
            }
            if (!cached.isFavorite && !cached.isWantToRead && cached.updatedAt <= 0L) continue
            if (cached.updatedAt > maxTs) maxTs = cached.updatedAt
            items.add(cached)
        }

        if (seededPrefs) {
            if (maxTs > initialGlobalTs) {
                editor.putLong(KEY_GLOBAL_UPDATED_AT, maxTs)
            }
            editor.commit()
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
        val dedupRemote = deduplicatePayloadItems(remote.items)
        saveCachedRemoteFlags(appCtx, dedupRemote, remote.lastUpdated)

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

        val booksToUpdate = ArrayList<BookEntity>()
        val editor = prefs.edit()
        val consumedSha1s = HashSet<String>()
        var localChanged = false
        var prefsModified = false
        var remoteNeedsUpload = false
        val initialGlobalTs = prefs.getLong(KEY_GLOBAL_UPDATED_AT, 0L)
        var maxGlobalTs = initialGlobalTs

        for (r in dedupRemote) {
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
                    prefsModified = true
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
                    prefsModified = true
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
        if (localChanged || prefsModified || maxGlobalTs > initialGlobalTs) {
            editor.putLong(KEY_GLOBAL_UPDATED_AT, maxGlobalTs)
            editor.commit()
        }
        return localChanged to remoteNeedsUpload
    }

    internal fun loadCachedRemoteFlags(context: Context): List<LibraryBookFlagSyncPayload> {
        return readCachedRemoteFlags(context.applicationContext ?: context)
    }

    /**
     * Applies any previously synced remote Favorite / Want-to-Read flags to a book right after
     * it is downloaded and inserted into Room or imported by LibraryScanner.
     */
    suspend fun applyCachedFlagsOnBookReady(
        context: Context,
        book: BookEntity,
        bookDao: BookDao,
        preloadedCachedItems: List<LibraryBookFlagSyncPayload>? = null
    ): BookEntity {
        val appCtx = context.applicationContext ?: context
        val cachedItems = preloadedCachedItems ?: readCachedRemoteFlags(appCtx)
        if (cachedItems.isEmpty()) return book

        val fn = book.filePath?.let { File(it).name } ?: "${book.title}.fb2"
        val syncKey = SyncKeyHelper.getSyncKey(fn, book.sha1)
        val matchedItem = cachedItems
            .filter { item ->
                (book.sha1.isNotBlank() && item.sha1 == book.sha1) ||
                    (syncKey.isNotBlank() && item.syncKey == syncKey) ||
                    (item.title.isNotBlank() && BookDeduplicator.matchReason(
                        BookEntity(sha1 = item.sha1, title = item.title, author = item.author),
                        book
                    ) != null)
            }
            .maxByOrNull { it.updatedAt } ?: return book

        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val localTs = prefs.getLong(KEY_TS_PREFIX + book.sha1, 0L)
        if (matchedItem.updatedAt <= localTs) return book

        val editor = prefs.edit()
        val initialGlobalTs = prefs.getLong(KEY_GLOBAL_UPDATED_AT, 0L)
        val hasInitialLocalTrueWithoutTs = localTs == 0L &&
            ((book.isFavorite && !matchedItem.isFavorite) || (book.isWantToRead && !matchedItem.isWantToRead))

        return if (hasInitialLocalTrueWithoutTs) {
            val nextFav = book.isFavorite || matchedItem.isFavorite
            val nextWant = book.isWantToRead || matchedItem.isWantToRead
            val nowTs = maxOf(matchedItem.updatedAt, System.currentTimeMillis())
            editor.putLong(KEY_TS_PREFIX + book.sha1, nowTs)
            editor.putLong(KEY_GLOBAL_UPDATED_AT, maxOf(initialGlobalTs, nowTs))
            editor.commit()
            if (nextFav != book.isFavorite || nextWant != book.isWantToRead) {
                val updated = book.copy(isFavorite = nextFav, isWantToRead = nextWant)
                bookDao.updateBook(updated)
                updated
            } else {
                book
            }
        } else {
            editor.putLong(KEY_TS_PREFIX + book.sha1, matchedItem.updatedAt)
            editor.putLong(KEY_GLOBAL_UPDATED_AT, maxOf(initialGlobalTs, matchedItem.updatedAt))
            editor.commit()
            if (book.isFavorite != matchedItem.isFavorite || book.isWantToRead != matchedItem.isWantToRead) {
                val updated = book.copy(
                    isFavorite = matchedItem.isFavorite,
                    isWantToRead = matchedItem.isWantToRead
                )
                bookDao.updateBook(updated)
                updated
            } else {
                book
            }
        }
    }

    private fun deduplicatePayloadItems(
        items: List<LibraryBookFlagSyncPayload>
    ): List<LibraryBookFlagSyncPayload> {
        val byKey = LinkedHashMap<String, LibraryBookFlagSyncPayload>()
        for (item in items) {
            val key = item.syncKey.ifBlank { item.sha1 }
            if (key.isBlank()) continue
            val prev = byKey[key]
            if (prev == null || item.updatedAt > prev.updatedAt) {
                byKey[key] = item
            }
        }
        return byKey.values.toList()
    }

    private fun readCachedRemoteFlags(context: Context): List<LibraryBookFlagSyncPayload> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_REMOTE_FLAGS_CACHE, null)
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val adapter = YandexDiskManager.moshi.adapter(SyncLibraryFlagsBundlePayload::class.java)
            adapter.fromJson(raw)?.items.orEmpty()
        }.getOrDefault(emptyList())
    }

    private fun saveCachedRemoteFlags(
        context: Context,
        items: List<LibraryBookFlagSyncPayload>,
        lastUpdated: Long
    ) {
        val existing = readCachedRemoteFlags(context)
        val merged = deduplicatePayloadItems(existing + items)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val adapter = YandexDiskManager.moshi.adapter(SyncLibraryFlagsBundlePayload::class.java)
        val bundle = SyncLibraryFlagsBundlePayload(
            version = 1,
            lastUpdated = maxOf(lastUpdated, prefs.getLong(KEY_GLOBAL_UPDATED_AT, 0L)),
            items = merged
        )
        prefs.edit().putString(KEY_REMOTE_FLAGS_CACHE, adapter.toJson(bundle)).commit()
    }
}
