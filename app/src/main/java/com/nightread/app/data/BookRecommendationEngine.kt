package com.nightread.app.data

import java.util.Locale
import java.util.regex.Pattern
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Локальный алгоритмический рекомендательный движок NightRead.
 *
 * Строит профиль вкуса без единого вопроса пользователю:
 * - опора на прочитанные книги (вес усиливается заметками, цитатами, долгим чтением и избранным);
 * - анализ авторов, серий, категорий и TF-IDF схожести аннотаций;
 * - автоматический анти-рейтинг «брошенных» (>21 дня без возврата) и долго игнорируемых рекомендаций;
 * - автоподстройка под привычный язык и объём книг.
 */
object BookRecommendationEngine {

    const val TARGET_MIN_RECOMMENDED = 20
    const val TARGET_MAX_RECOMMENDED = 30
    const val LIGHTLY_STARTED_MAX_PERCENT = 15f
    private const val MIN_MATCH_SCORE_FOR_BUBBLE = 0.65f
    private const val ABANDONED_DAYS_MS = 21L * 24L * 60L * 60L * 1000L
    private const val RECENT_ACTIVITY_GAP_MS = 10L * 24L * 60L * 60L * 1000L

    data class RecommendationSnapshot(
        val drawerRecommendations: List<BookEntity>,
        val matchedOrderBySha1: Map<String, Int>,
        val topExposedSha1s: List<String> = emptyList()
    ) {
        companion object {
            val EMPTY = RecommendationSnapshot(emptyList(), emptyMap(), emptyList())
        }
    }

    data class TasteProfile(
        val authorWeights: Map<String, Float>,
        val authorLastNames: Map<String, Float>,
        val seriesWeights: Map<String, Float>,
        val maxFinishedSeriesIndex: Map<String, Int>,
        val categoryWeights: Map<String, Float>,
        val languageWeights: Map<String, Float>,
        val tasteVector: Map<String, Float>,
        val idfByTerm: Map<String, Float>,
        val medianPreferredChars: Double?,
        val hasStrongAnchors: Boolean,
        val usingColdStartAnchors: Boolean
    )

    data class SeriesContinuationTarget(
        val seriesName: String,
        val nextSeriesIndex: Int?,
        val authorHint: String?,
        val sourceProgressPercent: Float
    )

    private data class ScoredCandidate(
        val book: BookEntity,
        val score: Float,
        val matchedTaste: Boolean,
        val normalizedAuthors: Set<String>,
        val normalizedSeries: String?
    )

    private val HTML_TAG_REGEX = Regex("<[^>]+>")
    private val NON_WORD_REGEX = Regex("[^\\p{L}\\d]+")
    private val AUTHOR_SPLIT_REGEX = Regex("[,;/&]|\\s+(?:и|and|&)\\s+", RegexOption.IGNORE_CASE)
    private val WHITESPACE_REGEX = Regex("\\s+")

    private val GENERIC_CATEGORIES = setOf(
        "", "классика", "разное", "прочее", "книги", "без категории", "other", "general", "fiction"
    )

    private val RU_STOP_WORDS = setOf(
        "и", "в", "во", "не", "что", "он", "на", "я", "с", "со", "как", "а", "то", "все", "она",
        "так", "его", "но", "да", "ты", "к", "у", "же", "вы", "за", "бы", "по", "только", "ее",
        "мне", "было", "вот", "от", "меня", "еще", "нет", "о", "из", "ему", "теперь", "когда",
        "даже", "ну", "вдруг", "ли", "если", "уже", "или", "ни", "быть", "был", "него", "до",
        "вас", "нибудь", "опять", "уж", "вам", "ведь", "там", "потом", "себя", "ничего", "ей",
        "может", "они", "тут", "где", "есть", "надо", "ней", "для", "мы", "тебя", "их", "чем",
        "была", "сам", "чтоб", "без", "будто", "чего", "раз", "тоже", "себе", "под", "будет",
        "ж", "тогда", "кто", "этот", "того", "потому", "этого", "какой", "совсем", "ним", "здесь",
        "этом", "один", "почти", "мой", "тем", "чтобы", "нее", "сейчас", "были", "куда", "зачем",
        "всех", "никогда", "можно", "при", "наконец", "два", "об", "другой", "хоть", "после",
        "над", "больше", "тот", "через", "эти", "нас", "про", "всего", "них", "какая", "много",
        "разве", "три", "эту", "моя", "впрочем", "хорошо", "свою", "этой", "перед", "иногда",
        "лучше", "чуть", "том", "нельзя", "такой", "им", "более", "всегда", "конечно", "всю",
        "между", "эта", "это", "этими", "который", "которая", "которое", "которые", "которых",
        "свой", "свои", "наш", "ваш", "очень", "лишь", "чтобы", "более", "самый", "самая",
        "книга", "книги", "книге", "книгу", "роман", "романа", "автор", "автора", "читатель",
        "читателей", "произведение", "издание", "перевод", "сборник", "глава", "страница"
    )

    private val EN_STOP_WORDS = setOf(
        "the", "and", "for", "that", "this", "with", "from", "you", "are", "was", "were", "have",
        "has", "had", "not", "but", "what", "all", "when", "who", "will", "more", "out", "into",
        "their", "there", "been", "one", "would", "about", "which", "they", "them", "she", "his",
        "her", "its", "also", "only", "very", "just", "over", "such", "than", "some", "could",
        "can", "how", "where", "after", "before", "through", "between", "under", "while", "each",
        "book", "novel", "story", "author", "edition", "reader", "readers", "volume"
    )

    fun isEligibleCandidate(book: BookEntity): Boolean {
        if (BookReadingStatus.isFinished(book)) return false
        if (BookReadingStatus.hasStartedReading(book)) return false
        return book.currentProgressChar == 0 && book.currentPageIndex == 0
    }

