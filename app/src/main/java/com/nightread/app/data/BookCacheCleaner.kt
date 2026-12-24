package com.nightread.app.data

import android.content.Context
import android.util.Log
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

object BookCacheCleaner {
    private const val TAG = "BookCacheCleaner"
    private const val STALE_TEMP_AGE_MS = 2L * 60L * 60L * 1000L
    private const val ORPHAN_GRACE_AGE_MS = 15L * 60L * 1000L
    private val SAFE_ID_REGEX = Regex("[^a-zA-Z0-9._-]")
    private val isCleaning = AtomicBoolean(false)

    private val STALE_TEMP_PREFIXES = arrayOf(
        "temp_sha_",
        "temp_down_",
        "temp_stat_",
        "inner_book_",
        "cover_zip_",
        "preload_epub_",
        "read_epub_",
        "import_",
        "cloud_prefetch_",
        "cover_b64_"
    )

    fun cleanupStaleTempAndLegacy(context: Context): Int {
        val cacheDir = context.applicationContext.cacheDir
        if (!cacheDir.exists() || !cacheDir.isDirectory) return 0

        val now = System.currentTimeMillis()
        val tempCutoffMs = now - STALE_TEMP_AGE_MS
        var removed = 0

        val files = cacheDir.listFiles() ?: return 0
        for (file in files) {
            if (!file.isFile) continue
            val name = file.name
            val isLegacyRich = BookHtmlCleaner.LEGACY_CACHE_SUFFIXES.any { name.endsWith(it) }
            val isLegacyContentOrHtml = (name.endsWith(".html") ||
                (name.endsWith(".content") && !name.endsWith(BookHtmlCleaner.RICH_CACHE_SUFFIX))) &&
                file.lastModified() < tempCutoffMs
            val isStaleTemp = (name.endsWith(".tmp") || STALE_TEMP_PREFIXES.any { name.startsWith(it) }) &&
                file.lastModified() < tempCutoffMs

            if (isLegacyRich || isLegacyContentOrHtml || isStaleTemp) {
                if (runCatching { file.delete() }.getOrDefault(false)) {
                    removed++
                }
            }
        }
        if (removed > 0) {
            Log.d(TAG, "Cleaned $removed stale temp/legacy cache files")
        }
        return removed
    }

    fun cleanupOrphanedBookCaches(context: Context, activeSha1s: Set<String>): Int {
        if (!isCleaning.compareAndSet(false, true)) return 0
        try {
            val appCtx = context.applicationContext
            var removed = cleanupStaleTempAndLegacy(appCtx)

            val cacheDir = appCtx.cacheDir
            if (!cacheDir.exists() || !cacheDir.isDirectory) return removed

            val activeSafeIds = HashSet<String>(activeSha1s.size * 2)
            for (sha1 in activeSha1s) {
                if (sha1.isNotBlank()) {
                    activeSafeIds.add(sha1)
                    activeSafeIds.add(sha1.replace(SAFE_ID_REGEX, "_"))
                }
            }

            val orphanCutoffMs = System.currentTimeMillis() - ORPHAN_GRACE_AGE_MS
            val files = cacheDir.listFiles()
            if (files != null) {
                for (file in files) {
                    if (!file.isFile) continue
                    val name = file.name
                    val bookId = when {
                        name.endsWith(BookHtmlCleaner.RICH_CACHE_SUFFIX) ->
                            name.removeSuffix(BookHtmlCleaner.RICH_CACHE_SUFFIX)
                        name.endsWith(".notes.v2.json") ->
                            name.removeSuffix(".notes.v2.json")
                        else -> null
                    } ?: continue

                    if (bookId.isNotBlank() &&
                        bookId != "default" &&
                        bookId !in activeSafeIds &&
                        file.lastModified() < orphanCutoffMs
                    ) {
                        if (runCatching { file.delete() }.getOrDefault(false)) {
                            removed++
                        }
                    }
                }
            }

            val mediaRoot = File(cacheDir, "reader_media")
            if (mediaRoot.exists() && mediaRoot.isDirectory) {
                mediaRoot.listFiles()?.forEach { dir ->
                    val dirName = dir.name
                    if (dir.isDirectory &&
                        dirName.isNotBlank() &&
                        dirName != "default" &&
                        dirName !in activeSafeIds &&
                        dir.lastModified() < orphanCutoffMs
                    ) {
                        if (runCatching { dir.deleteRecursively() }.getOrDefault(false)) {
                            removed++
                        }
                    }
                }
            }

            if (removed > 0) {
                Log.d(TAG, "Orphaned reader cache cleanup removed $removed entries")
            }
            return removed
        } catch (e: Throwable) {
            Log.w(TAG, "Orphaned cache cleanup failed", e)
            return 0
        } finally {
            isCleaning.set(false)
        }
    }
}
