package com.nightread.app.data

import java.io.File
import java.util.Locale

/**
 * Централизованный детектор и объединитель дубликатов книг.
 *
 * Выявляет одинаковые книги даже при разных SHA-1, разных форматах (.fb2, .fb2.zip, .epub, .fb3, .mobi)
 * и расположении в разных папках, при этом защищает от ложного склеивания разных томов/частей одной серии.
 */
object BookDeduplicator {

    enum class MatchReason {
        SHA1,
        TITLE_AND_AUTHOR,
        AUTHOR_AND_SERIES_INDEX,
        TITLE_AND_SECONDARY_SIGNAL,
        AUTHOR_AND_ANNOTATION,
        EXACT_SIZE_AND_FILENAME
    }

    data class MatchResult(
        val existing: BookEntity,
        val reason: MatchReason
    )

    private val BOOK_EXT_REGEX = Regex(
        "\\.(?:fb2\\.zip|fb3\\.zip|fb2|fb3|epub|mobi|azw3|azw|fbz|zip)$",
        RegexOption.IGNORE_CASE
    )
    private val COPY_SUFFIX_REGEX = Regex(
        "(?:\\s*(?:\\(\\d+\\)|\\[\\d+\\]|\\((?:копия|copy|fb2|epub|fb3|mobi|azw3|ocr|fixed|new|испр\\.?|ред\\.?|v\\d+)\\)|\\[(?:копия|copy|fb2|epub|fb3|mobi|azw3|ocr|fixed|new|испр\\.?|ред\\.?|v\\d+)\\]|[_\\-\\s]+(?:copy|копия)))+$",
        RegexOption.IGNORE_CASE
    )
    private val NON_ALNUM_REGEX = Regex("[^\\p{L}\\p{Nd}]+")
    private val DIGITS_REGEX = Regex("\\d+")
    private val GENERIC_VOLUME_TITLE_REGEX = Regex(
        "^(?:том|книга|часть|глава|выпуск|серия|сборник|эпизод|файл|book|vol|volume|part|chapter|tome|episode)\\s*\\d+$"
    )

    private val UNKNOWN_AUTHORS = setOf(
        "",
        "неизвестен",
        "неизвестный",
        "неизвестный автор",
        "автор неизвестен",
        "без автора",
        "unknown",
        "unknown author",
        "no author",
        "anonymous",
        "n a",
        "na",
        "none",
        "null"
    )

    fun normalizeTitle(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var s = raw.trim().lowercase(Locale.ROOT).replace('ё', 'е')
        s = BOOK_EXT_REGEX.replace(s, "")
        s = COPY_SUFFIX_REGEX.replace(s, "")
        s = NON_ALNUM_REGEX.replace(s, " ").trim()
        return s
    }

    fun normalizeSeries(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return NON_ALNUM_REGEX.replace(
            raw.trim().lowercase(Locale.ROOT).replace('ё', 'е'),
            " "
        ).trim()
    }

    fun normalizeAuthorRaw(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val cleaned = NON_ALNUM_REGEX.replace(
            raw.trim().lowercase(Locale.ROOT).replace('ё', 'е'),
            " "
        ).trim()
        return if (cleaned in UNKNOWN_AUTHORS) "" else cleaned
    }

    fun isUnknownAuthor(raw: String?): Boolean = normalizeAuthorRaw(raw).isEmpty()

    fun extractAuthorTokens(raw: String?): List<String> {
        val norm = normalizeAuthorRaw(raw)
        if (norm.isEmpty()) return emptyList()
        return norm.split(' ').filter { it.isNotEmpty() }.distinct()
    }

    fun canonicalAuthorKey(raw: String?): String {
        val tokens = extractAuthorTokens(raw)
        if (tokens.isEmpty()) return ""
        return tokens.sorted().joinToString(" ")
    }