    fun isAbandonedBook(
        book: BookEntity,
        newestReadTimeMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (BookReadingStatus.isFinished(book)) return false
        if (!BookReadingStatus.hasStartedReading(book)) return false
        if (BookReadingStatus.progressPercentFloat(book) >= LIGHTLY_STARTED_MAX_PERCENT) return false
        if (book.lastReadTime <= 0L) return false
        val ageMs = nowMs - book.lastReadTime
        val userReadOtherMoreRecently = newestReadTimeMs - book.lastReadTime >= RECENT_ACTIVITY_GAP_MS
        return ageMs >= ABANDONED_DAYS_MS && userReadOtherMoreRecently
    }

    data class ResolvedSeriesInfo(
        val normalizedSeries: String,
        val seriesIndex: Int?
    )

    data class SeriesLibraryState(
        val normalizedSeries: String,
        val maxReadOrActiveIndex: Int?,
        val hasAnyReadOrActive: Boolean,
        val minAvailableIndex: Int?,
        val hasFirstVolume: Boolean = false
    )

    fun extractVolumeNumber(text: String): Int? {
        if (text.isBlank()) return null
        val m1 = Pattern.compile(
            "(?:^|[\\s\\[\\(#—–-])(?:том|книга|часть|vol|volume|book|#)[\\s.:#-]*([0-9]{1,3})(?:[\\s\\]\\)#—–-]|\\.|:|$)",
            Pattern.CASE_INSENSITIVE
        ).matcher(text)
        if (m1.find()) {
            m1.group(1)?.toIntOrNull()?.let { return it }
        }

        val m2 = Pattern.compile("[\\(\\[]\\s*#?([0-9]{1,3})\\s*[\\)\\]]").matcher(text)
        if (m2.find()) {
            m2.group(1)?.toIntOrNull()?.let { return it }
        }

        val m3 = Pattern.compile("(?:[-—–#]\\s*|\\s+)([0-9]{1,3})(?:\\s*[:—–-]|$|\\s)").matcher(text)
        if (m3.find()) {
            m3.group(1)?.toIntOrNull()?.let { return it }
        }

        return null
    }

    fun resolveSeriesInfo(book: BookEntity): ResolvedSeriesInfo? {
        val rawSeries = book.series?.trim()?.takeIf { it.isNotEmpty() }
        val explicitIndex = book.seriesIndex

        if (rawSeries != null) {
            val norm = rawSeries.lowercase(Locale.ROOT).replace('ё', 'е').trim()
            val idx = explicitIndex
                ?: extractVolumeNumber(book.title)
                ?: book.filePath?.substringAfterLast('/')?.let { extractVolumeNumber(it) }
                ?: SeriesRecognitionEngine.extractSeries(book.title)?.seriesIndex?.toInt()
            return ResolvedSeriesInfo(norm, idx)
        }

        val extracted = SeriesRecognitionEngine.extractSeries(book.title, book.filePath?.substringAfterLast('/'))
        if (extracted != null && extracted.seriesName.isNotBlank()) {
            val norm = extracted.seriesName.lowercase(Locale.ROOT).replace('ё', 'е').trim()
            val idx = explicitIndex ?: extracted.seriesIndex?.toInt() ?: extractVolumeNumber(book.title)
            return ResolvedSeriesInfo(norm, idx)
        }

        return null
    }

    fun buildSeriesLibraryStates(allBooks: List<BookEntity>): Map<String, SeriesLibraryState> {
        val bySeries = LinkedHashMap<String, MutableList<BookEntity>>()
        for (book in allBooks) {
            val seriesInfo = resolveSeriesInfo(book) ?: continue
            bySeries.getOrPut(seriesInfo.normalizedSeries) { ArrayList() }.add(book)
        }

        val result = HashMap<String, SeriesLibraryState>(bySeries.size)
        for ((normSeries, books) in bySeries) {
            val allIndices = books.mapNotNull { resolveSeriesInfo(it)?.seriesIndex }
            val minIndex = allIndices.minOrNull()
            val hasFirst = allIndices.any { it <= 1 }

            val readOrActive = books.filter {
                BookReadingStatus.isFinished(it) || BookReadingStatus.hasStartedReading(it)
            }
            val readIndices = readOrActive.mapNotNull { resolveSeriesInfo(it)?.seriesIndex }
            val maxRead = readIndices.maxOrNull()

            result[normSeries] = SeriesLibraryState(
                normalizedSeries = normSeries,
                maxReadOrActiveIndex = maxRead,
                hasAnyReadOrActive = readOrActive.isNotEmpty(),
                minAvailableIndex = minIndex,
                hasFirstVolume = hasFirst
            )
        }
        return result
    }

    /**
     * Строго контролирует рекомендации книг из серий по правилам пользователя:
     * 1. Не предлагать то, что пользователь и так читает (если серия начата или прочитана — исключаем всю серию).
     * 2. Для новых серий предлагать СТРОГО первую книгу серии (том 1 или том 0/приквел).
     *    Категорически запрещено предлагать тома > 1 (например, тома 2, 6, 25), если первая книга не прочитана!
     * 3. Если книга не принадлежит распознанной серии, но в её названии или файле явно указан том > 1,
     *    она также исключается.
     */
    fun isSeriesProgressionEligible(
        candidate: BookEntity,
        seriesStates: Map<String, SeriesLibraryState>,
        profile: TasteProfile? = null
    ): Boolean {
        val seriesInfo = resolveSeriesInfo(candidate)
        if (seriesInfo != null) {
            val normSeries = seriesInfo.normalizedSeries
            val state = seriesStates[normSeries]
            val candIndex = seriesInfo.seriesIndex

            // Если серия уже начата, читается или прочитана пользователем — СТРОГО НЕ ПРЕДЛАГАТЬ
            if (state?.hasAnyReadOrActive == true) {
                return false
            }
            if (profile != null && profile.maxFinishedSeriesIndex.containsKey(normSeries)) {
                return false
            }

            // Для новой не начатой серии: строго разрешён только 1-й том (или 0 как приквел)
            if (candIndex != null) {
                return candIndex <= 1
            }

            // Если номер тома у кандидата не определён:
            // Если в библиотеке уже есть явно определённый том 1 для этой серии — предлагаем его, а не нераспознанный
            if (state != null && state.hasFirstVolume) {
                return false
            }

            // Если минимальный известный номер тома в библиотеке > 1 (например, есть только тома 2, 6),
            // разрешаем нераспознанный том только если название книги совпадает с серией (типичный 1-й том)
            if (state != null && state.minAvailableIndex != null && state.minAvailableIndex > 1) {
                val titleClean = candidate.title.trim().lowercase(Locale.ROOT).replace('ё', 'е')
                val isMainTitle = titleClean == normSeries || titleClean.startsWith(normSeries)
                if (!isMainTitle) {
                    return false
                }
            }
            return true
        }

        // Если серия не распознана, но в названии или пути файла явно указан номер тома > 1 (например, "Том 6")
        val explicitIndex = candidate.seriesIndex
        if (explicitIndex != null && explicitIndex > 1) {
            return false
        }
        val volNum = extractVolumeNumber(candidate.title)
            ?: candidate.filePath?.substringAfterLast('/')?.let { extractVolumeNumber(it) }
        if (volNum != null && volNum > 1) {
            return false
        }

        return true
    }

