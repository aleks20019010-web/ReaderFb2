package com.nightread.app.data

import java.io.File
import kotlin.math.roundToInt

/**
 * Единый источник истины для разбивки книг на «Не начатые», «Читаю» и «Прочитано» (98–100%),
 * а также для корректной двусторонней синхронизации прогресса чтения с Яндекс Диском.
 */
object BookReadingStatus {
    const val FINISHED_THRESHOLD_PERCENT = 98f
    const val CONFLICT_THRESHOLD_PERCENT = 10f

    enum class ReadingCategory {
        UNREAD,
        READING,
        FINISHED
    }

    data class ResolvedProgress(
        val charOffset: Int,
        val pageIndex: Int,
        val totalChars: Int,
        val lastReadTime: Long
    )

    fun progressPercentFloat(book: BookEntity): Float {
        if (book.totalCharacters > 0 && book.currentProgressChar > 0) {
            return (book.currentProgressChar.toFloat() * 100f / book.totalCharacters.toFloat())
                .coerceIn(0f, 100f)
        }
        return 0f
    }

    fun isFinished(book: BookEntity): Boolean {
        return book.totalCharacters > 0 && progressPercentFloat(book) >= FINISHED_THRESHOLD_PERCENT
    }

    fun hasStartedReading(book: BookEntity): Boolean {
        return book.currentProgressChar > 0 || book.currentPageIndex > 0
    }

    fun isReading(book: BookEntity): Boolean {
        return !isFinished(book) && hasStartedReading(book)
    }

    fun getCategory(book: BookEntity): ReadingCategory {
        return when {
            isFinished(book) -> ReadingCategory.FINISHED
            isReading(book) -> ReadingCategory.READING
            else -> ReadingCategory.UNREAD
        }
    }

    /**
     * Процент чтения для отображения в UI (98–100% -> 100%, начатая книга на первых страницах -> минимум 1%).
     */
    fun displayProgressPercent(book: BookEntity): Int {
        val pct = progressPercentFloat(book)
        if (pct >= FINISHED_THRESHOLD_PERCENT) return 100
        val intPct = pct.toInt().coerceIn(0, 99)
        if (intPct == 0 && hasStartedReading(book)) return 1
        return intPct
    }

    /**
     * Доля прогресса [0f..1f] для индикаторов прогресса в библиотеке.
     */
    fun progressFraction(book: BookEntity): Float {
        if (isFinished(book)) return 1f
        if (book.totalCharacters > 0 && book.currentProgressChar > 0) {
            return (book.currentProgressChar.toFloat() / book.totalCharacters.toFloat())
                .coerceIn(0.01f, 0.99f)
        }
        if (book.currentPageIndex > 0) return 0.01f
        return 0f
    }

    /**
     * Вычисляет корректный charOffset при сохранении позиции в читалке:
     * - На последней странице книги фиксирует 100% (totalChars), чтобы книга гарантированно
     *   переходила в «Прочитано» даже если верхний абзац последней страницы начинается на 94–97%.
     * - При достижении 98–100% по страницам гарантирует >= 98% по символам.
     * - Если пользователь перелистнул страницу (pageIndex > 0), а DOM-offset вернул 0, оценивает offset по страницам.
     */
    fun computeEffectiveCharOffset(
        rawOffset: Int,
        pageIndex: Int,
        totalPages: Int,
        totalChars: Int
    ): Int {
        if (totalChars <= 0) return rawOffset.coerceAtLeast(0)
        if (totalPages > 0 && pageIndex >= totalPages - 1) {
            return totalChars
        }
        var effective = rawOffset.coerceIn(0, totalChars)
        if (totalPages > 1) {
            val pagePercent = ((pageIndex + 1).toFloat() * 100f) / totalPages.toFloat()
            if (pagePercent >= FINISHED_THRESHOLD_PERCENT) {
                val minFinishedOffset = ((totalChars.toLong() * 99L) / 100L).toInt().coerceAtMost(totalChars)
                effective = maxOf(effective, minFinishedOffset)
            } else if (effective == 0 && pageIndex > 0) {
                effective = ((pageIndex.toLong() * totalChars.toLong()) / totalPages.toLong())
                    .toInt()
                    .coerceIn(1, totalChars)
            }
        }
        return effective
    }