    /**
     * Сравнивает имена авторов с учётом:
     * - перестановки имени и фамилии ("Лев Толстой" == "Толстой Лев")
     * - отчества ("Лев Толстой" == "Лев Николаевич Толстой")
     * - инициалов ("Л. Н. Толстой" / "Л. Толстой" == "Лев Николаевич Толстой")
     * - буквы ё/е и пунктуации
     *
     * Не склеивает совпадение одной только фамилии без имени/инициала ("Лев Толстой" != "Алексей Толстой").
     */
    fun authorsMatch(authorA: String?, authorB: String?): Boolean {
        val tokensA = extractAuthorTokens(authorA)
        val tokensB = extractAuthorTokens(authorB)
        if (tokensA.isEmpty() || tokensB.isEmpty()) return false

        val sortedA = tokensA.sorted()
        val sortedB = tokensB.sorted()
        if (sortedA == sortedB) return true

        val (shorter, longer) = if (tokensA.size <= tokensB.size) tokensA to tokensB else tokensB to tokensA
        val longerSet = longer.toHashSet()

        // Все токены короткой формы (>= 2 полных слов) входят в длинную форму (например, без отчества)
        if (shorter.size >= 2 && shorter.all { it.length >= 2 && it in longerSet }) {
            return true
        }

        // Проверка совпадения по фамилии (полное слово >= 3 символов) + инициалам/имени
        val sharedFullWords = shorter.filter { it.length >= 3 && it in longerSet }
        if (sharedFullWords.isEmpty()) return false

        val remainingShorter = shorter.filter { it !in sharedFullWords }
        if (remainingShorter.isEmpty()) {
            // Только одно общее слово (например, одна фамилия "Толстой" против "Лев Толстой") —
            // рискованно склеивать однофамильцев, если нет хотя бы 2 общих слов
            return sharedFullWords.size >= 2
        }

        val remainingLonger = longer.filter { it !in sharedFullWords }.toMutableList()
        if (remainingLonger.isEmpty()) return false

        for (token in remainingShorter) {
            val exactIdx = remainingLonger.indexOfFirst { it == token }
            if (exactIdx >= 0) {
                remainingLonger.removeAt(exactIdx)
                continue
            }
            if (token.length == 1) {
                val initChar = token[0]
                val prefixIdx = remainingLonger.indexOfFirst { it.startsWith(initChar) }
                if (prefixIdx >= 0) {
                    remainingLonger.removeAt(prefixIdx)
                    continue
                }
                return false
            } else {
                // Может быть инициал в длинной форме (например, "л н толстой" vs "лев толстой")
                val initIdx = remainingLonger.indexOfFirst { it.length == 1 && token.startsWith(it[0]) }
                if (initIdx >= 0) {
                    remainingLonger.removeAt(initIdx)
                    continue
                }
                return false
            }
        }
        return true
    }

    /**
     * Удаляет из нормализованного названия токены автора (например, "Толстой Война и мир" -> "война и мир").
     */
    fun stripAuthorFromTitle(title: String?, author: String?): String {
        val normTitle = normalizeTitle(title)
        if (normTitle.isEmpty()) return ""
        val authorTokens = extractAuthorTokens(author).filter { it.length >= 2 }.toHashSet()
        if (authorTokens.isEmpty()) return normTitle
        val titleTokens = normTitle.split(' ').filter { it.isNotEmpty() }
        val filtered = titleTokens.filter { it !in authorTokens }
        return if (filtered.isEmpty()) normTitle else filtered.joinToString(" ")
    }

    fun normalizeFilenameStem(filePath: String?): String {
        if (filePath.isNullOrBlank()) return ""
        val fileName = filePath.substringAfterLast('/').substringAfterLast('\\')
        return normalizeTitle(fileName)
    }

    fun normalizeAnnotationPrefix(annotation: String?): String {
        if (annotation.isNullOrBlank()) return ""
        val cleaned = NON_ALNUM_REGEX.replace(
            annotation.trim().lowercase(Locale.ROOT).replace('ё', 'е'),
            " "
        ).trim()
        return if (cleaned.length >= 40) cleaned.take(120) else ""
    }

    private fun extractNumbersSignature(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        return DIGITS_REGEX.findAll(text).map { it.value.trimStart('0').ifEmpty { "0" } }.toList()
    }