    fun buildSnapshot(
        allBooks: List<BookEntity>,
        notesCountByBookId: Map<String, Int> = emptyMap(),
        signals: RecommendationSignalStore.SignalSnapshot = RecommendationSignalStore.SignalSnapshot.EMPTY,
        nowMs: Long = System.currentTimeMillis()
    ): RecommendationSnapshot {
        val uniqueBooks = allBooks.distinctBy { it.sha1 }
        if (uniqueBooks.isEmpty()) return RecommendationSnapshot.EMPTY

        val tokenCache = HashMap<String, Map<String, Int>>(uniqueBooks.size)
        val idfByTerm = buildIdfMap(uniqueBooks, tokenCache)
        val newestReadTimeMs = uniqueBooks.maxOfOrNull { it.lastReadTime } ?: 0L

        val finishedBooks = uniqueBooks.filter { BookReadingStatus.isFinished(it) }
        val usingColdStartAnchors = finishedBooks.isEmpty()

        val anchors: List<Pair<BookEntity, Float>> = if (!usingColdStartAnchors) {
            val maxFinishTime = finishedBooks.maxOfOrNull { it.lastReadTime } ?: 0L
            val minFinishTime = finishedBooks.minOfOrNull { it.lastReadTime } ?: 0L
            val timeSpan = (maxFinishTime - minFinishTime).coerceAtLeast(1L)

            finishedBooks.map { book ->
                val favBoost = if (book.isFavorite) 1.45f else 1.0f
                val recencyBoost = if (book.lastReadTime > 0L && maxFinishTime > minFinishTime) {
                    0.90f + 0.30f * ((book.lastReadTime - minFinishTime).toFloat() / timeSpan.toFloat())
                } else {
                    1.0f
                }
                val notesCount = notesCountByBookId[book.sha1] ?: 0
                val notesBoost = min(0.45f, notesCount * 0.12f)

                val durationSec = signals.durationSecBySha1[book.sha1] ?: 0
                val durationFactor = when {
                    durationSec >= 300 -> 1.0f + min(0.40f, (durationSec / 60f) / 150f * 0.40f)
                    durationSec in 1..45 && book.totalCharacters > 60_000 -> 0.78f
                    else -> 1.0f
                }
                book to ((favBoost * recencyBoost * durationFactor) + notesBoost)
            }
        } else {
            uniqueBooks
                .filter {
                    !BookReadingStatus.isFinished(it) &&
                        (it.isFavorite || BookReadingStatus.progressPercentFloat(it) >= LIGHTLY_STARTED_MAX_PERCENT)
                }
                .map { book ->
                    val notesCount = notesCountByBookId[book.sha1] ?: 0
                    val durationSec = signals.durationSecBySha1[book.sha1] ?: 0
                    val base = when {
                        book.isFavorite && BookReadingStatus.progressPercentFloat(book) >= LIGHTLY_STARTED_MAX_PERCENT -> 0.85f
                        book.isFavorite -> 0.70f
                        else -> 0.55f
                    }
                    val depthBonus = min(0.25f, notesCount * 0.08f) +
                        if (durationSec >= 600) 0.15f else 0f
                    book to (base + depthBonus)
                }
        }

        // Неявные негативные якоря — книги, начатые и брошенные без возврата > 21 дня
        val abandonedAnchors = uniqueBooks.filter { isAbandonedBook(it, newestReadTimeMs, nowMs) }
        val abandonedSha1s = abandonedAnchors.mapTo(HashSet()) { it.sha1 }

        val profile = buildTasteProfileInternal(
            anchors = anchors,
            abandonedAnchors = abandonedAnchors,
            tokenCache = tokenCache,
            idfByTerm = idfByTerm,
            usingColdStartAnchors = usingColdStartAnchors
        )

        val anchorSha1s = anchors.mapTo(HashSet()) { it.first.sha1 }
        val anchorDedupKeys = anchors.mapTo(HashSet()) { normalizeBookIdentity(it.first) }

        val seriesStates = buildSeriesLibraryStates(uniqueBooks)

        val candidates = uniqueBooks.filter { book ->
            isEligibleCandidate(book) &&
                book.sha1 !in anchorSha1s &&
                normalizeBookIdentity(book) !in anchorDedupKeys &&
                isSeriesProgressionEligible(book, seriesStates, profile)
        }
        if (candidates.isEmpty()) return RecommendationSnapshot.EMPTY

        val newestAdded = candidates.maxOfOrNull { it.dateAdded } ?: 0L
        val oldestAdded = candidates.minOfOrNull { it.dateAdded } ?: 0L
        val addedSpan = (newestAdded - oldestAdded).coerceAtLeast(1L)

        val scoredCandidates = candidates.map { candidate ->
            val candAuthors = extractNormalizedAuthors(candidate.author)
            val candSeriesInfo = resolveSeriesInfo(candidate)
            val candSeries = candSeriesInfo?.normalizedSeries
            val candSeriesIdx = candSeriesInfo?.seriesIndex
            val candCategory = candidate.category.trim().lowercase(Locale.ROOT)
            val candLang = resolveBookLanguage(candidate)

            var authorScore = 0f
            for (normAuthor in candAuthors) {
                val exactWeight = profile.authorWeights[normAuthor] ?: 0f
                if (exactWeight > 0f) {
                    authorScore = maxOf(authorScore, 2.8f + min(1.4f, exactWeight * 0.55f))
                } else if (exactWeight < 0f) {
                    authorScore = minOf(authorScore, maxOf(-1.6f, exactWeight * 1.4f))
                } else {
                    val surname = extractSurnameToken(normAuthor)
                    val surnameWeight = if (surname != null) profile.authorLastNames[surname] ?: 0f else 0f
                    if (surnameWeight > 0f) {
                        authorScore = maxOf(authorScore, 1.5f + min(0.8f, surnameWeight * 0.4f))
                    }
                }
            }

            var annotationScore = 0f
            if (profile.tasteVector.isNotEmpty()) {
                val candTf = tokenCache[candidate.sha1].orEmpty()
                if (candTf.isNotEmpty()) {
                    val candVec = buildNormalizedTfIdfVector(candTf, idfByTerm)
                    val (cos, overlapCount) = cosineSimilarityWithOverlap(profile.tasteVector, candVec)
                    if (overlapCount >= 2 || cos >= 0.08f) {
                        annotationScore = cos * 4.8f
                    }
                }
            }

            var seriesScore = 0f
            if (candSeries != null) {
                val state = seriesStates[candSeries]
                if (state == null || !state.hasAnyReadOrActive) {
                    // Первая книга новой серии любимого автора
                    if (candSeriesIdx == null || candSeriesIdx <= 1) {
                        if (profile.authorWeights.any { it.value > 0f }) {
                            seriesScore = 1.8f
                        }
                    }
                }
            }

            val categoryScore = if (candCategory !in GENERIC_CATEGORIES && profile.categoryWeights.containsKey(candCategory)) {
                0.45f
            } else {
                0f
            }

            // Язык и привычный объём книги
            val languageAdj = when {
                profile.languageWeights.isEmpty() || candLang == null -> 0f
                profile.languageWeights.containsKey(candLang) -> 0.45f
                profile.languageWeights.values.sum() >= 2.0f -> -1.35f
                else -> -0.35f
            }

            val lengthAdj = computeLengthAdjustment(candidate.totalCharacters, profile.medianPreferredChars)

            val matchScore = authorScore + annotationScore + seriesScore + categoryScore + languageAdj + lengthAdj
            val signalScale = if (usingColdStartAnchors) 0.72f else 1.0f
            val scaledMatchScore = matchScore * signalScale

            // Автоматические штрафы: брошенная книга или долго игнорируемая рекомендация
            val abandonedPenalty = if (candidate.sha1 in abandonedSha1s) -2.6f else 0f
            val staleIgnoredPenalty = -(signals.stalePenaltyBySha1[candidate.sha1] ?: 0f)

            val hasRichDesc = (tokenCache[candidate.sha1]?.size ?: 0) >= 5
            val qualityTieBreaker =
                (if (hasRichDesc) 0.14f else 0f) +
                    (if (!candidate.coverPath.isNullOrBlank()) 0.06f else 0f) +
                    (if (candidate.isFavorite) 0.18f else 0f) +
                    (if (candidate.isWantToRead) 0.12f else 0f) +
                    (if (newestAdded > oldestAdded) {
                        0.08f * ((candidate.dateAdded - oldestAdded).toFloat() / addedSpan.toFloat())
                    } else 0f)

            val netMatch = scaledMatchScore + abandonedPenalty + staleIgnoredPenalty
            val matchedTaste = profile.hasStrongAnchors && netMatch >= MIN_MATCH_SCORE_FOR_BUBBLE
            val totalScore = netMatch + qualityTieBreaker

            ScoredCandidate(
                book = candidate,
                score = totalScore,
                matchedTaste = matchedTaste,
                normalizedAuthors = candAuthors,
                normalizedSeries = candSeries
            )
        }

        val sortedAll = scoredCandidates.sortedWith(
            compareByDescending<ScoredCandidate> { it.matchedTaste }
                .thenByDescending { it.score }
                .thenByDescending { it.book.dateAdded }
                .thenBy { it.book.title.lowercase(Locale.ROOT) }
        )

        val targetCount = min(TARGET_MAX_RECOMMENDED, sortedAll.size)
        val drawerPicks = selectDiversifiedTop(sortedAll, targetCount)

        val matchedOrderBySha1 = LinkedHashMap<String, Int>()
        drawerPicks.forEachIndexed { index, book ->
            matchedOrderBySha1[book.sha1] = index
        }

        val topExposed = drawerPicks
            .asSequence()
            .filter { !BookReadingStatus.hasStartedReading(it) }
            .take(10)
            .map { it.sha1 }
            .toList()

        return RecommendationSnapshot(
            drawerRecommendations = drawerPicks,
            matchedOrderBySha1 = matchedOrderBySha1,
            topExposedSha1s = topExposed
        )
    }

