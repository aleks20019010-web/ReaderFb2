package com.nightread.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.nightread.app.service.Fb2CoverExtractor
import com.nightread.app.service.Fb2Parser
import com.nightread.app.service.NewCoverExtractor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class ReliabilityAndStressTest {

    private lateinit var context: Context
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(context.cacheDir, "reliability_stress_${System.nanoTime()}").apply { mkdirs() }
        SyncOutboxManager.clearAll(context)
        ReaderDocumentCache.clear()
        context.getSharedPreferences("library_flags_sync_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
        context.getSharedPreferences("position_history_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
        context.getSharedPreferences("bookmark_sync_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @After
    fun tearDown() {
        SyncOutboxManager.clearAll(context)
        ReaderDocumentCache.clear()
        tempDir.deleteRecursively()
    }

    private fun createSamplePngBytes(width: Int = 180, height: Int = 260): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (y in 0 until height step 10) {
            for (x in 0 until width step 10) {
                bitmap.setPixel(x, y, Color.rgb((x * 3) % 255, (y * 5) % 255, (x + y) % 255))
            }
        }
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        bitmap.recycle()
        val raw = out.toByteArray()
        return if (raw.size > 220) raw else raw + ByteArray(256)
    }

    // -------------------------------------------------------------------------
    // 1. Concurrent Outbox Writes & Partial Failure Durability
    // -------------------------------------------------------------------------

    @Test
    fun syncOutboxManager_handlesConcurrentMultiThreadedEditsWithoutLostUpdates() {
        val threadCount = 8
        val booksPerThread = 6
        val executor = Executors.newFixedThreadPool(threadCount)
        val startLatch = CountDownLatch(1)
        val doneLatch = CountDownLatch(threadCount)
        val errors = AtomicInteger(0)

        for (t in 0 until threadCount) {
            executor.submit {
                try {
                    startLatch.await()
                    for (b in 0 until booksPerThread) {
                        val sha = "conc_t${t}_b${b}"
                        // Enqueue older then newer (and out of order) for same book
                        SyncOutboxManager.enqueueProgress(context, sha, charOffset = 100 + b, timestamp = 1_000L + b)
                        SyncOutboxManager.enqueueProgress(context, sha, charOffset = 900 + b, timestamp = 5_000L + b)
                        SyncOutboxManager.enqueueProgress(context, sha, charOffset = 200 + b, timestamp = 2_000L + b)
                    }
                    // Contend on a shared hot book across all threads
                    SyncOutboxManager.enqueueProgress(
                        context,
                        sha1 = "shared_hot_book",
                        charOffset = 1000 + t * 100,
                        timestamp = 10_000L + t * 100L
                    )
                    SyncOutboxManager.markNotesDirty(context, timestamp = 20_000L + t, bookId = "meta_t$t")
                    SyncOutboxManager.recordAttemptFailure(context, "conc_t${t}_b0", "transient_$t")
                    SyncOutboxManager.getOutboxSummary(context)
                } catch (_: Throwable) {
                    errors.incrementAndGet()
                } finally {
                    doneLatch.countDown()
                }
            }
        }

        startLatch.countDown()
        assertTrue("Concurrent outbox workers timed out", doneLatch.await(15, TimeUnit.SECONDS))
        executor.shutdownNow()

        assertEquals("No thread should throw during concurrent outbox access", 0, errors.get())
        val entries = SyncOutboxManager.getPendingProgressEntries(context).associateBy { it.sha1 }
        // All 48 distinct books + 1 shared hot book must survive
        assertEquals(threadCount * booksPerThread + 1, entries.size)
        for (t in 0 until threadCount) {
            for (b in 0 until booksPerThread) {
                val e = entries["conc_t${t}_b${b}"]
                assertNotNull(e)
                assertEquals(900 + b, e!!.charOffset)
                assertEquals(5_000L + b, e.timestamp)
            }
            assertEquals(1, entries["conc_t${t}_b0"]!!.attempts)
        }
        val shared = entries["shared_hot_book"]!!
        val expectedMaxTs = 10_000L + (threadCount - 1) * 100L
        assertEquals(expectedMaxTs, shared.timestamp)
        assertTrue(SyncOutboxManager.isNotesDirty(context))
        assertEquals(threadCount, SyncOutboxManager.getDirtyMetaBookIds(context).size)
    }

    @Test
    fun syncOutboxManager_partialUploadFailureRetainsFailedBookAndProtectsNewerEdit() {
        SyncOutboxManager.enqueueProgress(context, "book_a", charOffset = 300, timestamp = 1_000L)
        SyncOutboxManager.enqueueProgress(context, "book_b", charOffset = 700, timestamp = 1_200L)

        // Newer edit for book_a happens on device before stale upload ACK arrives
        SyncOutboxManager.enqueueProgress(context, "book_a", charOffset = 550, timestamp = 2_000L)
        SyncOutboxManager.markProgressUploaded(context, "book_a", charOffset = 300, timestamp = 1_000L)
        // Book B upload fails transiently
        SyncOutboxManager.recordAttemptFailure(context, "book_b", "HTTP 503")

        val remaining = SyncOutboxManager.getPendingProgressEntries(context).associateBy { it.sha1 }
        assertEquals(2, remaining.size)
        assertEquals(550, remaining["book_a"]!!.charOffset)
        assertEquals(2_000L, remaining["book_a"]!!.timestamp)
        assertEquals(700, remaining["book_b"]!!.charOffset)
        assertEquals(1, remaining["book_b"]!!.attempts)
        assertEquals("HTTP 503", remaining["book_b"]!!.lastError)

        // Matching ACK clears only book_a; book_b stays safely queued
        SyncOutboxManager.markProgressUploaded(context, "book_a", charOffset = 550, timestamp = 2_000L)
        val afterAck = SyncOutboxManager.getPendingProgressEntries(context)
        assertEquals(1, afterAck.size)
        assertEquals("book_b", afterAck.first().sha1)
    }

    // -------------------------------------------------------------------------
    // 2. Two-Device Sync Conflict Resolution (No Data Loss)
    // -------------------------------------------------------------------------

    @Test
    fun twoDeviceConflict_bookmarksRespectTombstonesAndNewerRecreation() {
        val k1 = BookmarkSyncManager.buildSyncKey("book_sha", 100, "цитата 1")
        val k2 = BookmarkSyncManager.buildSyncKey("book_sha", 250, "цитата 2")
        val k3 = BookmarkSyncManager.buildSyncKey("book_sha", 400, "цитата 3")

        // Device A deletes k2 (tombstone), keeps k1
        BookmarkSyncManager.markDeletedKey(context, k2)
        val deleted = BookmarkSyncManager.getDeletedKeys(context)
        assertTrue(k2 in deleted)
        assertFalse(k1 in deleted)
        assertFalse(k3 in deleted)

        // Device A later recreates k2 explicitly -> tombstone must be cleared
        BookmarkSyncManager.unmarkDeletedKey(context, k2)
        assertFalse(k2 in BookmarkSyncManager.getDeletedKeys(context))
    }

    @Test
    fun twoDeviceConflict_libraryFlagsLwwPreservesIndependentChanges(): Unit = runBlocking {
        val db = AppDatabase.getDatabase(context)
        val dao = db.bookDao()
        val b1 = BookEntity(sha1 = "flags_b1", title = "Книга один", author = "Автор А", isFavorite = true, isWantToRead = false)
        val b2 = BookEntity(sha1 = "flags_b2", title = "Книга два", author = "Автор Б", isFavorite = false, isWantToRead = false)
        dao.deleteBookBySha1(b1.sha1)
        dao.deleteBookBySha1(b2.sha1)
        dao.insertBook(b1)
        dao.insertBook(b2)

        try {
            // Device A updated b1 locally at ts=5000 (favorite = true)
            LibraryFlagsSyncStore.recordFlagChange(context, b1.sha1, timestamp = 5_000L)
            // Device B updated b1 earlier at ts=2000 (favorite = false) and b2 later at ts=6000 (wantToRead = true)
            val sk1 = SyncKeyHelper.getSyncKey("${b1.title}.fb2", b1.sha1)
            val sk2 = SyncKeyHelper.getSyncKey("${b2.title}.fb2", b2.sha1)
            val remote = SyncLibraryFlagsBundlePayload(
                version = 1,
                lastUpdated = 6_000L,
                items = listOf(
                    LibraryBookFlagSyncPayload(
                        syncKey = sk1,
                        sha1 = b1.sha1,
                        title = b1.title,
                        author = b1.author,
                        isFavorite = false,
                        isWantToRead = false,
                        updatedAt = 2_000L
                    ),
                    LibraryBookFlagSyncPayload(
                        syncKey = sk2,
                        sha1 = b2.sha1,
                        title = b2.title,
                        author = b2.author,
                        isFavorite = false,
                        isWantToRead = true,
                        updatedAt = 6_000L
                    )
                )
            )

            val (localChanged, remoteNeedsUpload) = LibraryFlagsSyncStore.mergeRemoteBundle(context, remote, dao)
            assertTrue("Remote newer change on b2 should update local DB", localChanged)
            assertTrue("Local newer change on b1 should be flagged for upload", remoteNeedsUpload)

            val mergedB1 = dao.getBookBySha1(b1.sha1)!!
            val mergedB2 = dao.getBookBySha1(b2.sha1)!!
            assertTrue("Newer local favorite on b1 must not be lost", mergedB1.isFavorite)
            assertTrue("Newer remote wantToRead on b2 must be applied", mergedB2.isWantToRead)
        } finally {
            dao.deleteBookBySha1(b1.sha1)
            dao.deleteBookBySha1(b2.sha1)
        }
    }

    @Test
    fun twoDeviceConflict_positionHistoryMergesAndPreservesPendingCloudConflict() {
        val sha = "conflict_sha_2dev"
        PositionHistoryManager.recordPoint(
            context = context,
            sha1 = sha,
            charOffset = 1_500,
            page = 10,
            totalChars = 10_000,
            anchorSnippet = "локальная позиция",
            reason = "read"
        )
        val cloudPoints = listOf(
            ProgressHistoryPoint(
                charOffset = 4_200,
                page = 28,
                progress = 42,
                totalChars = 10_000,
                timestamp = System.currentTimeMillis() + 5_000L,
                anchorSnippet = "облачная позиция",
                deviceName = "Tablet"
            )
        )
        val merged = PositionHistoryManager.mergeWithCloudHistory(context, sha, cloudPoints)
        assertTrue(merged.any { it.charOffset == 1_500 })
        assertTrue(merged.any { it.charOffset == 4_200 })

        PositionHistoryManager.savePendingCloudConflict(
            context = context,
            sha1 = sha,
            backendName = "KaraDAV",
            payload = BookProgressPayload(
                sha1 = sha,
                page = 28,
                charOffset = 4_200,
                progress = 42,
                lastReadTime = System.currentTimeMillis() + 5_000L,
                totalChars = 10_000,
                anchorSnippet = "облачная позиция",
                deviceName = "Tablet"
            ),
            alternateOptions = listOf(
                PositionHistoryManager.PendingCloudConflictOption(
                    backendName = "Yandex",
                    charOffset = 3_100,
                    page = 20,
                    progress = 31,
                    totalChars = 10_000,
                    lastReadTime = System.currentTimeMillis() + 2_000L,
                    anchorSnippet = "третья позиция",
                    deviceName = "Phone"
                )
            )
        )
        val conflict = PositionHistoryManager.getPendingCloudConflict(context, sha)
        assertNotNull(conflict)
        assertEquals(4_200, conflict!!.charOffset)
        assertTrue("Alternate conflict option must be preserved", conflict.alternateOptions.any { it.charOffset == 3_100 })
    }

    // -------------------------------------------------------------------------
    // 3. Hard anchorSnippet Duplicate-Fragment Cases
    // -------------------------------------------------------------------------

    @Test
    fun anchorSnippet_resolvesExactPositionAmongManyRepeatedFragmentsAndEdgeCases() {
        val line = "Он сказал: «Пойдём дальше по тёмному коридору»."
        val occurrences = mutableListOf<Int>()
        val sb = StringBuilder()
        repeat(12) { idx ->
            sb.append("Абзац номер $idx. ")
            if (idx % 2 == 0) {
                occurrences.add(sb.length)
                sb.append("<p>").append(line.replace("Пойдём", "Пойдем")).append("</p> ")
            } else {
                occurrences.add(sb.length)
                sb.append(line).append(" ")
            }
        }
        val mainText = sb.toString()

        // Every single one of the 12 occurrences must resolve to itself when expectedOffset is near it
        for (target in occurrences) {
            val resolved = ReadingPositionAnchorHelper.resolveOffsetWithAnchor(
                mainText = mainText,
                expectedOffset = target + 8,
                totalChars = mainText.length,
                anchorSnippet = "Он сказал: «Пойдём дальше по тёмному коридору»"
            )
            val distToTarget = kotlin.math.abs(resolved - target)
            assertTrue("Expected match near $target but got $resolved (dist=$distToTarget)", distToTarget <= 5)
        }

        // Non-matching anchor falls back safely without negative or out-of-bounds offset
        val fallback = ReadingPositionAnchorHelper.resolveOffsetWithAnchor(
            mainText = mainText,
            expectedOffset = 200,
            totalChars = mainText.length,
            anchorSnippet = "Абсолютно отсутствующий фрагмент"
        )
        assertEquals(200, fallback)

        // Truncated snippet still resolves cleanly to the nearest matching repetition
        val targetMid = occurrences[3]
        val truncatedResolved = ReadingPositionAnchorHelper.resolveOffsetWithAnchor(
            mainText = mainText,
            expectedOffset = targetMid + 4,
            totalChars = mainText.length,
            anchorSnippet = "Пойдем дальше по темному"
        )
        val distMid = kotlin.math.abs(truncatedResolved - targetMid)
        assertTrue("Truncated snippet should land near $targetMid, got $truncatedResolved", distMid <= 30)
    }

    // -------------------------------------------------------------------------
    // 4. Large Books & Memory Guardrails
    // -------------------------------------------------------------------------

    @Test
    fun largeBooks_preloaderSkipsOversizedFileAndCoverExtractorStreamsLargeFb2() {
        // Sparse 31 MB file exceeds BookPreloader's 30 MB guard without consuming heap
        val hugeFile = File(tempDir, "huge_31mb.fb2")
        RandomAccessFile(hugeFile, "rw").use { raf ->
            raf.setLength(31L * 1024L * 1024L)
        }
        val hugeSha = "huge_skip_sha"
        BookPreloader.preload(context, hugeSha, hugeFile.absolutePath)
        Thread.sleep(200L)
        assertFalse(
            "BookPreloader must skip files over 30 MB",
            File(context.cacheDir, "$hugeSha${BookHtmlCleaner.RICH_CACHE_SUFFIX}").exists()
        )

        // ~4 MB FB2 with many non-image <binary> blocks + 1 valid cover
        val pngBytes = createSamplePngBytes()
        val pngB64 = Base64.encodeToString(pngBytes, Base64.NO_WRAP)
        val noiseBlock = "A".repeat(120_000)
        val largeFb2 = File(tempDir, "large_binaries.fb2")
        largeFb2.bufferedWriter(Charsets.UTF_8).use { w ->
            w.write("""<?xml version="1.0" encoding="utf-8"?><FictionBook xmlns:l="http://www.w3.org/1999/xlink">""")
            w.write("""<description><title-info><book-title>Large Bin</book-title><coverpage><image l:href="#real_cover.png"/></coverpage></title-info></description>""")
            w.write("<body><section><p>Text</p></section></body>")
            repeat(30) { idx ->
                w.write("""<binary id="font_$idx.ttf" content-type="application/x-font-ttf">$noiseBlock</binary>""")
            }
            w.write("""<binary id="real_cover.png" content-type="image/png">$pngB64</binary>""")
            w.write("</FictionBook>")
        }

        val extracted = Fb2CoverExtractor.extractFromFile(largeFb2, "large_bin_cov", context)
        assertNotNull("Streaming extractor should find cover inside large FB2", extracted)
        assertTrue(File(extracted!!).exists())
        File(extracted).delete()

        val stripped = NewCoverExtractor.stripBinarySections(
            "<p>Start</p>" + (0 until 30).joinToString("") { """<binary id="b$it">${"X".repeat(2000)}</binary>""" } + "<p>End</p>"
        )
        assertEquals("<p>Start</p><p>End</p>", stripped)
    }

    @Test
    fun largeBooks_parserAndAnchorSearchHandleLargeDocumentWithoutOom() {
        val largeTextFile = File(tempDir, "big_novel.fb2")
        largeTextFile.bufferedWriter(Charsets.UTF_8).use { w ->
            w.write("""<?xml version="1.0" encoding="utf-8"?><FictionBook><description><title-info><book-title>Большая книга</book-title></title-info></description><body><section>""")
            repeat(4_000) { idx ->
                w.write("<p>Глава и строка номер $idx: старый корабль медленно плыл сквозь густой ночной туман к берегу.</p>\n")
            }
            w.write("</section></body></FictionBook>")
        }
        val parsed = Fb2Parser.parseFullFb2(largeTextFile, "Большая книга")
        assertTrue("Parsed large book should be non-empty", parsed.content.length > 300_000)

        val targetOffset = parsed.content.indexOf("номер 3500:")
        assertTrue(targetOffset > 0)
        val snippet = ReadingPositionAnchorHelper.extractSnippet(parsed.content, targetOffset, maxLength = 60)
        assertTrue(snippet.length <= 60)
        val resolved = ReadingPositionAnchorHelper.resolveOffsetWithAnchor(
            mainText = parsed.content,
            expectedOffset = targetOffset + 12,
            totalChars = parsed.content.length,
            anchorSnippet = snippet
        )
        assertTrue(kotlin.math.abs(resolved - targetOffset) <= 40)
    }

    // -------------------------------------------------------------------------
    // 5. Process-Death Outbox Persistence Simulation
    // -------------------------------------------------------------------------

    @Test
    fun processDeathSimulation_outboxAndDirtyFlagsSurviveInMemoryReset() {
        SyncOutboxManager.enqueueProgress(context, "persist_a", charOffset = 1_234, timestamp = 11_000L)
        SyncOutboxManager.enqueueProgress(context, "persist_b", charOffset = 5_678, timestamp = 12_000L)
        SyncOutboxManager.markNotesDirty(context, timestamp = 13_000L, bookId = "persist_a")
        SyncOutboxManager.markBookmarksDirty(context, timestamp = 14_000L, bookSha1 = "persist_b")
        SyncOutboxManager.markProfileDirty(context, timestamp = 15_000L)

        // Simulate fresh process memory state by resetting in-memory _pendingCountFlow
        val flowField = SyncOutboxManager::class.java.getDeclaredField("_pendingCountFlow")
        flowField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = flowField.get(SyncOutboxManager) as MutableStateFlow<Int>
        flow.value = 0

        // After "restart", disk-backed state committed via commit() must fully recover
        val recoveredCount = SyncOutboxManager.refreshPendingCount(context)
        assertEquals(5, recoveredCount)
        assertTrue(SyncOutboxManager.hasPending(context))
        val summary = SyncOutboxManager.getOutboxSummary(context)
        assertEquals(2, summary.progressEntries.size)
        assertEquals(1_234, summary.progressEntries.first { it.sha1 == "persist_a" }.charOffset)
        assertEquals(5_678, summary.progressEntries.first { it.sha1 == "persist_b" }.charOffset)
        assertTrue(summary.notesDirty)
        assertTrue(summary.bookmarksDirty)
        assertTrue(summary.profileDirty)
        assertTrue(summary.dirtyMetaBookIds.containsAll(listOf("persist_a", "persist_b")))
    }
}