    /**
     * Защищает от ложного склеивания числовых или шаблонных названий/имён файлов
     * вроде "18", "07 18", "Том 1", "Книга 2", "Часть 3".
     */
    fun isGenericOrNumericTitle(normalized: String): Boolean {
        if (normalized.isBlank()) return true
        val letterCount = normalized.count { it.isLetter() }
        if (letterCount < 3) return true
        return GENERIC_VOLUME_TITLE_REGEX.matches(normalized)
    }

    fun matchReasonLabel(reason: MatchReason): String = when (reason) {
        MatchReason.SHA1 -> "Одинаковое содержимое (SHA-1)"
        MatchReason.TITLE_AND_AUTHOR -> "Одинаковые название и автор"
        MatchReason.AUTHOR_AND_SERIES_INDEX -> "Одинаковые автор, серия и номер"
        MatchReason.AUTHOR_AND_ANNOTATION -> "Одинаковые автор и аннотация"
        MatchReason.TITLE_AND_SECONDARY_SIGNAL -> "Одинаковое название и метаданные"
        MatchReason.EXACT_SIZE_AND_FILENAME -> "Одинаковые имя файла и размер"
    }

    /**
     * Проверяет, являются ли две записи одной и той же книгой.
     * Возвращает причину совпадения или null, если книги разные.
     */
    fun matchReason(candidate: BookEntity, existing: BookEntity): MatchReason? {
        // 1. Точное совпадение SHA-1
        if (candidate.sha1.isNotBlank() && candidate.sha1 == existing.sha1) {
            return MatchReason.SHA1
        }

        // Защита от склеивания разных томов одной серии
        if (candidate.seriesIndex != null && existing.seriesIndex != null &&
            candidate.seriesIndex != existing.seriesIndex
        ) {
            return null
        }

        val titleA = normalizeTitle(candidate.title)
        val titleB = normalizeTitle(existing.title)
        val sameAuthor = authorsMatch(candidate.author, existing.author)

        // 2. Основное правило: одинаковые нормализованные название и автор (разные SHA-1 / разные папки / разные форматы)
        if (titleA.length >= 2 && titleA == titleB && sameAuthor) {
            return MatchReason.TITLE_AND_AUTHOR
        }

        // 3. Одинаковый автор + название после удаления имени автора из заголовка совпадает
        if (sameAuthor) {
            val strippedA = stripAuthorFromTitle(candidate.title, candidate.author)
            val strippedB = stripAuthorFromTitle(existing.title, existing.author)
            if (strippedA.length >= 3 && strippedA == strippedB &&
                extractNumbersSignature(strippedA) == extractNumbersSignature(strippedB)
            ) {
                return MatchReason.TITLE_AND_AUTHOR
            }
        }

        // 4. Одинаковый автор + одинаковая серия и номер в серии (> 0) + пересечение названий без конфликта номеров
        val seriesA = normalizeSeries(candidate.series)
        val seriesB = normalizeSeries(existing.series)
        if (sameAuthor && seriesA.length >= 3 && seriesA == seriesB &&
            candidate.seriesIndex != null && candidate.seriesIndex > 0 &&
            candidate.seriesIndex == existing.seriesIndex
        ) {
            val shorterLen = minOf(titleA.length, titleB.length)
            if (shorterLen >= 3 &&
                (titleA == titleB || titleA.contains(titleB) || titleB.contains(titleA)) &&
                extractNumbersSignature(titleA) == extractNumbersSignature(titleB)
            ) {
                return MatchReason.AUTHOR_AND_SERIES_INDEX
            }
        }

        val annA = normalizeAnnotationPrefix(candidate.annotation)
        val annB = normalizeAnnotationPrefix(existing.annotation)

        // 5. Одинаковый автор + совпадающая аннотация + близкие названия без конфликта номеров
        if (sameAuthor && annA.length >= 60 && annA == annB) {
            val shorterLen = minOf(titleA.length, titleB.length)
            val longerLen = maxOf(titleA.length, titleB.length)
            if (shorterLen >= 4 &&
                (titleA == titleB || ((titleA.contains(titleB) || titleB.contains(titleA)) && shorterLen * 10 >= longerLen * 7)) &&
                extractNumbersSignature(titleA) == extractNumbersSignature(titleB)
            ) {
                return MatchReason.AUTHOR_AND_ANNOTATION
            }
        }

        val stemA = normalizeFilenameStem(candidate.filePath)
        val stemB = normalizeFilenameStem(existing.filePath)

        // 6. Если автор у одной или обеих книг не указан ("Неизвестен"), но название осмысленное и совпадает —
        // подтверждаем дополнительной проверкой (имя файла / размер / аннотация / серия / объём текста)
        val hasUnknownAuthor = isUnknownAuthor(candidate.author) || isUnknownAuthor(existing.author)
        if (hasUnknownAuthor && titleA.length >= 4 && titleA == titleB && !isGenericOrNumericTitle(titleA)) {
            val sameStem = stemA.length >= 4 && stemA == stemB && !isGenericOrNumericTitle(stemA)
            val exactSize = candidate.fileSize > 1024L && candidate.fileSize == existing.fileSize
            val sameAnn = annA.length >= 40 && annA == annB
            val sameSeriesAndIdx = seriesA.length >= 3 && seriesA == seriesB &&
                candidate.seriesIndex != null && candidate.seriesIndex > 0 &&
                candidate.seriesIndex == existing.seriesIndex
            val similarCharCount = candidate.totalCharacters > 500 && existing.totalCharacters > 500 &&
                kotlin.math.abs(candidate.totalCharacters - existing.totalCharacters) <=
                maxOf(candidate.totalCharacters, existing.totalCharacters) * 0.02

            if (sameStem || exactSize || sameAnn || sameSeriesAndIdx || similarCharCount) {
                return MatchReason.TITLE_AND_SECONDARY_SIGNAL
            }
        }

        // 7. Дополнительная проверка: точное совпадение размера файла (>1 КБ) и осмысленного имени файла
        // Поймает дубликат в другой папке, даже если у одной из копий сломался парсинг метаданных
        if (candidate.fileSize > 1024L && candidate.fileSize == existing.fileSize &&
            stemA.length >= 4 && stemA == stemB && !isGenericOrNumericTitle(stemA) &&
            (sameAuthor || hasUnknownAuthor)
        ) {
            return MatchReason.EXACT_SIZE_AND_FILENAME
        }

        return null
    }