    /**
     * Строит профиль вкуса для фонового подбора книг из OPDS и облака.
     */
    fun buildTasteProfile(
        allBooks: List<BookEntity>,
        notesCountByBookId: Map<String, Int> = emptyMap(),
        signals: RecommendationSignalStore.SignalSnapshot = RecommendationSignalStore.SignalSnapshot.EMPTY,
        nowMs: Long = System.currentTimeMillis()
    ): TasteProfile {
        val uniqueBooks = allBooks.distinctBy { it.sha1 }
        val tokenCache = HashMap<String, Map<String, Int>>(uniqueBooks.size)
        val idfByTerm = buildIdfMap(uniqueBooks, tokenCache)
        val newestReadTimeMs = uniqueBooks.maxOfOrNull { it.lastReadTime } ?: 0L
        val finishedBooks = uniqueBooks.filter { BookReadingStatus.isFinished(it) }
        val usingColdStart = finishedBooks.isEmpty()

        val anchors = if (!usingColdStart) {
            finishedBooks.map { book ->
                val fav = if (book.isFavorite) 1.45f else 1.0f
                val notes = min(0.45f, (notesCountByBookId[book.sha1] ?: 0) * 0.12f)
                val sec = signals.durationSecBySha1[book.sha1] ?: 0
                val dur = if (sec >= 300) 1.0f + min(0.40f, (sec / 60f) / 150f * 0.40f) else 1.0f
                book to (fav * dur + notes)
            }
        } else {
            uniqueBooks
                .filter { !BookReadingStatus.isFinished(it) && (it.isFavorite || BookReadingStatus.progressPercentFloat(it) >= LIGHTLY_STARTED_MAX_PERCENT) }
                .map { it to if (it.isFavorite) 0.75f else 0.55f }
        }
        val abandoned = uniqueBooks.filter { isAbandonedBook(it, newestReadTimeMs, nowMs) }
        return buildTasteProfileInternal(anchors, abandoned, tokenCache, idfByTerm, usingColdStart)
    }