    fun isCloudPayloadNonZero(payload: BookProgressPayload): Boolean {
        return payload.charOffset > 0 || payload.page > 0 || payload.progress > 0
    }

    /**
     * Формирует payload прогресса для отправки в облако.
     * Сохраняет реальный book.lastReadTime и добавляет title/author для кросс-форматного сопоставления.
     */
    fun buildCloudPayload(
        book: BookEntity,
        syncKey: String,
        overrideCharOffset: Int? = null,
        anchorSnippet: String = "",
        deviceId: String = "",
        deviceName: String = "",
        history: List<ProgressHistoryPoint> = emptyList()
    ): BookProgressPayload {
        val totalChars = book.totalCharacters.coerceAtLeast(0)
        val rawOffset = (overrideCharOffset ?: book.currentProgressChar).coerceAtLeast(0)
        val effectiveBook = book.copy(currentProgressChar = rawOffset)
        val finished = isFinished(effectiveBook)
        val charOffsetToSend = if (finished && totalChars > 0) {
            maxOf(rawOffset, ((totalChars.toLong() * 98L + 99L) / 100L).toInt().coerceAtMost(totalChars))
        } else {
            rawOffset
        }
        val progressPercent = if (finished) {
            100
        } else if (totalChars > 0 && charOffsetToSend > 0) {
            ((charOffsetToSend.toDouble() * 100.0) / totalChars.toDouble()).roundToInt().coerceIn(1, 99)
        } else if (book.currentPageIndex > 0) {
            1
        } else {
            0
        }
        val effectiveLastReadTime = if (book.lastReadTime > 0L) book.lastReadTime else System.currentTimeMillis()
        return BookProgressPayload(
            sha1 = syncKey,
            page = book.currentPageIndex.coerceAtLeast(0),
            charOffset = charOffsetToSend,
            progress = progressPercent,
            lastReadTime = effectiveLastReadTime,
            totalChars = totalChars,
            title = book.title.takeIf { it.isNotBlank() },
            author = book.author?.takeIf { !BookDeduplicator.isUnknownAuthor(it) },
            anchorSnippet = anchorSnippet.take(80),
            deviceId = deviceId,
            deviceName = deviceName.take(48),
            history = history.take(12)
        )
    }

    /**
     * Определяет, нужно ли загружать локальный прогресс книги в облако.
     * Никогда не отправляет нулевой прогресс поверх реального облачного и не засоряет облако неначатыми книгами.
     */
    fun shouldUploadLocalProgress(localBook: BookEntity, cloud: BookProgressPayload?): Boolean {
        if (!hasStartedReading(localBook)) return false
        if (cloud == null || !isCloudPayloadNonZero(cloud)) return true
        if (localBook.lastReadTime > cloud.lastReadTime) return true
        if (localBook.lastReadTime == cloud.lastReadTime) {
            if (isFinished(localBook) && cloud.progress < FINISHED_THRESHOLD_PERCENT.toInt()) return true
            if (localBook.currentProgressChar > cloud.charOffset) return true
            if (localBook.totalCharacters > 0 && cloud.totalChars <= 0) return true
        }
        return false
    }

    fun isCloudFinished(cloud: BookProgressPayload): Boolean {
        return cloud.progress >= FINISHED_THRESHOLD_PERCENT.toInt() ||
            (cloud.totalChars > 0 && (cloud.charOffset.toFloat() * 100f / cloud.totalChars.toFloat()) >= FINISHED_THRESHOLD_PERCENT)
    }