    fun findDuplicate(candidate: BookEntity, existingBooks: Collection<BookEntity>): MatchResult? {
        for (existing in existingBooks) {
            val reason = matchReason(candidate, existing)
            if (reason != null) {
                return MatchResult(existing, reason)
            }
        }
        return null
    }

    /**
     * Объединяет метаданные входящего дубликата с существующей записью в БД,
     * всегда сохраняя primary key (sha1), прогресс чтения, избранное и валидный путь к файлу.
     */
    fun mergeDuplicate(existing: BookEntity, incoming: BookEntity): BookEntity {
        val existingFileValid = isFileValid(existing.filePath)
        val incomingFileValid = isFileValid(incoming.filePath)

        val chosenFilePath = when {
            existingFileValid -> existing.filePath
            incomingFileValid -> incoming.filePath
            !existing.filePath.isNullOrBlank() -> existing.filePath
            else -> incoming.filePath
        }
        val chosenFileSize = when {
            existingFileValid && existing.fileSize > 0L -> existing.fileSize
            !existingFileValid && incomingFileValid && incoming.fileSize > 0L -> incoming.fileSize
            existing.fileSize > 0L -> existing.fileSize
            else -> incoming.fileSize
        }

        val existingCoverValid = isFileValid(existing.coverPath)
        val incomingCoverValid = isFileValid(incoming.coverPath)
        val chosenCoverPath = when {
            existingCoverValid -> existing.coverPath
            incomingCoverValid -> incoming.coverPath
            else -> existing.coverPath ?: incoming.coverPath
        }

        val chosenAuthor = if (!isUnknownAuthor(existing.author)) {
            existing.author
        } else if (!isUnknownAuthor(incoming.author)) {
            incoming.author
        } else {
            existing.author ?: incoming.author
        }

        val useIncomingProgress =
            (incoming.lastReadTime > existing.lastReadTime && (incoming.currentProgressChar > 0 || incoming.currentPageIndex > 0)) ||
            (existing.lastReadTime == 0L && existing.currentProgressChar == 0 && existing.currentPageIndex == 0 &&
                (incoming.currentProgressChar > 0 || incoming.currentPageIndex > 0 || incoming.lastReadTime > 0L))

        val chosenProgressChar = if (useIncomingProgress) incoming.currentProgressChar else existing.currentProgressChar
        val chosenPageIndex = if (useIncomingProgress) incoming.currentPageIndex else existing.currentPageIndex
        val chosenLastReadTime = maxOf(existing.lastReadTime, incoming.lastReadTime)
        val chosenTotalChars = when {
            useIncomingProgress && incoming.totalCharacters > 0 -> incoming.totalCharacters
            existing.totalCharacters > 0 -> existing.totalCharacters
            else -> incoming.totalCharacters
        }

        return existing.copy(
            sha1 = existing.sha1,
            title = existing.title.ifBlank { incoming.title },
            author = chosenAuthor,
            filePath = chosenFilePath,
            fileSize = chosenFileSize,
            coverPath = chosenCoverPath,
            series = existing.series?.takeIf { it.isNotBlank() } ?: incoming.series,
            seriesIndex = existing.seriesIndex ?: incoming.seriesIndex,
            language = existing.language?.takeIf { it.isNotBlank() && !it.equals("unknown", true) }
                ?: incoming.language,
            annotation = existing.annotation?.takeIf { it.isNotBlank() } ?: incoming.annotation,
            review = existing.review?.takeIf { it.isNotBlank() } ?: incoming.review,
            summary = existing.summary?.takeIf { it.isNotBlank() } ?: incoming.summary,
            characters = existing.characters?.takeIf { it.isNotBlank() } ?: incoming.characters,
            chapterDescriptions = existing.chapterDescriptions?.takeIf { it.isNotBlank() } ?: incoming.chapterDescriptions,
            tags = existing.tags?.takeIf { it.isNotBlank() } ?: incoming.tags,
            currentProgressChar = chosenProgressChar,
            currentPageIndex = chosenPageIndex,
            totalCharacters = chosenTotalChars,
            lastReadTime = chosenLastReadTime,
            isFavorite = existing.isFavorite || incoming.isFavorite,
            isWantToRead = existing.isWantToRead || incoming.isWantToRead,
            dateAdded = minOf(existing.dateAdded, incoming.dateAdded)
        )
    }