    /**
     * Оценивает удалённую книгу (OPDS) по совпадению автора, аннотации и языка без участия пользователя.
     */
    fun scoreExternalCandidate(
        profile: TasteProfile,
        title: String,
        authors: String,
        summary: String
    ): Float {
        if (!profile.hasStrongAnchors) return 0f

        // Строгая проверка серий:
        // 1. Не предлагать то, что пользователь и так читает (серии, которые начаты или прочитаны)
        // 2. Строго первая книга новой серии (том 1 или 0)
        val extractedSeries = SeriesRecognitionEngine.extractSeries(title)
        val volNum = extractVolumeNumber(title) ?: extractedSeries?.seriesIndex?.toInt()
        val seriesName = extractedSeries?.seriesName?.lowercase(Locale.ROOT)?.replace('ё', 'е')?.trim()

        if (seriesName != null) {
            // Если серия уже начата или прочитана — строго исключаем
            if (profile.maxFinishedSeriesIndex.containsKey(seriesName) || profile.seriesWeights.containsKey(seriesName)) {
                return 0f
            }
            // Для новой серии — строго только том 1 или 0
            if (volNum != null && volNum > 1) {
                return 0f
            }
        } else {
            // Если серия не определена, но в названии книги указан том > 1 (например, "Том 6")
            if (volNum != null && volNum > 1) {
                return 0f
            }
        }

        var score = 0f

        for (normAuthor in extractNormalizedAuthors(authors)) {
            val exactWeight = profile.authorWeights[normAuthor] ?: 0f
            if (exactWeight > 0f) {
                score = maxOf(score, 2.8f + min(1.4f, exactWeight * 0.55f))
            } else if (exactWeight < 0f) {
                score = minOf(score, maxOf(-1.6f, exactWeight * 1.4f))
            } else {
                val surname = extractSurnameToken(normAuthor)
                val surnameWeight = if (surname != null) profile.authorLastNames[surname] ?: 0f else 0f
                if (surnameWeight > 0f) {
                    score = maxOf(score, 1.4f + min(0.7f, surnameWeight * 0.35f))
                }
            }
        }

        val combinedText = "$title $summary"
        if (profile.tasteVector.isNotEmpty() && summary.isNotBlank()) {
            val tf = tokenizePlainText(combinedText)
            if (tf.isNotEmpty()) {
                val vec = buildNormalizedTfIdfVector(tf, profile.idfByTerm)
                val (cos, overlap) = cosineSimilarityWithOverlap(profile.tasteVector, vec)
                if (overlap >= 2 || cos >= 0.08f) {
                    score += cos * 4.5f
                }
            }
        }

        val extLang = inferLanguageFromText("$title $summary")
        if (extLang != null && profile.languageWeights.isNotEmpty()) {
            if (profile.languageWeights.containsKey(extLang)) {
                score += 0.35f
            } else if (profile.languageWeights.values.sum() >= 2.0f) {
                score -= 1.35f
            }
        }

        return if (profile.usingColdStartAnchors) score * 0.72f else score
    }

    /**
     * Определяет серии, где пользователь завершает (≥80%) или уже закончил том,
     * а следующий том отсутствует в локальной библиотеке.
     */
    fun findMissingNextSeriesTargets(allBooks: List<BookEntity>): List<SeriesContinuationTarget> {
        val uniqueBooks = allBooks.distinctBy { it.sha1 }
        if (uniqueBooks.isEmpty()) return emptyList()

        val bySeries = LinkedHashMap<String, MutableList<BookEntity>>()
        for (book in uniqueBooks) {
            val s = book.series?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            bySeries.getOrPut(s.lowercase(Locale.ROOT)) { ArrayList() }.add(book)
        }

        val targets = ArrayList<SeriesContinuationTarget>()
        for ((_, group) in bySeries) {
            val canonicalSeries = group.firstNotNullOfOrNull { it.series?.trim()?.takeIf { s -> s.isNotEmpty() } } ?: continue
            val existingIndices = group.mapNotNull { it.seriesIndex }.toHashSet()

            // Ищем книги серии, которые дочитываются (≥80%) или уже прочитаны недавно
            val highProgress = group
                .map { it to (if (BookReadingStatus.isFinished(it)) 100f else BookReadingStatus.progressPercentFloat(it)) }
                .filter { it.second >= 80f }
                .sortedByDescending { it.first.lastReadTime }

            if (highProgress.isEmpty()) continue
            val hasUnreadInSeries = group.any { !BookReadingStatus.isFinished(it) && BookReadingStatus.progressPercentFloat(it) < 80f }

            val topAnchor = highProgress.maxByOrNull { it.first.seriesIndex ?: 0 } ?: continue
            val anchorBook = topAnchor.first
            val nextIdx = anchorBook.seriesIndex?.let { it + 1 }

            // Если следующий номер уже есть локально — пропускаем
            if (nextIdx != null && nextIdx in existingIndices) continue
            // Если номер тома неизвестен, но уже лежит недочитанная книга серии — пропускаем
            if (nextIdx == null && hasUnreadInSeries) continue

            val authorHint = group
                .mapNotNull { it.author?.trim()?.takeIf { a -> a.isNotEmpty() && !BookDeduplicator.isUnknownAuthor(a) } }
                .firstOrNull()

            targets.add(
                SeriesContinuationTarget(
                    seriesName = canonicalSeries,
                    nextSeriesIndex = nextIdx,
                    authorHint = authorHint,
                    sourceProgressPercent = topAnchor.second
                )
            )
        }

        return targets.sortedByDescending { it.sourceProgressPercent }
    }

