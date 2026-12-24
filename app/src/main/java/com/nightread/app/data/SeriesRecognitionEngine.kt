package com.nightread.app.data

import java.util.Locale
import java.util.regex.Pattern

object SeriesRecognitionEngine {

    data class SeriesMatch(
        val seriesName: String,
        val seriesIndex: Float?
    )

    private data class SeriesRule(
        val pattern: Pattern,
        val allowRoman: Boolean
    )

    private const val FLAGS = Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
    private const val VOL_KW = "(?:book|volume|vol\\.?|part|no\\.?|том|т\\.?|книга|кн\\.?|часть|ч\\.?|выпуск|вып\\.?|номер|№)"
    private const val NUM_OR_ROMAN = "([0-9]+(?:\\.[0-9]+)?|[IVXL]{1,7})"

    private val SERIES_RULES = listOf(
        // e.g. "Название (Серия #3)", "Название [Серия, кн. 2]", "Название (Серия — Том IV)"
        SeriesRule(
            Pattern.compile(
                "[\\(\\[]\\s*([^\\(\\)\\[\\]]{2,}?)(?:\\s*[,:\\-–—#№]\\s*|\\s+$VOL_KW\\s*#?\\s*)$NUM_OR_ROMAN\\s*[\\)\\]]$",
                FLAGS
            ),
            allowRoman = true
        ),
        // e.g. "Series Name Book 3", "Серия. Том II", "Хроники Дюны — Книга 1: Дюна", "Ведьмак. Том IV — Крещение огнём"
        SeriesRule(
            Pattern.compile(
                "^(.*?)\\s*[,.:\\-–—]?\\s+$VOL_KW\\s*#?\\s*$NUM_OR_ROMAN(?:\\s*[:.\\-–—]+\\s+.{2,})?$",
                FLAGS
            ),
            allowRoman = true
        ),
        // e.g. "Ведьмак #3: Кровь эльфов", "Метро № 2 — Станция"
        SeriesRule(
            Pattern.compile(
                "^(.*?)\\s*[#№]\\s*([0-9]+(?:\\.[0-9]+)?)\\s*[:.\\-–—]+\\s+.{2,}$",
                FLAGS
            ),
            allowRoman = false
        ),
        // e.g. "Series Name [кн. III]", "Series Name (том 2)"
        SeriesRule(
            Pattern.compile(
                "^(.*?)\\s*[\\(\\[]$VOL_KW\\s*#?\\s*$NUM_OR_ROMAN[\\)\\]]$",
                FLAGS
            ),
            allowRoman = true
        ),
        // e.g. "Series Name (3)", "Foundation [IV]" (single-letter Roman without keyword ignored to avoid initials)
        SeriesRule(
            Pattern.compile(
                "^(.*?)\\s*[\\(\\[]#?([0-9]+(?:\\.[0-9]+)?|II|III|IV|VI|VII|VIII|IX|X[IVXL]*)[\\)\\]]$",
                FLAGS
            ),
            allowRoman = true
        ),
        // e.g. "Series Name - 03", "Series Name #3", "Series Name №3"
        SeriesRule(
            Pattern.compile(
                "^(.*?)\\s*(?:[-–—#№])\\s*([0-9]+(?:\\.[0-9]+)?)$",
                FLAGS
            ),
            allowRoman = false
        )
    )

    private val TRAILING_TAG_REGEX = Regex(
        "(?:\\s*(?:\\[(?:fb2|fb3|epub|mobi|azw3|azw|zip|fbz|pdf|djvu|txt|ocr|fixed|new|ru|en|\\d{4})\\]|\\((?:fb2|fb3|epub|mobi|azw3|azw|zip|fbz|pdf|djvu|txt|ocr|fixed|new|ru|en|\\d{4})\\)))+$",
        RegexOption.IGNORE_CASE
    )
    private val MULTI_SPACE_REGEX = Regex("\\s+")
    private val TRAILING_PUNCT_REGEX = Regex("[-–—:.,;№#]+$")
    private val VALID_ROMAN_REGEX = Regex("^(?:XL|X{0,3})(?:IX|IV|V?I{0,3})$")
    private val GENERIC_SERIES_WORDS = setOf(
        "книга", "том", "часть", "выпуск", "глава", "серия", "цикл",
        "book", "volume", "vol", "part", "series", "chapter", "no", "number"
    )

