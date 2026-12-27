package com.nightread.app.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/**
 * Tracks per-book timestamps and cover override states so edited book metadata
 * (title, author, series, seriesIndex, language, annotation), custom/cleared covers,
 * and custom shelves (tags) sync across devices via LWW without modifying source book files
 * or changing their SHA-1 identifiers.
 */
object BookMetadataSyncStore {
    private const val TAG = "BookMetadataSyncStore"
    private const val PREFS_NAME = "book_metadata_sync_prefs"
    private const val KEY_META_TS_PREFIX = "meta_ts_"
    private const val KEY_TAGS_TS_PREFIX = "tags_ts_"
    private const val KEY_COVER_STATE_PREFIX = "cover_state_"
    private const val KEY_COVER_HASH_PREFIX = "cover_hash_"
    private const val KEY_GLOBAL_UPDATED_AT = "meta_global_updated_at"
    private const val KEY_REMOTE_OVERRIDES_CACHE = "remote_overrides_cache"
    private const val KEY_UPLOADED_COVERS_PREFIX = "uploaded_covers_"

    const val COVER_STATE_DEFAULT = "default"
    const val COVER_STATE_CUSTOM = "custom"
    const val COVER_STATE_CLEARED = "cleared"

    enum class CoverAction {
        UNCHANGED,
        CUSTOM,
        CLEARED
    }

    data class NeededCoverDownload(
        val bookSha1: String,
        val coverHash: String
    )

    data class MergeResult(
        val localChanged: Boolean,
        val remoteNeedsUpload: Boolean,
        val neededCoverDownloads: List<NeededCoverDownload> = emptyList()
    )

    fun getLastUpdatedAt(context: Context): Long {
        val prefs = (context.applicationContext ?: context)
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(KEY_GLOBAL_UPDATED_AT, 0L)
    }

    fun getBookMetaUpdatedAt(context: Context, sha1: String): Long {
        if (sha1.isBlank()) return 0L
        val prefs = (context.applicationContext ?: context)
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(KEY_META_TS_PREFIX + sha1, 0L)
    }

    fun getBookTagsUpdatedAt(context: Context, sha1: String): Long {
        if (sha1.isBlank()) return 0L
        val prefs = (context.applicationContext ?: context)
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(KEY_TAGS_TS_PREFIX + sha1, 0L)
    }