    fun topPreferredAuthors(allBooks: List<BookEntity>, limit: Int = 4): List<String> {
        val scores = HashMap<String, Float>()
        val display = HashMap<String, String>()
        for (book in allBooks) {
            if (!BookReadingStatus.isFinished(book) && !book.isFavorite) continue
            val raw = book.author?.trim().orEmpty()
            if (raw.isEmpty() || BookDeduplicator.isUnknownAuthor(raw)) continue
            val key = raw.lowercase(Locale.ROOT)
            val w = if (BookReadingStatus.isFinished(book)) 1.0f else 0.6f
            val fav = if (book.isFavorite) 1.5f else 1.0f
            scores[key] = (scores[key] ?: 0f) + w * fav
            display.putIfAbsent(key, raw)
        }
        return scores.entries
            .sortedByDescending { it.value }
            .take(limit)
            .mapNotNull { display[it.key] }
    }

    /**
     * Перемещает подходящие по рекомендациям книги наверх списка библиотеки без закрепления,
     * сохраняя исходный порядок сортировки для всех остальных книг.
     */
    fun prioritizeLibraryBooks(
        books: List<BookEntity>,
        snapshot: RecommendationSnapshot
    ): List<BookEntity> {
        if (books.size <= 1 || snapshot.matchedOrderBySha1.isEmpty()) return books

        val matched = ArrayList<Pair<Int, BookEntity>>()
        val rest = ArrayList<BookEntity>(books.size)

        for (book in books) {
            val rank = snapshot.matchedOrderBySha1[book.sha1]
            if (rank != null && isEligibleCandidate(book)) {
                matched.add(rank to book)
            } else {
                rest.add(book)
            }
        }

        if (matched.isEmpty()) return books
        matched.sortBy { it.first }

        val result = ArrayList<BookEntity>(books.size)
        for (pair in matched) {
            result.add(pair.second)
        }
        result.addAll(rest)
        return result
    }

    private fun buildIdfMap(
        uniqueBooks: List<BookEntity>,
        tokenCacheOut: HashMap<String, Map<String, Int>>
    ): Map<String, Float> {
        val docFreq = HashMap<String, Int>()
        var docsWithText = 0

        for (book in uniqueBooks) {
            val tf = extractDescriptionTermFreq(book)
            tokenCacheOut[book.sha1] = tf
            if (tf.isNotEmpty()) {
                docsWithText++
                for (term in tf.keys) {
                    docFreq[term] = (docFreq[term] ?: 0) + 1
                }
            }
        }

        val idfByTerm = HashMap<String, Float>(docFreq.size)
        if (docsWithText > 0) {
            val totalDocsD = docsWithText.toDouble()
            for ((term, df) in docFreq) {
                idfByTerm[term] = ln(1.0 + totalDocsD / (1.0 + df.toDouble())).toFloat()
            }
        }
        return idfByTerm
    }

    private fun buildTasteProfileInternal(
        anchors: List<Pair<BookEntity, Float>>,
        abandonedAnchors: List<BookEntity>,
        tokenCache: Map<String, Map<String, Int>>,
        idfByTerm: Map<String, Float>,
        usingColdStartAnchors: Boolean
    ): TasteProfile {
        val authorWeights = HashMap<String, Float>()
        val authorLastNames = HashMap<String, Float>()
        val seriesWeights = HashMap<String, Float>()
        val maxFinishedSeriesIndex = HashMap<String, Int>()
        val categoryWeights = HashMap<String, Float>()
        val languageWeights = HashMap<String, Float>()
        val tasteVectorRaw = HashMap<String, Float>()
        val charLengths = ArrayList<Double>()

        for ((anchor, weight) in anchors) {
            for (normAuthor in extractNormalizedAuthors(anchor.author)) {
                authorWeights[normAuthor] = (authorWeights[normAuthor] ?: 0f) + weight
                extractSurnameToken(normAuthor)?.let { surname ->
                    authorLastNames[surname] = maxOf(authorLastNames[surname] ?: 0f, weight * 0.72f)
                }
            }

            val seriesInfo = resolveSeriesInfo(anchor)
            if (seriesInfo != null) {
                val normSeries = seriesInfo.normalizedSeries
                seriesWeights[normSeries] = (seriesWeights[normSeries] ?: 0f) + weight
                seriesInfo.seriesIndex?.let { idx ->
                    maxFinishedSeriesIndex[normSeries] = maxOf(maxFinishedSeriesIndex[normSeries] ?: 0, idx)
                }
            }

            val normCategory = anchor.category.trim().lowercase(Locale.ROOT)
            if (normCategory !in GENERIC_CATEGORIES) {
                categoryWeights[normCategory] = (categoryWeights[normCategory] ?: 0f) + weight
            }

            resolveBookLanguage(anchor)?.let { lang ->
                languageWeights[lang] = (languageWeights[lang] ?: 0f) + weight
            }

            if (anchor.totalCharacters > 10_000) {
                charLengths.add(anchor.totalCharacters.toDouble())
            }

            val tf = tokenCache[anchor.sha1].orEmpty()
            if (tf.isNotEmpty()) {
                val anchorVec = buildNormalizedTfIdfVector(tf, idfByTerm)
                for ((term, value) in anchorVec) {
                    tasteVectorRaw[term] = (tasteVectorRaw[term] ?: 0f) + value * weight
                }
            }
        }

        // Ослабляем вкус по брошенным книгам, если автор/темы не защищены прочитанными книгами
        for (abandoned in abandonedAnchors) {
            for (normAuthor in extractNormalizedAuthors(abandoned.author)) {
                val current = authorWeights[normAuthor] ?: 0f
                if (current <= 0f) {
                    authorWeights[normAuthor] = current - 0.75f
                }
            }
            val tf = tokenCache[abandoned.sha1].orEmpty()
            if (tf.isNotEmpty()) {
                val vec = buildNormalizedTfIdfVector(tf, idfByTerm)
                for ((term, value) in vec) {
                    val prev = tasteVectorRaw[term] ?: 0f
                    tasteVectorRaw[term] = prev - value * 0.35f
                }
            }
        }

        // Обнуляем отрицательные веса в векторе аннотации, сохраняя положительное ядро вкуса
        val positiveTasteRaw = tasteVectorRaw.filterValues { it > 0f }
        val tasteVector = normalizeVector(positiveTasteRaw)

        val medianChars = if (charLengths.size >= 2) {
            val sorted = charLengths.sorted()
            sorted[sorted.size / 2]
        } else null

        return TasteProfile(
            authorWeights = authorWeights,
            authorLastNames = authorLastNames,
            seriesWeights = seriesWeights,
            maxFinishedSeriesIndex = maxFinishedSeriesIndex,
            categoryWeights = categoryWeights,
            languageWeights = languageWeights,
            tasteVector = tasteVector,
            idfByTerm = idfByTerm,
            medianPreferredChars = medianChars,
            hasStrongAnchors = anchors.isNotEmpty(),
            usingColdStartAnchors = usingColdStartAnchors
        )
    }