    fun extractSeries(title: String, filename: String? = null): SeriesMatch? {
        val candidates = listOfNotNull(
            stripTrailingFormatTags(title.trim()),
            filename?.substringBeforeLast('.')?.replace('_', ' ')?.trim()?.let(::stripTrailingFormatTags)
        )
        for (candidate in candidates) {
            if (candidate.isBlank()) continue
            for (rule in SERIES_RULES) {
                val matcher = rule.pattern.matcher(candidate)
                if (matcher.find()) {
                    val rawName = matcher.group(1)?.trim() ?: continue
                    val rawNum = matcher.group(2)?.trim() ?: continue
                    val index = parseIndex(rawNum, rule.allowRoman) ?: continue
                    if (isLikelyYear(index)) continue
                    val cleaned = cleanSeriesName(rawName)
                    if (cleaned.length >= 2 && cleaned.lowercase(Locale.ROOT) !in GENERIC_SERIES_WORDS) {
                        return SeriesMatch(
                            seriesName = cleaned,
                            seriesIndex = index
                        )
                    }
                }
            }
        }
        return null
    }

    private fun stripTrailingFormatTags(raw: String): String {
        return raw.replace(TRAILING_TAG_REGEX, "").trim()
    }

    private fun parseIndex(raw: String, allowRoman: Boolean): Float? {
        raw.toFloatOrNull()?.let { value ->
            return if (value >= 0f) value else null
        }
        if (!allowRoman) return null
        val upper = raw.uppercase(Locale.US)
        if (upper.isEmpty() || !VALID_ROMAN_REGEX.matches(upper)) return null
        var total = 0
        var prev = 0
        for (i in upper.length - 1 downTo 0) {
            val v = when (upper[i]) {
                'I' -> 1
                'V' -> 5
                'X' -> 10
                'L' -> 50
                else -> return null
            }
            if (v < prev) total -= v else total += v
            prev = v
        }
        return if (total in 1..49) total.toFloat() else null
    }

    private fun isLikelyYear(index: Float): Boolean {
        val intVal = index.toInt()
        return index == intVal.toFloat() && intVal in 1800..2100
    }

    private fun cleanSeriesName(name: String): String {
        return name
            .replace('_', ' ')
            .replace(MULTI_SPACE_REGEX, " ")
            .replace(TRAILING_PUNCT_REGEX, "")
            .trim()
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
    }

    data class SeriesUpdate(
        val series: String?,
        val seriesIndex: Int?
    )

    fun resolveMissingSeries(
        title: String,
        filePath: String?,
        existingSeries: String?,
        existingSeriesIndex: Int?,
        fallbackFileName: String? = null
    ): SeriesUpdate? {
        if (!existingSeries.isNullOrBlank() && existingSeriesIndex != null) return null
        val fileNameCandidate = filePath?.substringAfterLast('/')?.substringAfterLast('\\')
        val match = extractSeries(title, fileNameCandidate)
            ?: if (!fallbackFileName.isNullOrBlank() && fallbackFileName != fileNameCandidate) {
                extractSeries(title, fallbackFileName)
            } else {
                null
            }
            ?: return null

        if (existingSeries.isNullOrBlank()) {
            return SeriesUpdate(
                series = match.seriesName,
                seriesIndex = match.seriesIndex?.toInt()
            )
        }

        if (existingSeriesIndex == null && match.seriesIndex != null) {
            val existingNorm = BookDeduplicator.normalizeSeries(existingSeries)
            val matchedNorm = BookDeduplicator.normalizeSeries(match.seriesName)
            if (existingNorm.isNotEmpty() && existingNorm == matchedNorm) {
                return SeriesUpdate(
                    series = existingSeries,
                    seriesIndex = match.seriesIndex.toInt()
                )
            }
        }
        return null
    }

    fun applyAutoSeries(book: BookEntity, fallbackFileName: String? = null): BookEntity {
        val update = resolveMissingSeries(
            title = book.title,
            filePath = book.filePath,
            existingSeries = book.series,
            existingSeriesIndex = book.seriesIndex,
            fallbackFileName = fallbackFileName
        ) ?: return book
        return book.copy(
            series = update.series,
            seriesIndex = update.seriesIndex
        )
    }
}