    fun projectedCloudOffset(localBook: BookEntity, cloud: BookProgressPayload): Int {
        return if (localBook.totalCharacters > 0 && cloud.totalChars > 0 &&
            kotlin.math.abs(localBook.totalCharacters - cloud.totalChars) > 120
        ) {
            ((cloud.charOffset.toLong() * localBook.totalCharacters.toLong()) / cloud.totalChars.toLong()).toInt()
        } else {
            cloud.charOffset
        }.coerceAtLeast(0)
    }

    fun cloudProgressPercentFloat(localBook: BookEntity, cloud: BookProgressPayload): Float {
        if (isCloudFinished(cloud)) return 100f
        val effectiveTotal = when {
            cloud.totalChars > 0 -> cloud.totalChars
            localBook.totalCharacters > 0 -> localBook.totalCharacters
            else -> 0
        }
        if (effectiveTotal > 0 && cloud.charOffset > 0) {
            return (cloud.charOffset.toFloat() * 100f / effectiveTotal.toFloat()).coerceIn(0f, 100f)
        }
        return cloud.progress.toFloat().coerceIn(0f, 100f)
    }

    fun progressDiffPercentFloat(localBook: BookEntity, cloud: BookProgressPayload): Float {
        val localPct = if (isFinished(localBook)) 100f else progressPercentFloat(localBook)
        val cloudPct = cloudProgressPercentFloat(localBook, cloud)
        return kotlin.math.abs(cloudPct - localPct)
    }

    /**
     * Возвращает true, если облачный прогресс отматывает уже начатую локальную книгу заметно назад (>= 10%).
     * При фоновой синхронизации такой откат не применяется молча — вместо этого сохраняется конфликт для диалога.
     */
    fun isBackwardRegression(localBook: BookEntity, cloud: BookProgressPayload): Boolean {
        if (!hasStartedReading(localBook) || !isCloudPayloadNonZero(cloud)) return false
        val cloudFinished = isCloudFinished(cloud)
        if (cloudFinished && !isFinished(localBook)) return false
        val hasPercentBasis = localBook.totalCharacters > 0 || cloud.totalChars > 0 || cloud.progress > 0
        return if (hasPercentBasis) {
            val localPct = if (isFinished(localBook)) 100f else progressPercentFloat(localBook)
            val cloudPct = cloudProgressPercentFloat(localBook, cloud)
            (localPct - cloudPct) >= CONFLICT_THRESHOLD_PERCENT
        } else {
            val projected = projectedCloudOffset(localBook, cloud)
            localBook.currentProgressChar - projected > 250
        }
    }

    /**
     * Возвращает true, если облачный прогресс заметно впереди локального (>= 10%).
     * Используется для защиты прогресса на диске от перезаписи после переустановки приложения,
     * когда пользователь открыл книгу и случайно сдвинулся на первую страницу.
     */
    fun isLocalFarBehindCloud(localBook: BookEntity, cloud: BookProgressPayload): Boolean {
        if (!isCloudPayloadNonZero(cloud)) return false
        val hasPercentBasis = localBook.totalCharacters > 0 || cloud.totalChars > 0 || cloud.progress > 0
        return if (hasPercentBasis) {
            val localPct = if (isFinished(localBook)) 100f else progressPercentFloat(localBook)
            val cloudPct = cloudProgressPercentFloat(localBook, cloud)
            (cloudPct - localPct) >= CONFLICT_THRESHOLD_PERCENT
        } else {
            val projected = projectedCloudOffset(localBook, cloud)
            if (projected - localBook.currentProgressChar > 250) return true
            cloud.page > localBook.currentPageIndex + 2
        }
    }

