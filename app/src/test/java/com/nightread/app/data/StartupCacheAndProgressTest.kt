package com.nightread.app.data

import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.nightread.app.ui.customlayout.ReaderChapter
import com.nightread.app.util.StartupCrashGuard
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class StartupCacheAndProgressTest {

    private lateinit var context: Context
    private val testBookIds = listOf(
        "test_safe_book_a",
        "test_safe_book_b",
        "test_safe_book_cp"
    )
    private val testSha1s = listOf(
        "hist_sha1_a",
        "hist_sha1_b",
        "conflict_sha1_1"
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        resetSafeProgressManagerSingleton()
        clearCrashPrefs()
        clearHistoryPrefs()
        ReaderDocumentCache.clear()
        cleanCacheTestEntries()
    }

    @After
    fun tearDown() = runBlocking {
        clearCrashPrefs()
        clearHistoryPrefs()
        ReaderDocumentCache.clear()
        cleanCacheTestEntries()
        val instanceField = SafeProgressManager::class.java.getDeclaredField("instance").apply {
            isAccessible = true
        }
        val existing = instanceField.get(null) as? SafeProgressManager
        if (existing != null) {
            existing.clearProgress(testBookIds)
            existing.clearLastOpenedBookId()
        }
        instanceField.set(null, null)
    }

    private fun resetSafeProgressManagerSingleton() {
        val instanceField = SafeProgressManager::class.java.getDeclaredField("instance").apply {
            isAccessible = true
        }
        instanceField.set(null, null)
    }

    private fun clearCrashPrefs() {
        context.getSharedPreferences("crash_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    private fun clearHistoryPrefs() {
        context.getSharedPreferences("position_history_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
        PositionHistoryManager.refreshPendingConflictsCount(context)
    }

    private fun cleanCacheTestEntries() {
        context.cacheDir.listFiles()?.forEach { file ->
            if (file.name.startsWith("ut_cache_") ||
                file.name.startsWith("temp_sha_ut_") ||
                file.name.startsWith("import_ut_")
            ) {
                file.deleteRecursively()
            }
        }
        val mediaRoot = File(context.cacheDir, "reader_media")
        if (mediaRoot.exists()) {
            mediaRoot.listFiles()?.forEach { dir ->
                if (dir.name.startsWith("ut_")) {
                    dir.deleteRecursively()
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // StartupCrashGuard
    // -------------------------------------------------------------------------

    @Test
    fun startupCrashGuard_detectsStartupAndDatabaseCrashesAndClearsAfterHealthyDelay() {
        assertFalse(StartupCrashGuard.shouldShowRecovery(context))

        // Crash within startup window triggers recovery screen
        StartupCrashGuard.recordLaunch(context)
        StartupCrashGuard.recordCrash(context, RuntimeException("boom during boot"))
        assertTrue(StartupCrashGuard.shouldShowRecovery(context))

        StartupCrashGuard.clearRecoveryFlag(context)
        assertFalse(StartupCrashGuard.shouldShowRecovery(context))

        // Non-SQLite crash long after launch does not trigger startup recovery
        val prefs = context.getSharedPreferences("crash_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .putLong("last_launch_time", System.currentTimeMillis() - 60_000L)
            .commit()
        StartupCrashGuard.recordCrash(context, IllegalArgumentException("late ui issue"))
        assertFalse(StartupCrashGuard.shouldShowRecovery(context))

        // SQLite / Room migration crash triggers recovery even outside startup window
        StartupCrashGuard.recordCrash(
            context,
            IllegalStateException("IllegalStateException: Migration didn't properly handle books")
        )
        assertTrue(StartupCrashGuard.shouldShowRecovery(context))

        // Healthy delay automatically resets recovery flag
        StartupCrashGuard.scheduleHealthyCheck(context)
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(9, TimeUnit.SECONDS)
        assertFalse(StartupCrashGuard.shouldShowRecovery(context))
    }

    // -------------------------------------------------------------------------
    // SafeProgressManager
    // -------------------------------------------------------------------------

    @Test
    fun safeProgressManager_persistsSyncPrefersNewerTimestampAndClears() = runBlocking {
        val manager = SafeProgressManager.getInstance(context)
        val bookA = testBookIds[0]
        val bookB = testBookIds[1]

        manager.saveProgressSync(bookA, pageIndex = 14, totalPages = 100, textOffset = 4200)
        assertEquals(bookA, manager.getLastOpenedBookId())

        val loadedA = manager.loadProgressRecord(bookA)
        assertEquals(14, loadedA.pageIndex)
        assertEquals(100, loadedA.totalPages)
        assertEquals(4200, loadedA.textOffset)
        assertEquals(14, manager.loadProgress(bookA))

        // Older cloud timestamp must NOT beat newer local timestamp
        val now = System.currentTimeMillis()
        manager.saveProgressWithTimestamp(bookB, pageIndex = 50, totalPages = 120, textOffset = 9000, timestamp = now)
        val checkpointFile = File(File(context.filesDir, "checkpoints"), "${bookB}_checkpoint.json")
        assertTrue(checkpointFile.exists())

        // Write a newer timestamp directly into SharedPreferences to verify multi-source newest selection
        val sp = context.getSharedPreferences("safe_reading_progress_prefs", Context.MODE_PRIVATE)
        sp.edit()
            .putInt("page_$bookB", 72)
            .putInt("total_$bookB", 120)
            .putInt("offset_$bookB", 15000)
            .putLong("time_$bookB", now + 30_000L)
            .commit()

        val bestB = manager.loadProgressRecord(bookB)
        assertEquals(72, bestB.pageIndex)
        assertEquals(15000, bestB.textOffset)
        assertEquals("SharedPreferences", bestB.sourceName)

        // Blank bookId returns default fallback
        val blank = manager.loadProgressRecord("  ")
        assertEquals(0, blank.pageIndex)

        // Clear removes record and lastOpenedBookId if matching
        manager.clearProgress(bookA)
        assertNull(manager.getLastOpenedBookId())
        val afterClear = manager.loadProgressRecord(bookA)
        assertEquals(0, afterClear.pageIndex)
        assertEquals("Fallback0", afterClear.sourceName)
    }

    @Test
    fun safeProgressManager_recoversFromCheckpointFileWhenPrefsMissing() = runBlocking {
        val manager = SafeProgressManager.getInstance(context)
        val bookCp = testBookIds[2]
        val checkpointsDir = File(context.filesDir, "checkpoints").apply { mkdirs() }
        val cpFile = File(checkpointsDir, "${bookCp}_checkpoint.json")
        val ts = System.currentTimeMillis() + 5_000L
        cpFile.writeText(
            """{"bookId":"$bookCp","pageIndex":33,"totalPages":88,"timestamp":$ts,"textOffset":12345}""",
            Charsets.UTF_8
        )

        val recovered = manager.loadProgressRecord(bookCp)
        assertEquals(33, recovered.pageIndex)
        assertEquals(88, recovered.totalPages)
        assertEquals(12345, recovered.textOffset)
        assertEquals("CheckpointFile", recovered.sourceName)
    }

    // -------------------------------------------------------------------------
    // PositionHistoryManager
    // -------------------------------------------------------------------------

    @Test
    fun positionHistoryManager_refreshesInPlaceDeduplicatesAndCapsRingBuffer() {
        val sha1 = testSha1s[0]
        val baseTs = 1_700_000_000_000L

        // Initial point + close point with same reason refreshes in-place
        PositionHistoryManager.recordPoint(
            context = context,
            sha1 = sha1,
            charOffset = 1000,
            page = 2,
            totalChars = 10_000,
            anchorSnippet = "Первое предложение",
            reason = "read",
            timestamp = baseTs,
            deviceName = "Pixel"
        )
        PositionHistoryManager.recordPoint(
            context = context,
            sha1 = sha1,
            charOffset = 1150,
            page = 3,
            totalChars = 10_000,
            anchorSnippet = "",
            reason = "read",
            timestamp = baseTs + 10_000L,
            deviceName = "Pixel"
        )

        val afterRefresh = PositionHistoryManager.getHistoryForBook(context, sha1)
        assertEquals(1, afterRefresh.size)
        assertEquals(1150, afterRefresh[0].charOffset)
        assertEquals("Первое предложение", afterRefresh[0].anchorSnippet)
        assertEquals(11, afterRefresh[0].progress)

        // Add 15 well-separated points -> capped at 12, newest first
        for (i in 1..15) {
            PositionHistoryManager.recordPoint(
                context = context,
                sha1 = sha1,
                charOffset = 1000 + i * 1000,
                page = i * 5,
                totalChars = 20_000,
                anchorSnippet = "Сниппет $i",
                reason = "jump_$i",
                timestamp = baseTs + i * 120_000L,
                deviceName = "Phone"
            )
        }

        val capped = PositionHistoryManager.getHistoryForBook(context, sha1)
        assertEquals(12, capped.size)
        assertTrue(capped.first().timestamp > capped.last().timestamp)

        // Merge with cloud history deduplicates near-identical entry and keeps distinct newer one
        val duplicateCloud = ProgressHistoryPoint(
            charOffset = capped.first().charOffset + 50,
            page = capped.first().page,
            progress = capped.first().progress,
            totalChars = 20_000,
            timestamp = capped.first().timestamp + 5_000L,
            anchorSnippet = "dup",
            deviceName = "Cloud",
            reason = "read"
        )
        val distinctNewestCloud = ProgressHistoryPoint(
            charOffset = 19_500,
            page = 99,
            progress = 97,
            totalChars = 20_000,
            timestamp = capped.first().timestamp + 300_000L,
            anchorSnippet = "Финал",
            deviceName = "Tablet",
            reason = "sync"
        )

        val merged = PositionHistoryManager.mergeWithCloudHistory(
            context,
            sha1,
            listOf(duplicateCloud, distinctNewestCloud)
        )
        assertEquals(12, merged.size)
        assertEquals(19_500, merged.first().charOffset)
        assertEquals("Финал", merged.first().anchorSnippet)
    }

    @Test
    fun positionHistoryManager_tracksMergesAndClearsPendingCloudConflicts() {
        val sha1 = testSha1s[2]
        assertEquals(0, PositionHistoryManager.refreshPendingConflictsCount(context))

        val olderYandex = BookProgressPayload(
            sha1 = sha1,
            page = 20,
            charOffset = 4000,
            progress = 20,
            lastReadTime = 1_700_000_010_000L,
            totalChars = 20_000,
            anchorSnippet = "Яндекс якорь",
            deviceName = "Phone",
            history = listOf(ProgressHistoryPoint(charOffset = 4000, page = 20, timestamp = 1_700_000_010_000L))
        )
        PositionHistoryManager.savePendingCloudConflict(context, sha1, "Яндекс Диск", olderYandex)
        assertEquals(1, PositionHistoryManager.pendingConflictsCountFlow.value)

        val newerKaraDav = BookProgressPayload(
            sha1 = sha1,
            page = 55,
            charOffset = 11_000,
            progress = 55,
            lastReadTime = 1_700_000_090_000L,
            totalChars = 20_000,
            anchorSnippet = "KaraDAV якорь",
            deviceName = "Tablet",
            history = listOf(ProgressHistoryPoint(charOffset = 11_000, page = 55, timestamp = 1_700_000_090_000L))
        )
        PositionHistoryManager.savePendingCloudConflict(context, sha1, "KaraDAV", newerKaraDav)

        val stored = PositionHistoryManager.getPendingCloudConflict(context, sha1)
        assertNotNull(stored)
        assertEquals("KaraDAV", stored!!.backendName)
        assertEquals(55, stored.page)
        assertEquals(1, stored.alternateOptions.size)
        assertEquals("Яндекс Диск", stored.alternateOptions[0].backendName)
        assertEquals(2, stored.history.size)

        assertEquals(1, PositionHistoryManager.getAllPendingCloudConflicts(context).size)

        PositionHistoryManager.clearPendingCloudConflict(context, sha1)
        assertNull(PositionHistoryManager.getPendingCloudConflict(context, sha1))
        assertEquals(0, PositionHistoryManager.pendingConflictsCountFlow.value)
    }

    // -------------------------------------------------------------------------
    // BookCacheCleaner
    // -------------------------------------------------------------------------

    @Test
    fun bookCacheCleaner_removesStaleTempLegacyAndOrphansWhileProtectingActiveAndFresh() {
        val now = System.currentTimeMillis()
        val threeHoursAgo = now - TimeUnit.HOURS.toMillis(3)
        val thirtyMinutesAgo = now - TimeUnit.MINUTES.toMillis(30)

        // Legacy rich suffixes -> removed unconditionally
        val legacyV1 = File(context.cacheDir, "ut_cache_1.rich.content").apply { writeText("old1") }
        val legacyV2 = File(context.cacheDir, "ut_cache_2.rich.v2.content").apply { writeText("old2") }

        // Stale temp & old .html/.content (not .rich.v3.content) -> removed
        val staleTmp = File(context.cacheDir, "ut_cache_stale.tmp").apply {
            writeText("tmp")
            setLastModified(threeHoursAgo)
        }
        val stalePrefix = File(context.cacheDir, "temp_sha_ut_old.bin").apply {
            writeText("sha")
            setLastModified(threeHoursAgo)
        }
        val staleHtml = File(context.cacheDir, "ut_cache_old.html").apply {
            writeText("<p>old</p>")
            setLastModified(threeHoursAgo)
        }
        val freshTmp = File(context.cacheDir, "import_ut_fresh.tmp").apply {
            writeText("fresh")
            setLastModified(now)
        }

        val staleRemoved = BookCacheCleaner.cleanupStaleTempAndLegacy(context)
        assertTrue("Expected at least 5 stale/legacy files removed, got $staleRemoved", staleRemoved >= 5)
        assertFalse(legacyV1.exists())
        assertFalse(legacyV2.exists())
        assertFalse(staleTmp.exists())
        assertFalse(stalePrefix.exists())
        assertFalse(staleHtml.exists())
        assertTrue(freshTmp.exists())

        // Orphaned cache files & reader_media dirs
        val activeSha = "ut_cache_active"
        val orphanSha = "ut_cache_orphan"
        val activeRich = File(context.cacheDir, "$activeSha${BookHtmlCleaner.RICH_CACHE_SUFFIX}").apply {
            writeText("active")
            setLastModified(thirtyMinutesAgo)
        }
        val defaultRich = File(context.cacheDir, "default${BookHtmlCleaner.RICH_CACHE_SUFFIX}").apply {
            writeText("default")
            setLastModified(thirtyMinutesAgo)
        }
        val orphanRich = File(context.cacheDir, "$orphanSha${BookHtmlCleaner.RICH_CACHE_SUFFIX}").apply {
            writeText("orphan")
            setLastModified(thirtyMinutesAgo)
        }
        val orphanNotes = File(context.cacheDir, "$orphanSha.notes.v2.json").apply {
            writeText("{}")
            setLastModified(thirtyMinutesAgo)
        }
        val freshOrphan = File(context.cacheDir, "ut_cache_recent${BookHtmlCleaner.RICH_CACHE_SUFFIX}").apply {
            writeText("recent")
            setLastModified(now)
        }

        val mediaRoot = File(context.cacheDir, "reader_media").apply { mkdirs() }
        val activeMedia = File(mediaRoot, activeSha).apply {
            mkdirs()
            File(this, "img.png").writeText("1")
            setLastModified(thirtyMinutesAgo)
        }
        val orphanMedia = File(mediaRoot, "ut_orphan_media").apply {
            mkdirs()
            File(this, "img.png").writeText("2")
            setLastModified(thirtyMinutesAgo)
        }

        val orphanRemoved = BookCacheCleaner.cleanupOrphanedBookCaches(context, setOf(activeSha))
        assertTrue(orphanRemoved >= 3)
        assertTrue(activeRich.exists())
        assertTrue(defaultRich.exists())
        assertTrue(freshOrphan.exists())
        assertTrue(activeMedia.exists())
        assertFalse(orphanRich.exists())
        assertFalse(orphanNotes.exists())
        assertFalse(orphanMedia.exists())

        defaultRich.delete()
    }

    // -------------------------------------------------------------------------
    // ReaderDocumentCache
    // -------------------------------------------------------------------------

    @Test
    fun readerDocumentCache_storesValidatesHashInvalidatesAndTrimsOnMemoryPressure() {
        val key = "cache_book_1"
        val raw = "Глава 1\nТекст книги для проверки LRU кэша."
        val chapters = listOf(ReaderChapter(0, "Глава 1", 0, raw.length))
        val notes = mapOf("n1" to "Примечание 1")

        ReaderDocumentCache.putRawContent(key, raw)
        ReaderDocumentCache.putBodyHtml(key, raw, "<p>Текст книги</p>")
        ReaderDocumentCache.putChapters(key, chapters)
        ReaderDocumentCache.putNotes(key, notes)

        assertEquals(raw, ReaderDocumentCache.getRawContent(key))
        assertEquals("<p>Текст книги</p>", ReaderDocumentCache.getBodyHtml(key, raw))
        assertEquals(chapters, ReaderDocumentCache.getChapters(key))
        assertEquals(notes, ReaderDocumentCache.getNotes(key))

        // Hash mismatch evicts cached bodyHtml
        assertNull(ReaderDocumentCache.getBodyHtml(key, "$raw (изменено)"))
        assertNull(ReaderDocumentCache.getBodyHtml(key, raw))

        // Invalidate drops all buckets for that key
        ReaderDocumentCache.putBodyHtml(key, raw, "<p>снова</p>")
        ReaderDocumentCache.invalidate(key)
        assertNull(ReaderDocumentCache.getRawContent(key))
        assertNull(ReaderDocumentCache.getBodyHtml(key, raw))
        assertNull(ReaderDocumentCache.getChapters(key))
        assertNull(ReaderDocumentCache.getNotes(key))

        // TRIM_MEMORY_UI_HIDDEN preserves small entries; TRIM_MEMORY_COMPLETE evicts all
        ReaderDocumentCache.putRawContent(key, raw)
        ReaderDocumentCache.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        assertEquals(raw, ReaderDocumentCache.getRawContent(key))

        @Suppress("DEPRECATION")
        ReaderDocumentCache.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertNull(ReaderDocumentCache.getRawContent(key))
    }
}