    /**
     * Оценка «ценности» записи при дедупликации уже существующих строк в БД.
     * Всегда предпочитает запись с прогрессом чтения, избранным, существующим файлом и обложкой.
     */
    fun survivorScore(book: BookEntity): Int {
        var score = 0
        if (book.currentProgressChar > 0 || book.currentPageIndex > 0) score += 100
        if (book.lastReadTime > 0L) score += 50
        if (book.isFavorite) score += 30
        if (book.isWantToRead) score += 20
        if (isFileValid(book.filePath)) {
            score += 40
            val lower = book.filePath!!.lowercase(Locale.ROOT)
            if (lower.contains("/books/")) score += 10
        }
        if (isFileValid(book.coverPath)) score += 15
        if (!isUnknownAuthor(book.author)) score += 10
        if (!book.annotation.isNullOrBlank()) score += 5
        if (!book.series.isNullOrBlank()) score += 3
        return score
    }

    private fun isFileValid(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        return try {
            val f = File(path)
            f.exists() && f.isFile && f.length() > 0L
        } catch (_: Throwable) {
            false
        }
    }
}

/**
 * Быстрый индексированный поисковик дубликатов (O(1) в среднем на каждую книгу)
 * для пакетного сканирования и дедупликации большой библиотеки.
 */