    fun isMeaningfulDivergence(localBook: BookEntity, cloud: BookProgressPayload): Boolean {
        if (!isCloudPayloadNonZero(cloud)) return false
        val hasPercentBasis = localBook.totalCharacters > 0 || cloud.totalChars > 0 || cloud.progress > 0
        return if (hasPercentBasis) {
            progressDiffPercentFloat(localBook, cloud) >= CONFLICT_THRESHOLD_PERCENT
        } else {
            val projected = projectedCloudOffset(localBook, cloud)
            kotlin.math.abs(projected - localBook.currentProgressChar) >= 300
        }
    }

    /**
     * Решает, нужно ли автоматически применить облачный прогресс к локальной книге, и нормализует totalChars / charOffset,
     * чтобы прочитанные (98–100%) и начатые книги корректно попадали в «Прочитано» и «Читаю» на любом устройстве.
     * Откаты назад для уже начатой книги НЕ применяются автоматически (возвращается null, а конфликт сохраняется для диалога).
     */
    fun resolveIncomingCloudProgress(localBook: BookEntity, cloud: BookProgressPayload): ResolvedProgress? {
        if (!isCloudPayloadNonZero(cloud)) return null

        val localHasProgress = hasStartedReading(localBook)
        val cloudFinished = isCloudFinished(cloud)

        if (isBackwardRegression(localBook, cloud)) {
            return null
        }

        val shouldApply = when {
            // Локально книга не начата — всегда принимаем реальный прогресс из облака
            // (даже если локальный lastReadTime был ранее ошибочно выставлен кликом по карточке)
            !localHasProgress -> true
            cloud.lastReadTime > localBook.lastReadTime -> true
            cloud.lastReadTime == localBook.lastReadTime && (
                (cloudFinished && !isFinished(localBook)) ||
                    cloud.charOffset > localBook.currentProgressChar ||
                    (cloud.totalChars > 0 && localBook.totalCharacters <= 0)
            ) -> true
            else -> false
        }

        if (!shouldApply) return null

        var resolvedTotalChars = when {
            cloud.totalChars > 0 -> cloud.totalChars
            localBook.totalCharacters > 0 -> localBook.totalCharacters
            cloud.progress > 0 && cloud.charOffset > 0 ->
                ((cloud.charOffset.toLong() * 100L) / cloud.progress.toLong()).toInt().coerceAtLeast(cloud.charOffset)
            cloudFinished -> maxOf(cloud.charOffset, 1000)
            else -> 0
        }

        var resolvedCharOffset = cloud.charOffset.coerceAtLeast(0)
        if (cloudFinished) {
            if (resolvedTotalChars <= 0) {
                resolvedTotalChars = maxOf(resolvedCharOffset, 1000)
            }
            if ((resolvedCharOffset.toFloat() * 100f / resolvedTotalChars.toFloat()) < FINISHED_THRESHOLD_PERCENT) {
                resolvedCharOffset = resolvedTotalChars
            }
        } else if (resolvedCharOffset == 0 && cloud.progress > 0 && resolvedTotalChars > 0) {
            resolvedCharOffset = ((resolvedTotalChars.toLong() * cloud.progress.toLong()) / 100L)
                .toInt()
                .coerceAtLeast(1)
        }

        val resolvedTimestamp = if (cloud.lastReadTime > 0L) cloud.lastReadTime else System.currentTimeMillis()
        return ResolvedProgress(
            charOffset = resolvedCharOffset,
            pageIndex = cloud.page.coerceAtLeast(0),
            totalChars = resolvedTotalChars,
            lastReadTime = resolvedTimestamp
        )
    }