    fun getCoverState(context: Context, sha1: String): String {
        if (sha1.isBlank()) return COVER_STATE_DEFAULT
        val prefs = (context.applicationContext ?: context)
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_COVER_STATE_PREFIX + sha1, COVER_STATE_DEFAULT) ?: COVER_STATE_DEFAULT
    }

    fun getCoverHash(context: Context, sha1: String): String? {
        if (sha1.isBlank()) return null
        val prefs = (context.applicationContext ?: context)
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_COVER_HASH_PREFIX + sha1, null)?.takeIf { it.isNotBlank() }
    }

    fun isCoverExplicitlyCleared(context: Context, sha1: String): Boolean {
        return getCoverState(context, sha1) == COVER_STATE_CLEARED
    }

    fun resetMetaTimestampForCoverRetry(context: Context, sha1: String) {
        if (sha1.isBlank()) return
        val prefs = (context.applicationContext ?: context)
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().remove(KEY_META_TS_PREFIX + sha1).commit()
    }

    fun isCustomCoverPath(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        return File(path).name.contains("_custom_")
    }

    fun computeCoverSha1(file: File): String? {
        if (!file.exists() || !file.isFile || file.length() <= 0L) return null
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-1")
            val buffer = ByteArray(16 * 1024)
            FileInputStream(file).use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }.getOrNull()
    }

    fun findLocalCustomCover(context: Context, sha1: String, coverHash: String): File? {
        if (sha1.isBlank() || coverHash.isBlank()) return null
        val appCtx = context.applicationContext ?: context
        val coversDir = File(appCtx.filesDir, "covers")
        if (!coversDir.exists()) return null
        val direct = File(coversDir, "${sha1}_custom_${coverHash.take(8)}.jpg")
        if (direct.exists() && direct.isFile && direct.length() > 0L) {
            return direct
        }
        val candidates = coversDir.listFiles()?.filter {
            it.isFile && it.length() > 0L && it.name.startsWith("${sha1}_custom_")
        }.orEmpty()
        for (candidate in candidates) {
            if (computeCoverSha1(candidate) == coverHash) {
                return candidate
            }
        }
        return null
    }

    fun deleteCoverFilesForSha1(context: Context, sha1: String, currentCoverPath: String? = null) {
        if (sha1.isBlank()) return
        val appCtx = context.applicationContext ?: context
        val coversDir = File(appCtx.filesDir, "covers")
        if (coversDir.exists()) {
            coversDir.listFiles()?.forEach { file ->
                if (file.name.startsWith("${sha1}_custom_") || file.name == "$sha1.jpg") {
                    runCatching { file.delete() }
                }
            }
        }
        if (!currentCoverPath.isNullOrBlank()) {
            val f = File(currentCoverPath)
            if (f.exists() && f.parentFile?.absolutePath == coversDir.absolutePath) {
                runCatching { f.delete() }
            }
        }
    }

    fun recordMetadataEdit(
        context: Context,
        book: BookEntity,
        coverAction: CoverAction = CoverAction.UNCHANGED,
        timestamp: Long = System.currentTimeMillis()
    ) {
        if (book.sha1.isBlank()) return
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val prevGlobal = prefs.getLong(KEY_GLOBAL_UPDATED_AT, 0L)
        val effectiveTs = maxOf(timestamp, prefs.getLong(KEY_META_TS_PREFIX + book.sha1, 0L) + 1L)
        val editor = prefs.edit()
            .putLong(KEY_META_TS_PREFIX + book.sha1, effectiveTs)
            .putLong(KEY_GLOBAL_UPDATED_AT, maxOf(prevGlobal, effectiveTs))

        when (coverAction) {
            CoverAction.CUSTOM -> {
                val coverFile = book.coverPath?.let { File(it) }
                val hash = if (coverFile != null) computeCoverSha1(coverFile) else null
                if (!hash.isNullOrBlank()) {
                    editor.putString(KEY_COVER_STATE_PREFIX + book.sha1, COVER_STATE_CUSTOM)
                    editor.putString(KEY_COVER_HASH_PREFIX + book.sha1, hash)
                }
            }
            CoverAction.CLEARED -> {
                editor.putString(KEY_COVER_STATE_PREFIX + book.sha1, COVER_STATE_CLEARED)
                editor.remove(KEY_COVER_HASH_PREFIX + book.sha1)
            }
            CoverAction.UNCHANGED -> {
                val existingState = prefs.getString(KEY_COVER_STATE_PREFIX + book.sha1, null)
                if (existingState == null && isCustomCoverPath(book.coverPath)) {
                    val hash = book.coverPath?.let { computeCoverSha1(File(it)) }
                    if (!hash.isNullOrBlank()) {
                        editor.putString(KEY_COVER_STATE_PREFIX + book.sha1, COVER_STATE_CUSTOM)
                        editor.putString(KEY_COVER_HASH_PREFIX + book.sha1, hash)
                    }
                }
            }
        }

        editor.commit()
        SyncOutboxManager.markBookMetadataDirty(appCtx, effectiveTs)
        runCatching {
            com.nightread.app.service.ProgressSyncWorker.schedulePendingSync(appCtx, delaySeconds = 3L)
        }
    }

    fun recordTagsChange(
        context: Context,
        sha1: String,
        timestamp: Long = System.currentTimeMillis()
    ) {
        if (sha1.isBlank()) return
        recordBatchTagsChanges(context, listOf(sha1), timestamp)
    }

    fun recordBatchTagsChanges(
        context: Context,
        sha1s: Collection<String>,
        timestamp: Long = System.currentTimeMillis()
    ) {
        if (sha1s.isEmpty()) return
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        var maxTs = prefs.getLong(KEY_GLOBAL_UPDATED_AT, 0L)
        var anyRecorded = false
        for (sha1 in sha1s) {
            if (sha1.isBlank()) continue
            val prev = prefs.getLong(KEY_TAGS_TS_PREFIX + sha1, 0L)
            val effectiveTs = maxOf(timestamp, prev + 1L)
            editor.putLong(KEY_TAGS_TS_PREFIX + sha1, effectiveTs)
            if (effectiveTs > maxTs) maxTs = effectiveTs
            anyRecorded = true
        }
        if (!anyRecorded) return
        editor.putLong(KEY_GLOBAL_UPDATED_AT, maxTs)
        editor.commit()
        SyncOutboxManager.markBookMetadataDirty(appCtx, maxTs)
        runCatching {
            com.nightread.app.service.ProgressSyncWorker.schedulePendingSync(appCtx, delaySeconds = 3L)
        }
    }

    fun getUploadedCoverHashes(context: Context, backendName: String): Set<String> {
        val prefs = (context.applicationContext ?: context)
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getStringSet(KEY_UPLOADED_COVERS_PREFIX + backendName, emptySet())?.toSet() ?: emptySet()
    }

    fun markCoverUploaded(context: Context, backendName: String, coverHash: String) {
        if (backendName.isBlank() || coverHash.isBlank()) return
        val prefs = (context.applicationContext ?: context)
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val current = prefs.getStringSet(KEY_UPLOADED_COVERS_PREFIX + backendName, emptySet())?.toMutableSet()
            ?: mutableSetOf()
        if (current.add(coverHash)) {
            prefs.edit().putStringSet(KEY_UPLOADED_COVERS_PREFIX + backendName, current).commit()
        }
    }

    fun collectCoversToUpload(
        context: Context,
        books: List<BookEntity>,
        backendName: String
    ): List<Pair<String, File>> {
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val uploaded = getUploadedCoverHashes(appCtx, backendName)
        val result = ArrayList<Pair<String, File>>()
        val seenHashes = HashSet<String>()

        for (book in books) {
            if (book.sha1.isBlank() || book.coverPath.isNullOrBlank()) continue
            val state = prefs.getString(KEY_COVER_STATE_PREFIX + book.sha1, COVER_STATE_DEFAULT)
            val isCustom = state == COVER_STATE_CUSTOM || isCustomCoverPath(book.coverPath)
            if (!isCustom) continue

            val coverFile = File(book.coverPath)
            if (!coverFile.exists() || !coverFile.isFile || coverFile.length() <= 0L) continue

            var hash = prefs.getString(KEY_COVER_HASH_PREFIX + book.sha1, null)
            if (hash.isNullOrBlank()) {
                hash = computeCoverSha1(coverFile)
                if (!hash.isNullOrBlank()) {
                    prefs.edit()
                        .putString(KEY_COVER_STATE_PREFIX + book.sha1, COVER_STATE_CUSTOM)
                        .putString(KEY_COVER_HASH_PREFIX + book.sha1, hash)
                        .commit()
                }
            }
            if (hash.isNullOrBlank()) continue
            if (hash !in uploaded && seenHashes.add(hash)) {
                result.add(hash to coverFile)
            }
        }
        return result
    }

    fun hasPendingLocalCustomCoverDownload(context: Context, books: List<BookEntity>): Boolean {
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        for (book in books) {
            if (book.sha1.isBlank()) continue
            val state = prefs.getString(KEY_COVER_STATE_PREFIX + book.sha1, COVER_STATE_DEFAULT)
            if (state != COVER_STATE_CUSTOM) continue
            val hash = prefs.getString(KEY_COVER_HASH_PREFIX + book.sha1, null)?.takeIf { it.isNotBlank() } ?: continue
            if (findLocalCustomCover(appCtx, book.sha1, hash) == null) {
                return true
            }
        }
        return false
    }

    fun exportSyncBundle(context: Context, books: List<BookEntity>): SyncBookMetadataBundlePayload {
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        var maxTs = prefs.getLong(KEY_GLOBAL_UPDATED_AT, 0L)
        val editor = prefs.edit()
        var seededPrefs = false

        val items = ArrayList<BookMetadataOverrideSyncPayload>()
        val exportedSyncKeys = HashSet<String>(books.size)
        val exportedSha1s = HashSet<String>(books.size)

        for (book in books) {
            if (book.sha1.isBlank()) continue
            val fn = book.filePath?.let { File(it).name } ?: "${book.title}.fb2"
            val syncKey = SyncKeyHelper.getSyncKey(fn, book.sha1)
            if (syncKey.isBlank()) continue

            var metaTs = prefs.getLong(KEY_META_TS_PREFIX + book.sha1, 0L)
            var tagsTs = prefs.getLong(KEY_TAGS_TS_PREFIX + book.sha1, 0L)
            var coverState = prefs.getString(KEY_COVER_STATE_PREFIX + book.sha1, COVER_STATE_DEFAULT)
                ?: COVER_STATE_DEFAULT
            var coverHash = prefs.getString(KEY_COVER_HASH_PREFIX + book.sha1, null)?.takeIf { it.isNotBlank() }

            if (coverState == COVER_STATE_DEFAULT && isCustomCoverPath(book.coverPath)) {
                val computed = book.coverPath?.let { computeCoverSha1(File(it)) }
                if (!computed.isNullOrBlank()) {
                    coverState = COVER_STATE_CUSTOM
                    coverHash = computed
                    if (metaTs <= 0L) metaTs = now
                    editor.putString(KEY_COVER_STATE_PREFIX + book.sha1, COVER_STATE_CUSTOM)
                        .putString(KEY_COVER_HASH_PREFIX + book.sha1, computed)
                        .putLong(KEY_META_TS_PREFIX + book.sha1, metaTs)
                    seededPrefs = true
                }
            }
            if (coverState == COVER_STATE_CUSTOM && coverHash.isNullOrBlank() && !book.coverPath.isNullOrBlank()) {
                val computed = computeCoverSha1(File(book.coverPath))
                if (!computed.isNullOrBlank()) {
                    coverHash = computed
                    editor.putString(KEY_COVER_HASH_PREFIX + book.sha1, computed)
                    seededPrefs = true
                }
            }

            val normalizedTags = BookShelvesHelper.formatShelves(BookShelvesHelper.parseShelves(book.tags))
            if (!normalizedTags.isNullOrBlank() && tagsTs <= 0L) {
                tagsTs = now
                editor.putLong(KEY_TAGS_TS_PREFIX + book.sha1, tagsTs)
                seededPrefs = true
            }

            if (metaTs <= 0L && tagsTs <= 0L) continue

            if (metaTs > maxTs) maxTs = metaTs
            if (tagsTs > maxTs) maxTs = tagsTs

            exportedSyncKeys.add(syncKey)
            exportedSha1s.add(book.sha1)

            items.add(
                BookMetadataOverrideSyncPayload(
                    syncKey = syncKey,
                    sha1 = book.sha1,
                    matchTitle = book.title,
                    matchAuthor = book.author,
                    title = if (metaTs > 0L) book.title else null,
                    author = if (metaTs > 0L) book.author else null,
                    series = if (metaTs > 0L) book.series else null,
                    seriesIndex = if (metaTs > 0L && !book.series.isNullOrBlank()) book.seriesIndex else null,
                    language = if (metaTs > 0L) book.language else null,
                    annotation = if (metaTs > 0L) book.annotation else null,
                    coverState = if (metaTs > 0L) coverState else COVER_STATE_DEFAULT,
                    coverHash = if (metaTs > 0L && coverState == COVER_STATE_CUSTOM) coverHash else null,
                    metaUpdatedAt = metaTs,
                    tags = normalizedTags,
                    tagsUpdatedAt = tagsTs
                )
            )
        }

        // Preserve remote overrides for books not present on this device (e.g. progressAndNotesOnly
        // or before a newly added cloud book is downloaded).
        for (cached in readCachedRemoteOverrides(appCtx)) {
            val k = cached.syncKey.ifBlank { cached.sha1 }
            if ((cached.sha1.isNotBlank() && cached.sha1 in exportedSha1s) ||
                (k.isNotBlank() && k in exportedSyncKeys)
            ) {
                continue
            }
            if (cached.metaUpdatedAt <= 0L && cached.tagsUpdatedAt <= 0L) continue
            if (cached.metaUpdatedAt > maxTs) maxTs = cached.metaUpdatedAt
            if (cached.tagsUpdatedAt > maxTs) maxTs = cached.tagsUpdatedAt
            items.add(cached)
        }

        if (seededPrefs) {
            if (maxTs > prefs.getLong(KEY_GLOBAL_UPDATED_AT, 0L)) {
                editor.putLong(KEY_GLOBAL_UPDATED_AT, maxTs)
            }
            editor.commit()
        }

        return SyncBookMetadataBundlePayload(
            version = 1,
            lastUpdated = maxTs,
            items = items
        )
    }

    suspend fun mergeRemoteBundle(
        context: Context,
        remote: SyncBookMetadataBundlePayload,
        bookDao: BookDao
    ): MergeResult {
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val dedupRemote = deduplicatePayloadItems(remote.items)
        saveCachedRemoteOverrides(appCtx, dedupRemote, remote.lastUpdated)

        val localBooks = runCatching { bookDao.getAllBooksSync() }.getOrDefault(emptyList())
        if (localBooks.isEmpty()) {
            return MergeResult(
                localChanged = false,
                remoteNeedsUpload = false,
                neededCoverDownloads = emptyList()
            )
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
        val neededCoverDownloads = ArrayList<NeededCoverDownload>()
        var localChanged = false
        var remoteNeedsUpload = false
        var maxGlobalTs = prefs.getLong(KEY_GLOBAL_UPDATED_AT, 0L)
        var prefsDirty = false

        for (r in dedupRemote) {
            val matchTitle = r.matchTitle.ifBlank { r.title.orEmpty() }
            val matchAuthor = r.matchAuthor ?: r.author
            val matched = bySha1[r.sha1]
                ?: bySyncKey[r.syncKey]
                ?: if (matchTitle.isNotBlank()) {
                    dedupIndex.findDuplicate(
                        BookEntity(sha1 = r.sha1, title = matchTitle, author = matchAuthor)
                    )?.existing
                } else {
                    null
                }

            if (matched == null) continue
            consumedSha1s.add(matched.sha1)

            val applied = applyOverrideToBook(
                appCtx = appCtx,
                prefs = prefs,
                editor = editor,
                matched = matched,
                remoteItem = r
            )
            if (applied.updatedBook != null) {
                booksToUpdate.add(applied.updatedBook)
                localChanged = true
            }
            if (applied.remoteNeedsUpload) {
                remoteNeedsUpload = true
            }
            if (applied.neededCoverDownload != null) {
                neededCoverDownloads.add(applied.neededCoverDownload)
            }
            if (applied.maxTs > maxGlobalTs) {
                maxGlobalTs = applied.maxTs
            }
            if (applied.prefsModified) {
                prefsDirty = true
            }
        }

        // Check any local edited/shelved books missing from remote
        for (book in localBooks) {
            if (book.sha1 in consumedSha1s) continue
            val localMetaTs = prefs.getLong(KEY_META_TS_PREFIX + book.sha1, 0L)
            val localTagsTs = prefs.getLong(KEY_TAGS_TS_PREFIX + book.sha1, 0L)
            if (localMetaTs > 0L || localTagsTs > 0L || !book.tags.isNullOrBlank() || isCustomCoverPath(book.coverPath)) {
                remoteNeedsUpload = true
                break
            }
        }

        if (booksToUpdate.isNotEmpty()) {
            booksToUpdate.chunked(200).forEach { chunk ->
                bookDao.updateBooks(chunk)
            }
            booksToUpdate.forEach { ReaderDocumentCache.invalidate(it.sha1) }
        }
        if (prefsDirty || maxGlobalTs > prefs.getLong(KEY_GLOBAL_UPDATED_AT, 0L)) {
            editor.putLong(KEY_GLOBAL_UPDATED_AT, maxGlobalTs)
            editor.commit()
        }

        return MergeResult(
            localChanged = localChanged,
            remoteNeedsUpload = remoteNeedsUpload,
            neededCoverDownloads = neededCoverDownloads
        )
    }

    internal fun loadCachedRemoteOverrides(context: Context): List<BookMetadataOverrideSyncPayload> {
        return readCachedRemoteOverrides(context.applicationContext ?: context)
    }

    /**
     * Applies any previously synced remote metadata/cover/shelf override to a book right after
     * it is downloaded and inserted into Room (e.g., when a new book arrives from cloud during
     * Stage 5 of SyncOrchestrator or is imported by LibraryScanner).
     */
    suspend fun applyCachedOverrideOnBookReady(
        context: Context,
        book: BookEntity,
        backend: SyncBackend?,
        profileFolder: String?,
        bookDao: BookDao,
        preloadedCachedItems: List<BookMetadataOverrideSyncPayload>? = null
    ): BookEntity {
        val appCtx = context.applicationContext ?: context
        val cachedItems = preloadedCachedItems ?: readCachedRemoteOverrides(appCtx)
        if (cachedItems.isEmpty()) return book

        val fn = book.filePath?.let { File(it).name } ?: "${book.title}.fb2"
        val syncKey = SyncKeyHelper.getSyncKey(fn, book.sha1)
        val matchedItem = cachedItems.firstOrNull { item ->
            (book.sha1.isNotBlank() && item.sha1 == book.sha1) ||
                (syncKey.isNotBlank() && item.syncKey == syncKey) ||
                run {
                    val mTitle = item.matchTitle.ifBlank { item.title.orEmpty() }
                    mTitle.isNotBlank() && BookDeduplicator.matchReason(
                        BookEntity(sha1 = item.sha1, title = mTitle, author = item.matchAuthor ?: item.author),
                        book
                    ) != null
                }
        } ?: return book

        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        val applied = applyOverrideToBook(
            appCtx = appCtx,
            prefs = prefs,
            editor = editor,
            matched = book,
            remoteItem = matchedItem
        )
        var current = applied.updatedBook ?: book
        if (applied.maxTs > prefs.getLong(KEY_GLOBAL_UPDATED_AT, 0L)) {
            editor.putLong(KEY_GLOBAL_UPDATED_AT, applied.maxTs)
        }
        if (applied.prefsModified) {
            editor.commit()
        }

        val coverNeed = applied.neededCoverDownload
        if (coverNeed != null && backend != null && !profileFolder.isNullOrBlank()) {
            val downloadedFile = downloadCustomCoverAsset(
                context = appCtx,
                backend = backend,
                profileFolder = profileFolder,
                bookSha1 = coverNeed.bookSha1,
                coverHash = coverNeed.coverHash
            )
            if (downloadedFile != null) {
                current = current.copy(coverPath = downloadedFile.absolutePath)
                bookDao.updateBook(current)
                ReaderDocumentCache.invalidate(current.sha1)
                return current
            } else {
                // Allow retry on future sync if downloading the custom cover asset failed now.
                resetMetaTimestampForCoverRetry(appCtx, current.sha1)
            }
        } else if (coverNeed != null) {
            // Applied without a sync backend (e.g. LibraryScanner): keep cover downloadable on next sync.
            resetMetaTimestampForCoverRetry(appCtx, current.sha1)
        }

        if (applied.updatedBook != null) {
            bookDao.updateBook(current)
            ReaderDocumentCache.invalidate(current.sha1)
        }
        return current
    }

    suspend fun downloadCustomCoverAsset(
        context: Context,
        backend: SyncBackend,
        profileFolder: String,
        bookSha1: String,
        coverHash: String
    ): File? {
        if (bookSha1.isBlank() || coverHash.isBlank()) return null
        val appCtx = context.applicationContext ?: context
        findLocalCustomCover(appCtx, bookSha1, coverHash)?.let { existing ->
            markCoverUploaded(appCtx, backend.displayName, coverHash)
            return existing
        }

        val remoteCoverPath = backend.normalizePath("$profileFolder/covers/$coverHash.jpg")
        val tempFile = File(appCtx.cacheDir, "temp_cover_${bookSha1.take(8)}_${coverHash.take(8)}_${System.currentTimeMillis()}.jpg")
        return try {
            val ok = backend.downloadFile(appCtx, remoteCoverPath, tempFile)
            if (!ok || !tempFile.exists() || tempFile.length() <= 0L) {
                return null
            }
            val coversDir = File(appCtx.filesDir, "covers")
            if (!coversDir.exists()) coversDir.mkdirs()
            deleteCoverFilesForSha1(appCtx, bookSha1)
            val targetFile = File(coversDir, "${bookSha1}_custom_${coverHash.take(8)}.jpg")
            tempFile.copyTo(targetFile, overwrite = true)
            markCoverUploaded(appCtx, backend.displayName, coverHash)
            targetFile
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "[${backend.displayName}] Failed downloading custom cover $coverHash for $bookSha1: ${e.message}")
            null
        } finally {
            runCatching { if (tempFile.exists()) tempFile.delete() }
        }
    }

    private data class SingleApplyResult(
        val updatedBook: BookEntity?,
        val remoteNeedsUpload: Boolean,
        val neededCoverDownload: NeededCoverDownload?,
        val maxTs: Long,
        val prefsModified: Boolean
    )

    private fun applyOverrideToBook(
        appCtx: Context,
        prefs: android.content.SharedPreferences,
        editor: android.content.SharedPreferences.Editor,
        matched: BookEntity,
        remoteItem: BookMetadataOverrideSyncPayload
    ): SingleApplyResult {
        val localMetaTs = prefs.getLong(KEY_META_TS_PREFIX + matched.sha1, 0L)
        val localTagsTs = prefs.getLong(KEY_TAGS_TS_PREFIX + matched.sha1, 0L)

        var working = matched
        var changed = false
        var remoteNeedsUpload = false
        var neededCover: NeededCoverDownload? = null
        var maxTs = 0L
        var prefsModified = false

        // 1. Metadata + Cover LWW
        if (remoteItem.metaUpdatedAt > localMetaTs && remoteItem.metaUpdatedAt > 0L) {
            val nextTitle = remoteItem.title?.takeIf { it.isNotBlank() } ?: working.title
            val nextAuthor = remoteItem.author ?: working.author
            val nextSeries = remoteItem.series?.takeIf { it.isNotBlank() }
            val nextSeriesIndex = if (nextSeries != null) remoteItem.seriesIndex?.takeIf { it > 0 } else null
            val nextLanguage = remoteItem.language?.takeIf { it.isNotBlank() } ?: working.language
            val nextAnnotation = remoteItem.annotation?.takeIf { it.isNotBlank() }

            var nextCoverPath = working.coverPath
            when (remoteItem.coverState) {
                COVER_STATE_CLEARED -> {
                    if (working.coverPath != null) {
                        deleteCoverFilesForSha1(appCtx, working.sha1, working.coverPath)
                        nextCoverPath = null
                    }
                    editor.putString(KEY_COVER_STATE_PREFIX + working.sha1, COVER_STATE_CLEARED)
                    editor.remove(KEY_COVER_HASH_PREFIX + working.sha1)
                    prefsModified = true
                }
                COVER_STATE_CUSTOM -> {
                    val hash = remoteItem.coverHash?.takeIf { it.isNotBlank() }
                    if (hash != null) {
                        val existingCustom = findLocalCustomCover(appCtx, working.sha1, hash)
                        if (existingCustom != null) {
                            nextCoverPath = existingCustom.absolutePath
                        } else {
                            neededCover = NeededCoverDownload(working.sha1, hash)
                        }
                        editor.putString(KEY_COVER_STATE_PREFIX + working.sha1, COVER_STATE_CUSTOM)
                        editor.putString(KEY_COVER_HASH_PREFIX + working.sha1, hash)
                        prefsModified = true
                    }
                }
                else -> {
                    editor.putString(KEY_COVER_STATE_PREFIX + working.sha1, COVER_STATE_DEFAULT)
                    editor.remove(KEY_COVER_HASH_PREFIX + working.sha1)
                    prefsModified = true
                }
            }

            if (nextTitle != working.title ||
                nextAuthor != working.author ||
                nextSeries != working.series ||
                nextSeriesIndex != working.seriesIndex ||
                nextLanguage != working.language ||
                nextAnnotation != working.annotation ||
                nextCoverPath != working.coverPath
            ) {
                working = working.copy(
                    title = nextTitle,
                    author = nextAuthor,
                    series = nextSeries,
                    seriesIndex = nextSeriesIndex,
                    language = nextLanguage,
                    annotation = nextAnnotation,
                    coverPath = nextCoverPath
                )
                changed = true
            }
            editor.putLong(KEY_META_TS_PREFIX + working.sha1, remoteItem.metaUpdatedAt)
            prefsModified = true
            if (remoteItem.metaUpdatedAt > maxTs) maxTs = remoteItem.metaUpdatedAt
        } else if (localMetaTs > remoteItem.metaUpdatedAt) {
            remoteNeedsUpload = true
        } else if (remoteItem.metaUpdatedAt > 0L && remoteItem.coverState == COVER_STATE_CUSTOM) {
            val hash = remoteItem.coverHash?.takeIf { it.isNotBlank() }
            if (hash != null && findLocalCustomCover(appCtx, working.sha1, hash) == null) {
                neededCover = NeededCoverDownload(working.sha1, hash)
            }
        }

        // 2. Shelves / Tags LWW (with first-sync safety union)
        val normalizedRemoteTags = BookShelvesHelper.formatShelves(BookShelvesHelper.parseShelves(remoteItem.tags))
        val normalizedLocalTags = BookShelvesHelper.formatShelves(BookShelvesHelper.parseShelves(working.tags))
        if (remoteItem.tagsUpdatedAt > localTagsTs && remoteItem.tagsUpdatedAt > 0L) {
            if (localTagsTs == 0L && !normalizedLocalTags.isNullOrBlank()) {
                val mergedTags = BookShelvesHelper.formatShelves(
                    BookShelvesHelper.parseShelves(normalizedLocalTags) +
                        BookShelvesHelper.parseShelves(normalizedRemoteTags)
                )
                if (mergedTags != working.tags) {
                    working = working.copy(tags = mergedTags)
                    changed = true
                }
                val resolvedTs = if (mergedTags != normalizedRemoteTags) {
                    remoteNeedsUpload = true
                    maxOf(remoteItem.tagsUpdatedAt, System.currentTimeMillis())
                } else {
                    remoteItem.tagsUpdatedAt
                }
                editor.putLong(KEY_TAGS_TS_PREFIX + working.sha1, resolvedTs)
                prefsModified = true
                if (resolvedTs > maxTs) maxTs = resolvedTs
            } else {
                if (normalizedRemoteTags != working.tags) {
                    working = working.copy(tags = normalizedRemoteTags)
                    changed = true
                }
                editor.putLong(KEY_TAGS_TS_PREFIX + working.sha1, remoteItem.tagsUpdatedAt)
                prefsModified = true
                if (remoteItem.tagsUpdatedAt > maxTs) maxTs = remoteItem.tagsUpdatedAt
            }
        } else if (localTagsTs > remoteItem.tagsUpdatedAt ||
            (!normalizedLocalTags.isNullOrBlank() && remoteItem.tagsUpdatedAt == 0L)
        ) {
            remoteNeedsUpload = true
        }

        return SingleApplyResult(
            updatedBook = if (changed) working else null,
            remoteNeedsUpload = remoteNeedsUpload,
            neededCoverDownload = neededCover,
            maxTs = maxTs,
            prefsModified = prefsModified
        )
    }

    private fun deduplicatePayloadItems(
        items: List<BookMetadataOverrideSyncPayload>
    ): List<BookMetadataOverrideSyncPayload> {
        val byKey = LinkedHashMap<String, BookMetadataOverrideSyncPayload>()
        for (item in items) {
            val key = item.syncKey.ifBlank { item.sha1 }
            if (key.isBlank()) continue
            val prev = byKey[key]
            if (prev == null) {
                byKey[key] = item
            } else {
                val useNewMeta = item.metaUpdatedAt > prev.metaUpdatedAt
                val useNewTags = item.tagsUpdatedAt > prev.tagsUpdatedAt
                byKey[key] = BookMetadataOverrideSyncPayload(
                    syncKey = prev.syncKey.ifBlank { item.syncKey },
                    sha1 = item.sha1.ifBlank { prev.sha1 },
                    matchTitle = if (useNewMeta && !item.matchTitle.isBlank()) item.matchTitle else prev.matchTitle.ifBlank { item.matchTitle },
                    matchAuthor = if (useNewMeta && !item.matchAuthor.isNullOrBlank()) item.matchAuthor else prev.matchAuthor ?: item.matchAuthor,
                    title = if (useNewMeta) item.title else prev.title,
                    author = if (useNewMeta) item.author else prev.author,
                    series = if (useNewMeta) item.series else prev.series,
                    seriesIndex = if (useNewMeta) item.seriesIndex else prev.seriesIndex,
                    language = if (useNewMeta) item.language else prev.language,
                    annotation = if (useNewMeta) item.annotation else prev.annotation,
                    coverState = if (useNewMeta) item.coverState else prev.coverState,
                    coverHash = if (useNewMeta) item.coverHash else prev.coverHash,
                    metaUpdatedAt = maxOf(prev.metaUpdatedAt, item.metaUpdatedAt),
                    tags = if (useNewTags) item.tags else prev.tags,
                    tagsUpdatedAt = maxOf(prev.tagsUpdatedAt, item.tagsUpdatedAt)
                )
            }
        }
        return byKey.values.toList()
    }

    private fun readCachedRemoteOverrides(context: Context): List<BookMetadataOverrideSyncPayload> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_REMOTE_OVERRIDES_CACHE, null)
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val adapter = YandexDiskManager.moshi.adapter(SyncBookMetadataBundlePayload::class.java)
            adapter.fromJson(raw)?.items.orEmpty()
        }.getOrDefault(emptyList())
    }

    private fun saveCachedRemoteOverrides(
        context: Context,
        items: List<BookMetadataOverrideSyncPayload>,
        lastUpdated: Long
    ) {
        val existing = readCachedRemoteOverrides(context)
        val merged = deduplicatePayloadItems(existing + items)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val adapter = YandexDiskManager.moshi.adapter(SyncBookMetadataBundlePayload::class.java)
        val bundle = SyncBookMetadataBundlePayload(
            version = 1,
            lastUpdated = maxOf(lastUpdated, prefs.getLong(KEY_GLOBAL_UPDATED_AT, 0L)),
            items = merged
        )
        prefs.edit().putString(KEY_REMOTE_OVERRIDES_CACHE, adapter.toJson(bundle)).commit()
    }
}