    private fun computeLengthAdjustment(totalChars: Int, medianPreferredChars: Double?): Float {
        if (medianPreferredChars == null || medianPreferredChars <= 0.0 || totalChars <= 5_000) return 0f
        val logDiff = ln(totalChars.toDouble()) - ln(medianPreferredChars)
        val gaussian = exp(-(logDiff * logDiff) / (2.0 * 0.85 * 0.85)).toFloat()
        return if (gaussian >= 0.55f) {
            0.35f * gaussian
        } else if (kotlin.math.abs(logDiff) >= 1.7) {
            -0.30f
        } else {
            0f
        }
    }

    private fun resolveBookLanguage(book: BookEntity): String? {
        val raw = book.language?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val normalized = when {
            raw.startsWith("ru") || raw == "rus" -> "ru"
            raw.startsWith("en") || raw == "eng" -> "en"
            raw.startsWith("de") || raw == "deu" || raw == "ger" -> "de"
            raw.startsWith("fr") || raw == "fra" -> "fr"
            raw.startsWith("es") || raw == "spa" -> "es"
            raw.startsWith("uk") || raw == "ukr" -> "uk"
            else -> null
        }
        if (normalized != null) return normalized
        return inferLanguageFromText("${book.title} ${book.annotation.orEmpty()}")
    }

    private fun inferLanguageFromText(text: String): String? {
        var cyr = 0
        var lat = 0
        for (ch in text) {
            when {
                ch in 'а'..'я' || ch in 'А'..'Я' || ch == 'ё' || ch == 'Ё' -> cyr++
                ch in 'a'..'z' || ch in 'A'..'Z' -> lat++
            }
        }
        val total = cyr + lat
        if (total < 6) return null
        return when {
            cyr.toFloat() / total > 0.6f -> "ru"
            lat.toFloat() / total > 0.7f -> "en"
            else -> null
        }
    }

    private fun selectDiversifiedTop(
        sortedCandidates: List<ScoredCandidate>,
        limit: Int
    ): List<BookEntity> {
        val targetLimit = min(TARGET_MAX_RECOMMENDED, limit)
        if (sortedCandidates.size <= targetLimit) {
            return sortedCandidates.map { it.book }
        }

        val picked = ArrayList<BookEntity>(targetLimit)
        val pickedSha1 = HashSet<String>(targetLimit)
        val authorCounts = HashMap<String, Int>()
        val seriesCounts = HashMap<String, Int>()
        val deferred = ArrayList<ScoredCandidate>()

        // Pass 1: Strict author diversity (max 2 per author in top 15, max 3 in total top 30)
        // and STRICT series diversity: max 1 book per series!
        for (item in sortedCandidates) {
            if (picked.size >= targetLimit) break
            val currentMaxPerAuthor = if (picked.size < 15) 2 else 3
            val authorExceeded = item.normalizedAuthors.any { (authorCounts[it] ?: 0) >= currentMaxPerAuthor }
            val seriesExceeded = item.normalizedSeries != null && (seriesCounts[item.normalizedSeries] ?: 0) >= 1

            if (!authorExceeded && !seriesExceeded) {
                picked.add(item.book)
                pickedSha1.add(item.book.sha1)
                item.normalizedAuthors.forEach { a -> authorCounts[a] = (authorCounts[a] ?: 0) + 1 }
                item.normalizedSeries?.let { s -> seriesCounts[s] = (seriesCounts[s] ?: 0) + 1 }
            } else {
                deferred.add(item)
            }
        }

        // Pass 2: Fill remaining slots from deferred if needed (relaxed author constraint max 4, series max 1)
        if (picked.size < targetLimit) {
            for (item in deferred) {
                if (picked.size >= targetLimit) break
                val authorExceeded = item.normalizedAuthors.any { (authorCounts[it] ?: 0) >= 4 }
                val seriesExceeded = item.normalizedSeries != null && (seriesCounts[item.normalizedSeries] ?: 0) >= 1
                if (!authorExceeded && !seriesExceeded && pickedSha1.add(item.book.sha1)) {
                    picked.add(item.book)
                    item.normalizedAuthors.forEach { a -> authorCounts[a] = (authorCounts[a] ?: 0) + 1 }
                    item.normalizedSeries?.let { s -> seriesCounts[s] = (seriesCounts[s] ?: 0) + 1 }
                }
            }
        }

        // Pass 3: Ultimate fallback to ensure exactly targetLimit (e.g. 30) if pool is large enough
        if (picked.size < targetLimit) {
            for (item in sortedCandidates) {
                if (picked.size >= targetLimit) break
                if (pickedSha1.add(item.book.sha1)) {
                    picked.add(item.book)
                }
            }
        }

        return picked.take(targetLimit)
    }