    /**
     * Находит локальную книгу для облачного payload прогресса:
     * 1) по syncKey, 2) по sha1, 3) по title+author через BookDeduplicationIndex (O(1)) или BookDeduplicator.
     */
    fun findMatchingLocalBook(
        cloud: BookProgressPayload,
        localBooks: List<BookEntity>,
        bySyncKey: Map<String, BookEntity>,
        bySha1: Map<String, BookEntity>,
        dedupIndex: BookDeduplicationIndex? = null
    ): BookEntity? {
        bySyncKey[cloud.sha1]?.let { return it }
        bySha1[cloud.sha1]?.let { return it }
        if (!cloud.title.isNullOrBlank()) {
            val probe = BookEntity(
                sha1 = cloud.sha1,
                title = cloud.title,
                author = cloud.author
            )
            if (dedupIndex != null) {
                dedupIndex.findDuplicate(probe)?.existing?.let { return it }
            } else {
                BookDeduplicator.findDuplicate(probe, localBooks)?.existing?.let { return it }
            }
        }
        return null
    }

    /**
     * Быстрый индекс облачного прогресса для сопоставления за O(1) при массовой отправке прогресса.
     */
    class CloudProgressIndex(cloudProgressMap: Map<String, BookProgressPayload>) {
        private val byKey = HashMap<String, BookProgressPayload>(cloudProgressMap.size * 2)
        private val byNormTitle = HashMap<String, MutableList<BookProgressPayload>>()
        private val byStrippedTitle = HashMap<String, MutableList<BookProgressPayload>>()

        init {
            for ((key, payload) in cloudProgressMap) {
                if (key.isNotEmpty()) byKey[key] = payload
                if (payload.sha1.isNotEmpty()) byKey[payload.sha1] = payload
                val normTitle = BookDeduplicator.normalizeTitle(payload.title)
                if (normTitle.length >= 2) {
                    byNormTitle.getOrPut(normTitle) { ArrayList(2) }.add(payload)
                }
                val stripped = BookDeduplicator.stripAuthorFromTitle(payload.title, payload.author)
                if (stripped.length >= 3 && stripped != normTitle) {
                    byStrippedTitle.getOrPut(stripped) { ArrayList(2) }.add(payload)
                }
            }
        }

        fun findMatch(book: BookEntity, syncKey: String): BookProgressPayload? {
            byKey[syncKey]?.let { return it }
            if (book.sha1.isNotEmpty()) {
                byKey[book.sha1]?.let { return it }
            }
            val normTitle = BookDeduplicator.normalizeTitle(book.title)
            val stripped = BookDeduplicator.stripAuthorFromTitle(book.title, book.author)
            val candidates = ArrayList<BookProgressPayload>(4)
            if (normTitle.length >= 2) {
                byNormTitle[normTitle]?.let { candidates.addAll(it) }
                byStrippedTitle[normTitle]?.let { candidates.addAll(it) }
            }
            if (stripped.length >= 3 && stripped != normTitle) {
                byNormTitle[stripped]?.let { candidates.addAll(it) }
                byStrippedTitle[stripped]?.let { candidates.addAll(it) }
            }
            for (payload in candidates) {
                val probe = BookEntity(
                    sha1 = payload.sha1,
                    title = payload.title ?: continue,
                    author = payload.author
                )
                if (BookDeduplicator.matchReason(probe, book) != null) {
                    return payload
                }
            }
            return null
        }
    }

    /**
     * Ищет подходящий облачный прогресс для конкретной локальной книги (по syncKey, sha1 или title+author).
     */
    fun findMatchingCloudProgress(
        book: BookEntity,
        cloudProgressMap: Map<String, BookProgressPayload>
    ): BookProgressPayload? {
        val fileName = book.filePath?.let { File(it).name } ?: "${book.title}.fb2"
        val syncKey = SyncKeyHelper.getSyncKey(fileName, book.sha1)
        cloudProgressMap[syncKey]?.let { return it }
        cloudProgressMap[book.sha1]?.let { return it }
        for (payload in cloudProgressMap.values) {
            if (!payload.title.isNullOrBlank()) {
                val probe = BookEntity(
                    sha1 = payload.sha1,
                    title = payload.title,
                    author = payload.author
                )
                if (BookDeduplicator.matchReason(probe, book) != null) {
                    return payload
                }
            }
        }
        return null
    }
}