class BookDeduplicationIndex(initialBooks: Collection<BookEntity> = emptyList()) {
    private val bySha1 = HashMap<String, BookEntity>(initialBooks.size * 2)
    private val byNormTitle = HashMap<String, MutableList<BookEntity>>()
    private val byStrippedTitle = HashMap<String, MutableList<BookEntity>>()
    private val bySeriesKey = HashMap<String, MutableList<BookEntity>>()
    private val byAnnotation60 = HashMap<String, MutableList<BookEntity>>()
    private val bySizeAndStem = HashMap<String, MutableList<BookEntity>>()

    init {
        for (book in initialBooks) {
            addOrUpdate(book)
        }
    }

    fun addOrUpdate(book: BookEntity) {
        if (book.sha1.isNotBlank()) {
            bySha1[book.sha1] = book
        }
        val normTitle = BookDeduplicator.normalizeTitle(book.title)
        if (normTitle.length >= 2) {
            putUnique(byNormTitle, normTitle, book)
        }
        val stripped = BookDeduplicator.stripAuthorFromTitle(book.title, book.author)
        if (stripped.length >= 3 && stripped != normTitle) {
            putUnique(byStrippedTitle, stripped, book)
        }
        val normSeries = BookDeduplicator.normalizeSeries(book.series)
        if (normSeries.length >= 3 && book.seriesIndex != null) {
            putUnique(bySeriesKey, "$normSeries#${book.seriesIndex}", book)
        }
        val annPrefix = BookDeduplicator.normalizeAnnotationPrefix(book.annotation)
        if (annPrefix.length >= 60) {
            putUnique(byAnnotation60, annPrefix.take(60), book)
        }
        val stem = BookDeduplicator.normalizeFilenameStem(book.filePath)
        if (book.fileSize > 1024L && stem.length >= 4) {
            putUnique(bySizeAndStem, "${book.fileSize}|$stem", book)
        }
    }

    fun findDuplicate(candidate: BookEntity): BookDeduplicator.MatchResult? {
        if (candidate.sha1.isNotBlank()) {
            val exact = bySha1[candidate.sha1]
            if (exact != null) {
                return BookDeduplicator.MatchResult(exact, BookDeduplicator.MatchReason.SHA1)
            }
        }

        val checkedSha1s = HashSet<String>(8)
        val buckets = ArrayList<List<BookEntity>>(6)

        val normTitle = BookDeduplicator.normalizeTitle(candidate.title)
        if (normTitle.length >= 2) {
            byNormTitle[normTitle]?.let { buckets.add(it) }
            byStrippedTitle[normTitle]?.let { buckets.add(it) }
        }
        val stripped = BookDeduplicator.stripAuthorFromTitle(candidate.title, candidate.author)
        if (stripped.length >= 3) {
            byNormTitle[stripped]?.let { buckets.add(it) }
            byStrippedTitle[stripped]?.let { buckets.add(it) }
        }
        val normSeries = BookDeduplicator.normalizeSeries(candidate.series)
        if (normSeries.length >= 3 && candidate.seriesIndex != null) {
            bySeriesKey["$normSeries#${candidate.seriesIndex}"]?.let { buckets.add(it) }
        }
        val annPrefix = BookDeduplicator.normalizeAnnotationPrefix(candidate.annotation)
        if (annPrefix.length >= 60) {
            byAnnotation60[annPrefix.take(60)]?.let { buckets.add(it) }
        }
        val stem = BookDeduplicator.normalizeFilenameStem(candidate.filePath)
        if (candidate.fileSize > 1024L && stem.length >= 4) {
            bySizeAndStem["${candidate.fileSize}|$stem"]?.let { buckets.add(it) }
        }

        for (bucket in buckets) {
            for (existing in bucket) {
                if (!checkedSha1s.add(existing.sha1)) continue
                val reason = BookDeduplicator.matchReason(candidate, existing)
                if (reason != null) {
                    return BookDeduplicator.MatchResult(existing, reason)
                }
            }
        }
        return null
    }

    private fun putUnique(
        map: HashMap<String, MutableList<BookEntity>>,
        key: String,
        book: BookEntity
    ) {
        val list = map.getOrPut(key) { ArrayList(2) }
        val idx = list.indexOfFirst { it.sha1 == book.sha1 }
        if (idx >= 0) {
            list[idx] = book
        } else {
            list.add(book)
        }
    }
}
