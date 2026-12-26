package com.nightread.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class BookRecommendationEngineTest {

    private fun book(
        sha1: String,
        title: String,
        author: String? = "Автор",
        series: String? = null,
        seriesIndex: Int? = null,
        category: String = "Фантастика",
        annotation: String? = null,
        summary: String? = null,
        currentProgressChar: Int = 0,
        currentPageIndex: Int = 0,
        totalCharacters: Int = 100_000,
        lastReadTime: Long = 0L,
        isFavorite: Boolean = false,
        dateAdded: Long = 1000L,
        language: String? = "ru"
    ): BookEntity = BookEntity(
        sha1 = sha1,
        title = title,
        author = author,
        series = series,
        seriesIndex = seriesIndex,
        category = category,
        annotation = annotation,
        summary = summary,
        currentProgressChar = currentProgressChar,
        currentPageIndex = currentPageIndex,
        totalCharacters = totalCharacters,
        lastReadTime = lastReadTime,
        isFavorite = isFavorite,
        dateAdded = dateAdded,
        language = language
    )

    @Test
    fun candidateAndAbandonedChecks_distinguishUnreadReadingAndAbandoned() {
        val now = 100_000_000_000L
        val unread = book("u", "Нечитанная", currentProgressChar = 0, currentPageIndex = 0)
        val started = book("r", "Начатая", currentProgressChar = 5_000, totalCharacters = 100_000, lastReadTime = now - 1_000L)
        val abandoned = book(
            sha1 = "a",
            title = "Брошенная",
            currentProgressChar = 3_000,
            totalCharacters = 100_000,
            lastReadTime = now - TimeUnit.DAYS.toMillis(30)
        )
        val finished = book("f", "Прочитанная", currentProgressChar = 99_000, totalCharacters = 100_000)

        assertTrue(BookRecommendationEngine.isEligibleCandidate(unread))
        assertFalse(BookRecommendationEngine.isEligibleCandidate(started))
        assertFalse(BookRecommendationEngine.isEligibleCandidate(finished))

        assertTrue(BookRecommendationEngine.isAbandonedBook(abandoned, newestReadTimeMs = now, nowMs = now))
        assertFalse(BookRecommendationEngine.isAbandonedBook(started, newestReadTimeMs = now, nowMs = now))
        assertFalse(BookRecommendationEngine.isAbandonedBook(finished, newestReadTimeMs = now, nowMs = now))
    }

    @Test
    fun seriesProgressionGuard_blocksLaterVolumesAndActiveSeries() {
        val books = listOf(
            book("s1_v1", "Ведьмак 1", series = "Ведьмак", seriesIndex = 1, currentProgressChar = 99_000, totalCharacters = 100_000),
            book("s1_v2", "Ведьмак 2", series = "Ведьмак", seriesIndex = 2, currentProgressChar = 0),
            book("s2_v1", "Дюна 1", series = "Дюна", seriesIndex = 1, currentProgressChar = 0),
            book("s2_v3", "Дюна 3", series = "Дюна", seriesIndex = 3, currentProgressChar = 0),
            book("vol5", "Неизвестная сага Том 5", series = null, seriesIndex = null, currentProgressChar = 0)
        )
        val states = BookRecommendationEngine.buildSeriesLibraryStates(books)

        assertFalse(BookRecommendationEngine.isSeriesProgressionEligible(books[1], states))
        assertTrue(BookRecommendationEngine.isSeriesProgressionEligible(books[2], states))
        assertFalse(BookRecommendationEngine.isSeriesProgressionEligible(books[3], states))
        assertFalse(BookRecommendationEngine.isSeriesProgressionEligible(books[4], states))
    }

    @Test
    fun buildSnapshot_prioritizesTasteMatchingAuthorAndAnnotationAndAppliesStalePenalty() {
        val finishedAnchor = book(
            sha1 = "anchor1",
            title = "Солярис",
            author = "Станислав Лем",
            category = "Научная фантастика",
            annotation = "Космическая станция, океан разума, астронавты, научная экспедиция на орбите.",
            currentProgressChar = 99_000,
            totalCharacters = 100_000,
            lastReadTime = 5000L,
            isFavorite = true
        )
        val bestMatch = book(
            sha1 = "cand_lem",
            title = "Непобедимый",
            author = "Станислав Лем",
            category = "Научная фантастика",
            annotation = "Космическая экспедиция и планетарный океан таинственной эволюции."
        )
        val textMatch = book(
            sha1 = "cand_topic",
            title = "Орбита",
            author = "Другой Автор",
            category = "Научная фантастика",
            annotation = "Космическая станция, астронавты и научная экспедиция."
        )
        val unrelated = book(
            sha1 = "cand_cook",
            title = "Домашняя выпечка",
            author = "Кулинар Иванов",
            category = "Кулинария",
            annotation = "Рецепты пирогов, теста и варенья для духовки."
        )

        val allBooks = listOf(finishedAnchor, bestMatch, textMatch, unrelated)
        val snapshot = BookRecommendationEngine.buildSnapshot(allBooks)

        assertTrue(snapshot.drawerRecommendations.isNotEmpty())
        assertEquals("cand_lem", snapshot.drawerRecommendations.first().sha1)
        assertTrue(snapshot.matchedOrderBySha1.containsKey("cand_lem"))
        assertTrue(snapshot.matchedOrderBySha1.containsKey("cand_topic"))

        val penalizedSnapshot = BookRecommendationEngine.buildSnapshot(
            allBooks = allBooks,
            signals = RecommendationSignalStore.SignalSnapshot(
                stalePenaltyBySha1 = mapOf("cand_topic" to 2.8f)
            )
        )
        val baseIdx = snapshot.drawerRecommendations.indexOfFirst { it.sha1 == "cand_topic" }
        val penIdx = penalizedSnapshot.drawerRecommendations.indexOfFirst { it.sha1 == "cand_topic" }
        assertTrue(baseIdx >= 0)
        assertTrue(penIdx == -1 || penIdx >= baseIdx)
    }

    @Test
    fun prioritizeLibraryBooks_movesMatchedUnreadBooksUpWhileKeepingRestOrder() {
        val books = listOf(
            book("r1", "Читаемая", currentProgressChar = 5_000, totalCharacters = 100_000),
            book("u1", "Обычная книга 1", currentProgressChar = 0),
            book("m2", "Рекомендация 2", currentProgressChar = 0),
            book("u2", "Обычная книга 2", currentProgressChar = 0),
            book("m1", "Рекомендация 1", currentProgressChar = 0)
        )
        val snapshot = BookRecommendationEngine.RecommendationSnapshot(
            drawerRecommendations = listOf(books[4], books[2]),
            matchedOrderBySha1 = mapOf("m1" to 0, "m2" to 1)
        )

        val reordered = BookRecommendationEngine.prioritizeLibraryBooks(books, snapshot)
        assertEquals(listOf("m1", "m2", "r1", "u1", "u2"), reordered.map { it.sha1 })
    }

    @Test
    fun findMissingNextSeriesTargetsAndTopPreferredAuthors_returnExpectedEntities() {
        val finishedVol1 = book(
            sha1 = "w1",
            title = "Ведьмак 1",
            author = "Анджей Сапковский",
            series = "Ведьмак",
            seriesIndex = 1,
            currentProgressChar = 99_500,
            totalCharacters = 100_000,
            isFavorite = true
        )
        val readingVol2 = book(
            sha1 = "w2",
            title = "Ведьмак 2",
            author = "Анджей Сапковский",
            series = "Ведьмак",
            seriesIndex = 2,
            currentProgressChar = 85_000,
            totalCharacters = 100_000
        )

        val targets = BookRecommendationEngine.findMissingNextSeriesTargets(listOf(finishedVol1, readingVol2))
        assertEquals(1, targets.size)
        assertEquals("Ведьмак", targets.first().seriesName)
        assertEquals(3, targets.first().nextSeriesIndex)
        assertEquals("Анджей Сапковский", targets.first().authorHint)

        val topAuthors = BookRecommendationEngine.topPreferredAuthors(listOf(finishedVol1, readingVol2))
        assertEquals(listOf("Анджей Сапковский"), topAuthors)
    }
}