    private fun normalizeBookIdentity(book: BookEntity): String {
        val normTitle = BookDeduplicator.normalizeTitle(book.title)
        val normAuthor = extractNormalizedAuthors(book.author).sorted().joinToString("|")
        return "$normTitle::$normAuthor"
    }

    private fun extractNormalizedAuthors(rawAuthor: String?): Set<String> {
        val cleaned = rawAuthor?.trim().orEmpty()
        if (cleaned.isEmpty() || BookDeduplicator.isUnknownAuthor(cleaned)) return emptySet()

        val result = LinkedHashSet<String>()
        for (part in cleaned.split(AUTHOR_SPLIT_REGEX)) {
            val words = part.lowercase(Locale.ROOT)
                .replace('ё', 'е')
                .replace(NON_WORD_REGEX, " ")
                .trim()
                .split(WHITESPACE_REGEX)
                .filter { it.length >= 2 }
            if (words.isNotEmpty()) {
                result.add(words.sorted().joinToString(" "))
            }
        }
        return result
    }

    private fun extractSurnameToken(normalizedAuthor: String): String? {
        val tokens = normalizedAuthor.split(' ').filter { it.length >= 4 }
        return tokens.maxByOrNull { it.length }
    }

    private fun extractDescriptionTermFreq(book: BookEntity): Map<String, Int> {
        val combined = buildString {
            if (!book.annotation.isNullOrBlank()) {
                append(book.annotation).append(' ')
            }
            if (!book.summary.isNullOrBlank()) {
                append(book.summary)
            }
        }
        return tokenizePlainText(combined)
    }

    private fun tokenizePlainText(rawText: String): Map<String, Int> {
        if (rawText.isBlank()) return emptyMap()

        val plain = rawText
            .replace(HTML_TAG_REGEX, " ")
            .replace("&nbsp;", " ", ignoreCase = true)
            .replace("&quot;", " ", ignoreCase = true)
            .replace("&laquo;", " ", ignoreCase = true)
            .replace("&raquo;", " ", ignoreCase = true)
            .replace("&mdash;", " ", ignoreCase = true)
            .replace("&ndash;", " ", ignoreCase = true)
            .replace("&amp;", " ", ignoreCase = true)
            .lowercase(Locale.ROOT)
            .replace('ё', 'е')

        val counts = HashMap<String, Int>()
        for (rawToken in plain.split(NON_WORD_REGEX)) {
            if (rawToken.length < 3) continue
            if (rawToken.all { it.isDigit() }) continue
            if (rawToken in RU_STOP_WORDS || rawToken in EN_STOP_WORDS) continue

            val stem = stemToken(rawToken)
            if (stem.length < 3) continue
            if (stem in RU_STOP_WORDS || stem in EN_STOP_WORDS) continue
            counts[stem] = (counts[stem] ?: 0) + 1
        }
        return counts
    }

    private fun stemToken(token: String): String {
        val isCyrillic = token.any { it in 'а'..'я' }
        return if (isCyrillic) stemRussian(token) else stemEnglish(token)
    }

    private fun stemRussian(word: String): String {
        if (word.length <= 4) return word
        val suffixes = arrayOf(
            "иями", "ями", "ами", "иям", "ость", "ение", "ание", "ств",
            "ого", "его", "ому", "ему", "ыми", "ими", "ать", "ять", "ить", "еть",
            "ова", "ева", "ия", "ья", "ов", "ев", "ей", "ам", "ям", "ах", "ях",
            "ый", "ий", "ая", "яя", "ое", "ее", "ые", "ие", "ой", "ом", "ем",
            "у", "ю", "а", "я", "и", "ы", "е", "о"
        )
        for (suffix in suffixes) {
            if (word.endsWith(suffix) && word.length - suffix.length >= 3) {
                return word.substring(0, word.length - suffix.length)
            }
        }
        return word
    }

    private fun stemEnglish(word: String): String {
        if (word.length <= 4) return word
        val suffixes = arrayOf("ation", "ment", "ness", "ing", "ies", "ed", "ly", "es", "s")
        for (suffix in suffixes) {
            if (word.endsWith(suffix) && word.length - suffix.length >= 3) {
                return word.substring(0, word.length - suffix.length)
            }
        }
        return word
    }

    private fun buildNormalizedTfIdfVector(
        tf: Map<String, Int>,
        idfByTerm: Map<String, Float>
    ): Map<String, Float> {
        val weighted = HashMap<String, Float>(tf.size)
        for ((term, count) in tf) {
            val idf = idfByTerm[term] ?: continue
            val tfLog = (1.0 + ln(count.toDouble())).toFloat()
            weighted[term] = tfLog * idf
        }
        return normalizeVector(weighted)
    }

    private fun normalizeVector(vec: Map<String, Float>): Map<String, Float> {
        if (vec.isEmpty()) return emptyMap()
        var sumSq = 0.0
        for (v in vec.values) {
            sumSq += v.toDouble() * v.toDouble()
        }
        val norm = sqrt(sumSq).toFloat()
        if (norm <= 1e-6f) return emptyMap()
        val out = HashMap<String, Float>(vec.size)
        for ((k, v) in vec) {
            out[k] = v / norm
        }
        return out
    }

    private fun cosineSimilarityWithOverlap(
        a: Map<String, Float>,
        b: Map<String, Float>
    ): Pair<Float, Int> {
        if (a.isEmpty() || b.isEmpty()) return 0f to 0
        val (small, large) = if (a.size <= b.size) a to b else b to a
        var dot = 0f
        var overlap = 0
        for ((k, v) in small) {
            val other = large[k]
            if (other != null) {
                dot += v * other
                overlap++
            }
        }
        return dot to overlap
    }
}
