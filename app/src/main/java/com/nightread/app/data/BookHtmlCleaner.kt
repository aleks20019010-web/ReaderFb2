package com.nightread.app.data

object BookHtmlCleaner {

    const val RICH_CACHE_SUFFIX = ".rich.v3.content"
    val LEGACY_CACHE_SUFFIXES = arrayOf(".rich.content", ".rich.v2.content")

    private val HTML_TAGS_DETECT_REGEX = Regex(
        "<(?:p|div|br|h[1-6]|html|body|span|section|blockquote|li|tr)\\b",
        RegexOption.IGNORE_CASE
    )
    private val NR_IMG_PLACEHOLDER_REGEX = Regex("\\[\\[NR_IMG:[^\\]]+\\]\\]")
    private val TRAILING_SPACES_BEFORE_NEWLINE_REGEX = Regex("[ \\t]+\\n")
    private val LEADING_SPACES_AFTER_NEWLINE_REGEX = Regex("\\n[ \\t]+")
    private val EXCESS_NEWLINES_REGEX = Regex("\\n{3,}")

    private val IMG_TAG_REGEX = Regex(
        "<img\\b([^>]*)/?>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val SRC_ATTR_REGEX = Regex("""\bsrc\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val ALT_ATTR_REGEX = Regex("""\balt\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE)

    private val ANCHOR_TAG_REGEX = Regex(
        "<a\\b([^>]*)>(.*?)</a>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val HREF_ATTR_REGEX = Regex("""\bhref\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val CLASS_ATTR_REGEX = Regex("""\bclass\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val INNER_ANCHOR_STRIP_REGEX = Regex(
        "<(?!/?(?:sup|sub|b|i|span)\\b)[^>]*>",
        RegexOption.IGNORE_CASE
    )
    private val MULTI_SPACE_REGEX = Regex("\\s+")

    private val SCRIPT_TAG_REGEX = Regex(
        "<script[^>]*>.*?</script>",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )
    private val STYLE_TAG_REGEX = Regex(
        "<style[^>]*>.*?</style>",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )
    private val HEADING_1_3_REGEX = Regex(
        "<h[1-3][^>]*>(.*?)</h[1-3]>",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )
    private val ANY_TAG_REGEX = Regex("<[^>]*>")
    private val BR_TAG_REGEX = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
    private val BLOCK_CLOSE_TAG_REGEX = Regex(
        "</(?:p|div|li|blockquote|section|tr|h[4-6])>",
        RegexOption.IGNORE_CASE
    )
    private val BOLD_OPEN_REGEX = Regex("<(?:strong|b)\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val BOLD_CLOSE_REGEX = Regex("</(?:strong|b)>", RegexOption.IGNORE_CASE)
    private val ITALIC_OPEN_REGEX = Regex("<(?:em|i)\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val ITALIC_CLOSE_REGEX = Regex("</(?:em|i)>", RegexOption.IGNORE_CASE)
    private val UNDERLINE_OPEN_REGEX = Regex("<u\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val UNDERLINE_CLOSE_REGEX = Regex("</u>", RegexOption.IGNORE_CASE)
    private val STRIKE_OPEN_REGEX = Regex("<(?:s|del|strike)\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val STRIKE_CLOSE_REGEX = Regex("</(?:s|del|strike)>", RegexOption.IGNORE_CASE)
    private val INLINE_TAG_OPEN_REGEX = Regex("<(sup|sub|code)\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val STRIP_UNSAFE_HTML_REGEX = Regex(
        "<(?!/?(?:b|i|u|s|sup|sub|code)\\b)[^>]*>",
        RegexOption.IGNORE_CASE
    )
    private val SAFE_STASH_TOKEN_REGEX = Regex("@@NR_SAFE_(\\d+)@@")

    private fun decodeBasicEntities(input: String): String {
        if (!input.contains('&')) return input
        return input
            .replace("&nbsp;", " ")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
            .replace("&laquo;", "«")
            .replace("&raquo;", "»")
            .replace("&hellip;", "…")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
    }

    fun cleanHtmlContent(html: String): String {
        if (html.isBlank()) return ""
        val hasHtmlTags = HTML_TAGS_DETECT_REGEX.containsMatchIn(html)
        if (!hasHtmlTags) {
            var plain = if (html.contains("[[NR_IMG:")) {
                html.replace(NR_IMG_PLACEHOLDER_REGEX, "")
            } else {
                html
            }
            if (plain.contains('\r')) {
                plain = plain.replace("\r\n", "\n").replace("\r", "\n")
            }
            plain = decodeBasicEntities(plain)
            return plain
                .replace(TRAILING_SPACES_BEFORE_NEWLINE_REGEX, "\n")
                .replace(LEADING_SPACES_AFTER_NEWLINE_REGEX, "\n")
                .replace(EXCESS_NEWLINES_REGEX, "\n\n")
                .trim()
        }

        return try {
            val stashedTags = mutableListOf<String>()
            fun stashSafeTag(tagHtml: String): String {
                val idx = stashedTags.size
                stashedTags.add(tagHtml)
                return "@@NR_SAFE_${idx}@@"
            }

            var preprocessed = if (html.contains("[[NR_IMG:")) {
                html.replace(NR_IMG_PLACEHOLDER_REGEX, "")
            } else {
                html
            }

            // Preserve safe local book illustrations (<img src="file://..."|data:image/...>)
            preprocessed = IMG_TAG_REGEX.replace(preprocessed) { m ->
                val attrs = m.groupValues[1]
                val src = SRC_ATTR_REGEX.find(attrs)?.groupValues?.get(1)?.trim().orEmpty()
                if (src.startsWith("file://", ignoreCase = true) || src.startsWith("data:image/", ignoreCase = true)) {
                    val alt = ALT_ATTR_REGEX.find(attrs)?.groupValues?.get(1)?.trim().orEmpty()
                    val safeSrc = src.replace("\"", "&quot;")
                    val safeAlt = alt.replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
                    "\n\n" + stashSafeTag("<img class=\"book-illustration\" src=\"$safeSrc\" alt=\"$safeAlt\" />") + "\n\n"
                } else {
                    ""
                }
            }

            // Preserve safe internal footnote anchors (<a href="#..." ...>...</a>)
            preprocessed = ANCHOR_TAG_REGEX.replace(preprocessed) { m ->
                val attrs = m.groupValues[1]
                val innerRaw = m.groupValues[2]
                val href = HREF_ATTR_REGEX.find(attrs)?.groupValues?.get(1)?.trim().orEmpty()
                val cls = CLASS_ATTR_REGEX.find(attrs)?.groupValues?.get(1)?.trim().orEmpty()
                val isSafeInternal = href.startsWith("#") ||
                    (cls.contains("footnote-ref", ignoreCase = true) && !href.contains("javascript:", ignoreCase = true))
                if (isSafeInternal && href.isNotEmpty()) {
                    val targetId = href.substringAfter('#', href).trim()
                    val safeHref = "#${targetId.replace("\"", "&quot;")}"
                    val cleanInner = innerRaw
                        .replace(INNER_ANCHOR_STRIP_REGEX, "")
                        .replace(MULTI_SPACE_REGEX, " ")
                        .trim()
                    if (cleanInner.isNotEmpty() && targetId.isNotEmpty()) {
                        stashSafeTag("<a class=\"footnote-ref\" href=\"$safeHref\">$cleanInner</a>")
                    } else {
                        innerRaw
                    }
                } else {
                    innerRaw
                }
            }

            var normalizedHtml = preprocessed
                .replace(SCRIPT_TAG_REGEX, "")
                .replace(STYLE_TAG_REGEX, "")
                .replace(HEADING_1_3_REGEX) { m ->
                    val heading = m.groupValues[1].replace(ANY_TAG_REGEX, "").trim()
                    if (heading.isNotEmpty()) "\n[CHAPTER]$heading[/CHAPTER]\n\n" else ""
                }
                .replace(BR_TAG_REGEX, "\n")
                .replace(BLOCK_CLOSE_TAG_REGEX, "\n\n")
                .replace(BOLD_OPEN_REGEX, "<b>")
                .replace(BOLD_CLOSE_REGEX, "</b>")
                .replace(ITALIC_OPEN_REGEX, "<i>")
                .replace(ITALIC_CLOSE_REGEX, "</i>")
                .replace(UNDERLINE_OPEN_REGEX, "<u>")
                .replace(UNDERLINE_CLOSE_REGEX, "</u>")
                .replace(STRIKE_OPEN_REGEX, "<s>")
                .replace(STRIKE_CLOSE_REGEX, "</s>")
                .replace(INLINE_TAG_OPEN_REGEX, "<$1>")
                .replace(STRIP_UNSAFE_HTML_REGEX, "")

            if (stashedTags.isNotEmpty()) {
                normalizedHtml = SAFE_STASH_TOKEN_REGEX.replace(normalizedHtml) { m ->
                    val idx = m.groupValues[1].toIntOrNull() ?: -1
                    if (idx in stashedTags.indices) stashedTags[idx] else ""
                }
            }

            decodeBasicEntities(normalizedHtml)
                .replace(TRAILING_SPACES_BEFORE_NEWLINE_REGEX, "\n")
                .replace(LEADING_SPACES_AFTER_NEWLINE_REGEX, "\n")
                .replace(EXCESS_NEWLINES_REGEX, "\n\n")
                .trim()
        } catch (e: Exception) {
            html.replace(STRIP_UNSAFE_HTML_REGEX, "")
                .let { s ->
                    if (!s.contains('&')) s
                    else s.replace("&nbsp;", " ").replace("&quot;", "\"").replace("&apos;", "'")
                }
                .replace(EXCESS_NEWLINES_REGEX, "\n\n")
                .trim()
        }
    }
}
