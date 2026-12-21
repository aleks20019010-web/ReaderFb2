package com.nightread.app.data.opds

import android.util.Xml
import androidx.core.text.HtmlCompat
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader

object OpdsParser {

    fun resolveUrl(baseUrl: String, href: String?): String? {
        val raw = href?.trim().orEmpty()
        if (raw.isEmpty()) return null
        if (raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)) {
            return raw
        }
        val base = baseUrl.toHttpUrlOrNull() ?: return raw
        return base.resolve(raw)?.toString() ?: raw
    }

    fun parseFeed(xmlContent: String, baseUrl: String): OpdsFeed {
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            setInput(StringReader(xmlContent))
        }

        var feedTitle = ""
        var searchTemplateUrl: String? = null
        var openSearchDescriptorUrl: String? = null
        var nextPageUrl: String? = null
        val entries = mutableListOf<OpdsEntry>()

        var inEntry = false
        var inAuthor = false
        var entryId = ""
        var entryTitle = ""
        var entrySummary = ""
        var entryContent = ""
        var entryUpdated = ""
        val entryAuthors = mutableListOf<String>()
        val entryLinks = mutableListOf<OpdsLink>()

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    val tag = parser.name?.lowercase().orEmpty()
                    when {
                        tag == "entry" -> {
                            inEntry = true
                            entryId = ""
                            entryTitle = ""
                            entrySummary = ""
                            entryContent = ""
                            entryUpdated = ""
                            entryAuthors.clear()
                            entryLinks.clear()
                        }
                        inEntry && tag == "author" -> {
                            inAuthor = true
                        }
                        inEntry && inAuthor && tag == "name" -> {
                            val authorName = safeNextText(parser).trim()
                            if (authorName.isNotEmpty()) entryAuthors.add(authorName)
                        }
                        inEntry && tag == "id" -> {
                            entryId = safeNextText(parser).trim()
                        }
                        inEntry && tag == "title" -> {
                            entryTitle = cleanText(safeNextText(parser))
                        }
                        inEntry && tag == "summary" -> {
                            entrySummary = cleanHtmlSummary(safeNextText(parser))
                        }
                        inEntry && tag == "content" -> {
                            val text = cleanHtmlSummary(safeNextText(parser))
                            if (text.isNotEmpty()) entryContent = text
                        }
                        inEntry && tag == "updated" -> {
                            entryUpdated = safeNextText(parser).trim()
                        }
                        inEntry && tag == "link" -> {
                            val href = resolveUrl(baseUrl, parser.getAttributeValue(null, "href"))
                            val rel = parser.getAttributeValue(null, "rel")?.trim().orEmpty()
                            val type = parser.getAttributeValue(null, "type")?.trim().orEmpty()
                            val title = parser.getAttributeValue(null, "title")?.trim().orEmpty()
                            if (!href.isNullOrBlank()) {
                                entryLinks.add(OpdsLink(href = href, rel = rel, type = type, title = title))
                            }
                        }
                        !inEntry && tag == "title" && feedTitle.isEmpty() -> {
                            feedTitle = cleanText(safeNextText(parser))
                        }
                        !inEntry && tag == "link" -> {
                            val href = resolveUrl(baseUrl, parser.getAttributeValue(null, "href"))
                            val rel = parser.getAttributeValue(null, "rel")?.lowercase()?.trim().orEmpty()
                            val type = parser.getAttributeValue(null, "type")?.lowercase()?.trim().orEmpty()
                            if (!href.isNullOrBlank()) {
                                when {
                                    rel == "next" || rel.endsWith("/next") -> {
                                        if (nextPageUrl == null) nextPageUrl = href
                                    }
                                    rel == "search" -> {
                                        if (type.contains("opensearchdescription")) {
                                            if (openSearchDescriptorUrl == null) openSearchDescriptorUrl = href
                                        } else if (href.contains("{searchTerms}", ignoreCase = true) || type.contains("atom+xml")) {
                                            if (searchTemplateUrl == null) searchTemplateUrl = href
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val tag = parser.name?.lowercase().orEmpty()
                    if (inEntry && tag == "author") {
                        inAuthor = false
                    } else if (inEntry && tag == "entry") {
                        inEntry = false
                        val built = buildEntry(
                            id = entryId.ifBlank { entryTitle + ":" + entries.size },
                            title = entryTitle,
                            authors = entryAuthors.distinct().joinToString(", "),
                            summary = entryContent.ifBlank { entrySummary },
                            updated = entryUpdated,
                            links = entryLinks
                        )
                        if (built != null) entries.add(built)
                    }
                }
            }
            eventType = parser.next()
        }

        return OpdsFeed(
            title = feedTitle,
            feedUrl = baseUrl,
            searchTemplateUrl = searchTemplateUrl,
            openSearchDescriptorUrl = openSearchDescriptorUrl,
            nextPageUrl = nextPageUrl,
            entries = entries
        )
    }

    fun parseOpenSearchTemplate(xmlContent: String, baseUrl: String): String? {
        return try {
            val parser = Xml.newPullParser().apply {
                setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
                setInput(StringReader(xmlContent))
            }
            var fallbackTemplate: String? = null
            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG && parser.name?.equals("Url", ignoreCase = true) == true) {
                    val template = parser.getAttributeValue(null, "template")?.trim()
                    val type = parser.getAttributeValue(null, "type")?.lowercase()?.trim().orEmpty()
                    if (!template.isNullOrBlank()) {
                        val resolved = resolveUrl(baseUrl, template)
                        if (type.contains("atom+xml") || type.contains("opds")) {
                            return resolved
                        }
                        if (fallbackTemplate == null) fallbackTemplate = resolved
                    }
                }
                eventType = parser.next()
            }
            fallbackTemplate
        } catch (_: Throwable) {
            null
        }
    }

    private fun buildEntry(
        id: String,
        title: String,
        authors: String,
        summary: String,
        updated: String,
        links: List<OpdsLink>
    ): OpdsEntry? {
        if (title.isBlank()) return null

        var coverUrl: String? = null
        var thumbUrl: String? = null
        var navHref: String? = null
        val acquisitions = mutableListOf<OpdsAcquisition>()

        for (link in links) {
            val rel = link.rel.lowercase()
            val type = link.type.lowercase()

            when {
                rel == "http://opds-spec.org/image" || rel == "image" -> {
                    if (coverUrl == null) coverUrl = link.href
                }
                rel == "http://opds-spec.org/image/thumbnail" || rel == "thumbnail" ||
                    rel.endsWith("/thumbnail") -> {
                    if (thumbUrl == null) thumbUrl = link.href
                }
                rel.startsWith("http://opds-spec.org/acquisition") || rel == "acquisition" -> {
                    val acq = parseSupportedAcquisition(link)
                    if (acq != null && acquisitions.none { it.formatLabel == acq.formatLabel && it.href == acq.href }) {
                        acquisitions.add(acq)
                    }
                }
                rel.contains("subsection") || rel == "alternate" ||
                    rel.startsWith("http://opds-spec.org/sort/") ||
                    type.contains("application/atom+xml") -> {
                    if (!rel.startsWith("http://opds-spec.org/acquisition") && navHref == null) {
                        navHref = link.href
                    }
                }
            }
        }

        // If no dedicated navigation rel matched, check any atom+xml link
        if (navHref == null && acquisitions.isEmpty()) {
            navHref = links.firstOrNull {
                val t = it.type.lowercase()
                t.contains("atom+xml") || t.contains("profile=opds-catalog")
            }?.href ?: links.firstOrNull {
                val r = it.rel.lowercase()
                !r.contains("image") && !r.contains("thumbnail") && !r.contains("acquisition")
            }?.href
        }

        return OpdsEntry(
            id = id,
            title = title,
            authors = authors,
            summary = summary,
            updated = updated,
            coverUrl = coverUrl ?: thumbUrl,
            thumbnailUrl = thumbUrl ?: coverUrl,
            navigationHref = if (acquisitions.isEmpty()) navHref else null,
            acquisitions = acquisitions.distinctBy { it.formatLabel }
        )
    }

    private fun parseSupportedAcquisition(link: OpdsLink): OpdsAcquisition? {
        val type = link.type.lowercase()
        val hrefLower = link.href.lowercase()
        val formatAndExt: Pair<String, String>? = when {
            type.contains("epub") || hrefLower.endsWith(".epub") || hrefLower.contains("/epub") ->
                "EPUB" to "epub"
            type.contains("fb2+zip") || hrefLower.endsWith(".fb2.zip") || hrefLower.endsWith(".fbz") ->
                "FB2.ZIP" to "fb2.zip"
            type.contains("fictionbook") || type.contains("fb2") || hrefLower.endsWith(".fb2") ->
                "FB2" to "fb2"
            type.contains("fb3") || hrefLower.endsWith(".fb3") ->
                "FB3" to "fb3"
            type.contains("mobipocket") || hrefLower.endsWith(".mobi") ->
                "MOBI" to "mobi"
            type.contains("azw3") || hrefLower.endsWith(".azw3") ->
                "AZW3" to "azw3"
            type == "application/zip" || hrefLower.endsWith(".zip") ->
                "ZIP" to "zip"
            else -> null
        }
        return formatAndExt?.let { (label, ext) ->
            OpdsAcquisition(
                href = link.href,
                type = link.type,
                formatLabel = label,
                extension = ext,
                rel = link.rel
            )
        }
    }

    private fun safeNextText(parser: XmlPullParser): String {
        return try {
            if (parser.next() == XmlPullParser.TEXT) {
                val res = parser.text ?: ""
                parser.nextTag()
                res
            } else {
                // Collect text from nested XHTML content if present
                val sb = StringBuilder()
                var depth = 1
                while (depth > 0) {
                    when (parser.eventType) {
                        XmlPullParser.START_TAG -> depth++
                        XmlPullParser.END_TAG -> depth--
                        XmlPullParser.TEXT -> sb.append(parser.text ?: "")
                    }
                    if (depth > 0) parser.next()
                }
                sb.toString()
            }
        } catch (_: Throwable) {
            ""
        }
    }

    private fun cleanText(raw: String): String {
        return raw.replace(Regex("\\s+"), " ").trim()
    }

    private fun cleanHtmlSummary(raw: String): String {
        if (raw.isBlank()) return ""
        val decoded = HtmlCompat.fromHtml(raw, HtmlCompat.FROM_HTML_MODE_COMPACT).toString()
        return decoded.replace(Regex("\\n{3,}"), "\n\n").trim()
    }
}
