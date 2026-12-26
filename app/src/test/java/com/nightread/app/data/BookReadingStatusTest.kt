package com.nightread.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BookReadingStatusTest {

    private fun book(
        sha1: String = "sha1_default",
        title: String = "Тестовая книга",
        author: String? = "Лев Толстой",
        currentProgressChar: Int = 0,
        currentPageIndex: Int = 0,
        totalCharacters: Int = 1000,
        lastReadTime: Long = 0L,
        filePath: String? = "/books/book.fb2"
    ): BookEntity = BookEntity(
        sha1 = sha1,
        title = title,
        author = author,
        currentProgressChar = currentProgressChar,
        currentPageIndex = currentPageIndex,
        totalCharacters = totalCharacters,
        lastReadTime = lastReadTime,
        filePath = filePath
    )

    private fun payload(
        sha1: String = "sha1_default",
        page: Int = 0,
        charOffset: Int = 0,
        progress: Int = 0,
        lastReadTime: Long = 1000L,
        totalChars: Int = 1000,
        title: String? = "Тестовая книга",
        author: String? = "Лев Толстой"
    ): BookProgressPayload = BookProgressPayload(
        sha1 = sha1,
        page = page,
        charOffset = charOffset,
        progress = progress,
        lastReadTime = lastReadTime,
        totalChars = totalChars,
        title = title,
        author = author
    )

    @Test
    fun readingCategoriesAndDisplayPercent_respect98PercentFinishedThreshold() {
        val unread = book(currentProgressChar = 0, currentPageIndex = 0)
        assertEquals(BookReadingStatus.ReadingCategory.UNREAD, BookReadingStatus.getCategory(unread))
        assertEquals(0, BookReadingStatus.displayProgressPercent(unread))
        assertEquals(0f, BookReadingStatus.progressFraction(unread), 0.0001f)

        val startedEarly = book(currentProgressChar = 2, currentPageIndex = 1, totalCharacters = 10_000)
        assertEquals(BookReadingStatus.ReadingCategory.READING, BookReadingStatus.getCategory(startedEarly))
        assertEquals(1, BookReadingStatus.displayProgressPercent(startedEarly))
        assertTrue(BookReadingStatus.progressFraction(startedEarly) in 0.01f..0.02f)

        val almostDone = book(currentProgressChar = 979, totalCharacters = 1000)
        assertFalse(BookReadingStatus.isFinished(almostDone))
        assertTrue(BookReadingStatus.isReading(almostDone))
        assertEquals(97, BookReadingStatus.displayProgressPercent(almostDone))

        val finished = book(currentProgressChar = 980, totalCharacters = 1000)
        assertTrue(BookReadingStatus.isFinished(finished))
        assertFalse(BookReadingStatus.isReading(finished))
        assertEquals(BookReadingStatus.ReadingCategory.FINISHED, BookReadingStatus.getCategory(finished))
        assertEquals(100, BookReadingStatus.displayProgressPercent(finished))
        assertEquals(1f, BookReadingStatus.progressFraction(finished), 0.0001f)
    }

    @Test
    fun computeEffectiveCharOffset_handlesLastPageThresholdAndZeroOffsetFallback() {
        assertEquals(1000, BookReadingStatus.computeEffectiveCharOffset(910, pageIndex = 9, totalPages = 10, totalChars = 1000))
        assertEquals(990, BookReadingStatus.computeEffectiveCharOffset(940, pageIndex = 97, totalPages = 99, totalChars = 1000))
        assertEquals(400, BookReadingStatus.computeEffectiveCharOffset(0, pageIndex = 4, totalPages = 10, totalChars = 1000))
        assertEquals(250, BookReadingStatus.computeEffectiveCharOffset(250, pageIndex = 2, totalPages = 10, totalChars = 1000))
    }

    @Test
    fun shouldUploadLocalProgress_blocksUnreadAndOlderLocalState() {
        val unread = book(currentProgressChar = 0, currentPageIndex = 0, lastReadTime = 9999L)
        assertFalse(BookReadingStatus.shouldUploadLocalProgress(unread, null))

        val local = book(currentProgressChar = 400, lastReadTime = 2000L)
        assertTrue(BookReadingStatus.shouldUploadLocalProgress(local, null))
        assertTrue(BookReadingStatus.shouldUploadLocalProgress(local, payload(charOffset = 0, page = 0, progress = 0, lastReadTime = 9000L)))
        assertTrue(BookReadingStatus.shouldUploadLocalProgress(local, payload(charOffset = 300, progress = 30, lastReadTime = 1500L)))
        assertFalse(BookReadingStatus.shouldUploadLocalProgress(local, payload(charOffset = 500, progress = 50, lastReadTime = 2500L)))
        assertTrue(BookReadingStatus.shouldUploadLocalProgress(book(currentProgressChar = 985, lastReadTime = 2000L), payload(charOffset = 950, progress = 95, lastReadTime = 2000L)))
    }

    @Test
    fun buildCloudPayload_stripsUnknownAuthorAndMarksFinishedAt100() {
        val finishedBook = book(
            author = "Неизвестный автор",
            currentProgressChar = 981,
            currentPageIndex = 45,
            totalCharacters = 1000,
            lastReadTime = 123456L
        )
        val built = BookReadingStatus.buildCloudPayload(
            book = finishedBook,
            syncKey = "sync_key_1",
            anchorSnippet = "Финальная сцена романа",
            deviceId = "dev1",
            deviceName = "Pixel"
        )
        assertEquals("sync_key_1", built.sha1)
        assertEquals(100, built.progress)
        assertNull(built.author)
        assertEquals(123456L, built.lastReadTime)
        assertEquals("Финальная сцена романа", built.anchorSnippet)
    }

    @Test
    fun resolveIncomingCloudProgress_blocksBackwardRegressionAndAppliesForwardProgress() {
        val localActive = book(currentProgressChar = 600, totalCharacters = 1000, lastReadTime = 1000L)
        val backwardCloud = payload(charOffset = 200, progress = 20, lastReadTime = 2000L, totalChars = 1000)

        assertTrue(BookReadingStatus.isBackwardRegression(localActive, backwardCloud))
        assertNull(BookReadingStatus.resolveIncomingCloudProgress(localActive, backwardCloud))

        val forwardCloud = payload(charOffset = 850, page = 40, progress = 85, lastReadTime = 2000L, totalChars = 1000)
        val resolved = BookReadingStatus.resolveIncomingCloudProgress(localActive, forwardCloud)
        assertNotNull(resolved)
        assertEquals(850, resolved?.charOffset)
        assertEquals(40, resolved?.pageIndex)
        assertEquals(2000L, resolved?.lastReadTime)

        val unreadLocal = book(currentProgressChar = 0, currentPageIndex = 0, totalCharacters = 0, lastReadTime = 9999L)
        val cloudFinished = payload(charOffset = 985, page = 99, progress = 99, lastReadTime = 5000L, totalChars = 1000)
        val resolvedFinished = BookReadingStatus.resolveIncomingCloudProgress(unreadLocal, cloudFinished)
        assertNotNull(resolvedFinished)
        assertEquals(1000, resolvedFinished?.totalChars)
        assertTrue((resolvedFinished?.charOffset ?: 0) >= 985)
    }

    @Test
    fun divergenceAndBehindDetection_detectLargeGaps() {
        val local = book(currentProgressChar = 100, totalCharacters = 1000)
        val farCloud = payload(charOffset = 450, progress = 45, totalChars = 1000)
        val nearCloud = payload(charOffset = 150, progress = 15, totalChars = 1000)

        assertTrue(BookReadingStatus.isLocalFarBehindCloud(local, farCloud))
        assertTrue(BookReadingStatus.isMeaningfulDivergence(local, farCloud))
        assertFalse(BookReadingStatus.isLocalFarBehindCloud(local, nearCloud))
        assertFalse(BookReadingStatus.isMeaningfulDivergence(local, nearCloud))
    }

    @Test
    fun cloudProgressIndex_matchesBySyncKeySha1AndTitleAuthor() {
        val local = book(sha1 = "local_sha1", title = "Дюна", author = "Фрэнк Герберт", filePath = "/books/dune.epub")
        val bySyncKeyPayload = payload(sha1 = "dune.epub", charOffset = 300)
        val byTitlePayload = payload(sha1 = "other_sha1", title = "Дюна", author = "Герберт Фрэнк", charOffset = 400)

        val indexByKey = BookReadingStatus.CloudProgressIndex(mapOf("dune.epub" to bySyncKeyPayload))
        assertEquals(bySyncKeyPayload, indexByKey.findMatch(local, "dune.epub"))

        val indexByTitle = BookReadingStatus.CloudProgressIndex(mapOf("other_key" to byTitlePayload))
        assertEquals(byTitlePayload, indexByTitle.findMatch(local, "missing_sync_key"))
    }
}
