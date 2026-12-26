package com.nightread.app.service

import android.util.Log
import com.nightread.app.data.BookMediaHelper
import com.nightread.app.data.EpubIdentifierHelper
import com.nightread.app.data.epub.EpubPathResolver
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.net.URLDecoder
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

object EpubParser : BookParser {
    private const val TAG = "EpubParser"

    private val parserFactory by lazy {
        XmlPullParserFactory.newInstance().apply {
            isNamespaceAware = false
        }
    }

    private val IMG_TAG_REGEX = Regex(
        "<(?:img|image)\\b([^>]*)>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val SRC_ATTR_REGEX = Regex(
        """(?:\bsrc|\b(?:[a-zA-Z0-9_-]+:)?href)\s*=\s*["']([^"']+)["']""",
        RegexOption.IGNORE_CASE
    )
    private val ALT_ATTR_REGEX = Regex(
        """\balt\s*=\s*["']([^"']*)["']""",
        RegexOption.IGNORE_CASE
    )
    private val ANCHOR_TAG_REGEX = Regex(
        """<a\b([^>]*)>(.*?)</a>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val HREF_ATTR_REGEX = Regex(
        """\bhref\s*=\s*["']([^"']+)["']""",
        RegexOption.IGNORE_CASE
    )
    private val NOTE_BLOCK_REGEX = Regex(
        """<(aside|li|div|p)\b([^>]*\bid\s*=\s*["']([^"']+)["'][^>]*)>(.*?)</\1>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    override fun parse(file: File, defaultTitle: String): BookParser.ParsedBook {
        return parseForReader(file = file, defaultTitle = defaultTitle, mediaDir = null)
    }

    fun parseForReader(file: File, defaultTitle: String, mediaDir: File?): BookParser.ParsedBook {
        if (!file.exists()) {
            return BookParser.ParsedBook(defaultTitle, "Unknown", "")
        }

        try {
            ZipFile(file).use { zip ->
                var opfPath: String? = null
                val containerEntry = zip.getEntry("META-INF/container.xml")
                    ?: zip.entries().asSequence().firstOrNull { it.name.equals("meta-inf/container.xml", ignoreCase = true) }

                if (containerEntry != null) {
                    com.nightread.app.util.ArchiveSafetyLimits.checkZipEntryDeclaredSize(
                        containerEntry,
                        com.nightread.app.util.ArchiveSafetyLimits.MAX_CONTAINER_XML_BYTES.toLong()
                    )
                    val containerXml = zip.getInputStream(containerEntry).use { ins ->
                        com.nightread.app.util.ArchiveSafetyLimits.readTextBounded(
                            ins,
                            com.nightread.app.util.ArchiveSafetyLimits.MAX_CONTAINER_XML_BYTES,
                            Charsets.UTF_8,
                            throwOnOverflow = true
                        )
                    }
                    val match = Regex("<rootfile\\s+[^>]*full-path\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(containerXml)
                    opfPath = match?.groupValues?.get(1)
                }

                if (opfPath == null) {
                    val opfEntry = zip.entries().asSequence().firstOrNull { it.name.endsWith(".opf", ignoreCase = true) }
                    opfPath = opfEntry?.name
                }

                if (opfPath == null) {
                    val fallbackMeta = EpubIdentifierHelper.getEpubMetadata(file)
                    return BookParser.ParsedBook(
                        title = fallbackMeta?.title ?: defaultTitle,
                        author = fallbackMeta?.author ?: "Unknown",
                        content = ""
                    )
                }

                val opfEntry = zip.getEntry(opfPath)
                    ?: zip.entries().asSequence().firstOrNull { it.name.equals(opfPath, ignoreCase = true) }
                    ?: return BookParser.ParsedBook(defaultTitle, "Unknown", "")

                val opfDir = if (opfPath.contains("/")) opfPath.substringBeforeLast("/") else ""
                com.nightread.app.util.ArchiveSafetyLimits.checkZipEntryDeclaredSize(
                    opfEntry,
                    com.nightread.app.util.ArchiveSafetyLimits.MAX_OPF_BYTES.toLong()
                )
                val opfContent = zip.getInputStream(opfEntry).use { ins ->
                    com.nightread.app.util.ArchiveSafetyLimits.readTextBounded(
                        ins,
                        com.nightread.app.util.ArchiveSafetyLimits.MAX_OPF_BYTES,
                        Charsets.UTF_8,
                        throwOnOverflow = true
                    )
                }

                val titleMatch = Regex("<(?:\\w+:)?title[^>]*>([^<]+)</(?:\\w+:)?title>", RegexOption.IGNORE_CASE).find(opfContent)
                val authorMatch = Regex("<(?:\\w+:)?creator[^>]*>([^<]+)</(?:\\w+:)?creator>", RegexOption.IGNORE_CASE).find(opfContent)

                val bookTitle = titleMatch?.groupValues?.get(1)?.trim() ?: defaultTitle
                val bookAuthor = authorMatch?.groupValues?.get(1)?.trim() ?: "Unknown"

                val manifestMap = mutableMapOf<String, String>()
                val itemMatches = Regex("<item\\s+[^>]*id\\s*=\\s*[\"']([^\"']+)[\"'][^>]*href\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).findAll(opfContent)
                for (item in itemMatches) {
                    manifestMap[item.groupValues[1]] = item.groupValues[2]
                }
                val itemMatchesReverse = Regex("<item\\s+[^>]*href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*id\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).findAll(opfContent)
                for (item in itemMatchesReverse) {
                    val href = item.groupValues[1]
                    val id = item.groupValues[2]
                    if (!manifestMap.containsKey(id)) {
                        manifestMap[id] = href
                    }
                }

                val spineIds = mutableListOf<String>()
                val itemrefMatches = Regex("<itemref\\s+[^>]*idref\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).findAll(opfContent)
                for (itemref in itemrefMatches) {
                    spineIds.add(itemref.groupValues[1])
                }

                // Index zip entries case-insensitively once for fast image lookup
                val zipEntriesByLower = HashMap<String, ZipEntry>()
                val allEntries = zip.entries()
                while (allEntries.hasMoreElements()) {
                    val ze = allEntries.nextElement()
                    if (!ze.isDirectory) {
                        zipEntriesByLower[ze.name.replace("\\", "/").lowercase(Locale.ROOT)] = ze
                    }
                }

                val savedImageCache = HashMap<String, String>()
                val notesMap = LinkedHashMap<String, String>()
                val referencedFootnoteIds = LinkedHashSet<String>()
                val fallbackAnchorCandidates = LinkedHashMap<String, String>()
                val contentBuilder = StringBuilder(100_000)

                for (id in spineIds) {
                    val rawHref = manifestMap[id] ?: continue
                    val resolvedHref = EpubPathResolver.resolvePath(opfDir, rawHref)
                    val chapterEntry = zip.getEntry(resolvedHref)
                        ?: zipEntriesByLower[resolvedHref.lowercase(Locale.ROOT)]
                        ?: continue

                    try {
                        com.nightread.app.util.ArchiveSafetyLimits.checkZipEntryDeclaredSize(
                            chapterEntry,
                            com.nightread.app.util.ArchiveSafetyLimits.MAX_EPUB_CHAPTER_BYTES.toLong()
                        )
                        val chapterRaw = zip.getInputStream(chapterEntry).use { ins ->
                            com.nightread.app.util.ArchiveSafetyLimits.readTextBounded(
                                ins,
                                com.nightread.app.util.ArchiveSafetyLimits.MAX_EPUB_CHAPTER_BYTES,
                                Charsets.UTF_8,
                                throwOnOverflow = true
                            )
                        }
                        collectNotesFromChapter(chapterRaw, notesMap, fallbackAnchorCandidates)
                        val chapterDir = if (resolvedHref.contains("/")) resolvedHref.substringBeforeLast("/") else ""
                        val chapterCleaned = extractReadableHtmlText(
                            html = chapterRaw,
                            chapterDir = chapterDir,
                            zip = zip,
                            zipEntriesByLower = zipEntriesByLower,
                            mediaDir = mediaDir,
                            savedImageCache = savedImageCache,
                            referencedFootnoteIds = referencedFootnoteIds
                        )
                        if (chapterCleaned.isNotBlank()) {
                            contentBuilder.append(chapterCleaned).append("\n\n")
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to read chapter $resolvedHref", e)
                    }
                }

                // Include any referenced anchor block (e.g. plain <p id="fn1">...) found in chapters
                for (refId in referencedFootnoteIds) {
                    if (!notesMap.containsKey(refId)) {
                        fallbackAnchorCandidates[refId]?.let { notesMap[refId] = it }
                    }
                }

                return BookParser.ParsedBook(
                    title = bookTitle,
                    author = bookAuthor,
                    content = contentBuilder.toString().trim(),
                    notes = notesMap
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing EPUB file: ${file.name}", e)
            val fallback = EpubIdentifierHelper.getEpubMetadata(file)
            return BookParser.ParsedBook(
                title = fallback?.title ?: defaultTitle,
                author = fallback?.author ?: "Unknown",
                content = ""
            )
        }
    }

    private fun collectNotesFromChapter(
        html: String,
        notesOut: MutableMap<String, String>,
        fallbackCandidatesOut: MutableMap<String, String>
    ) {
        for (m in NOTE_BLOCK_REGEX.findAll(html)) {
            val tag = m.groupValues[1].lowercase(Locale.ROOT)
            val attrs = m.groupValues[2].lowercase(Locale.ROOT)
            val id = m.groupValues[3].trim()
            if (id.isEmpty()) continue
            val rawInner = m.groupValues[4]
            val cleaned = cleanEpubNoteText(rawInner)
            if (cleaned.length < 2) continue

            val looksLikeExplicitNote = tag == "aside" ||
                attrs.contains("footnote") ||
                attrs.contains("endnote") ||
                attrs.contains("rearnote") ||
                attrs.contains("doc-footnote") ||
                attrs.contains("note") ||
                id.startsWith("fn", ignoreCase = true) ||
                id.startsWith("note", ignoreCase = true) ||
                id.startsWith("ftn", ignoreCase = true) ||
                id.startsWith("endnote", ignoreCase = true)

            if (looksLikeExplicitNote) {
                notesOut.putIfAbsent(id, cleaned)
            } else if (cleaned.length <= 2000) {
                fallbackCandidatesOut.putIfAbsent(id, cleaned)
            }
        }
    }

    private fun cleanEpubNoteText(rawInner: String): String {
        val withoutBacklinks = rawInner.replace(
            Regex("""<a\b[^>]*>\s*(?:[↑↩^]+|back)\s*</a>""", RegexOption.IGNORE_CASE),
            ""
        )
        return withoutBacklinks
            .replace(Regex("</(?:p|div|li|br)>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), " ")
            .replace("&nbsp;", " ")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
            .replace("&laquo;", "«")
            .replace("&raquo;", "»")
            .replace("&hellip;", "…")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
            .replace(Regex("[ \\t\\r]+"), " ")
            .replace(Regex(" *\\n *"), "\n")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    fun extractReadableHtmlText(html: String): String {
        return extractReadableHtmlText(
            html = html,
            chapterDir = "",
            zip = null,
            zipEntriesByLower = emptyMap(),
            mediaDir = null,
            savedImageCache = mutableMapOf(),
            referencedFootnoteIds = null
        )
    }

    private fun extractReadableHtmlText(
        html: String,
        chapterDir: String,
        zip: ZipFile?,
        zipEntriesByLower: Map<String, ZipEntry>,
        mediaDir: File?,
        savedImageCache: MutableMap<String, String>,
        referencedFootnoteIds: MutableSet<String>?
    ): String {
        val sb = StringBuilder(html.length / 2)
        val titleMatch = Regex("<title[^>]*>([^<]+)</title>", RegexOption.IGNORE_CASE).find(html)
        val h1Match = Regex("<h1[^>]*>([^<]+)</h1>", RegexOption.IGNORE_CASE).find(html)

        val heading = (h1Match?.groupValues?.get(1) ?: titleMatch?.groupValues?.get(1))?.trim()
        if (!heading.isNullOrBlank() && !heading.equals("untitled", ignoreCase = true)) {
            sb.append("[CHAPTER]").append(heading).append("[/CHAPTER]\n\n")
        }

        val noScripts = html
            .replace(Regex("<script[^>]*>.*?</script>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "")
            .replace(Regex("<style[^>]*>.*?</style>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "")

        // Preserve images by extracting to mediaDir and stashing tokens
        val extractedImgTokens = ArrayList<String>()
        val withImgPlaceholders = if (zip != null && mediaDir != null) {
            IMG_TAG_REGEX.replace(noScripts) { match ->
                val attrs = match.groupValues[1]
                val rawSrc = SRC_ATTR_REGEX.find(attrs)?.groupValues?.get(1)?.trim() ?: return@replace ""
                val decodedSrc = runCatching { URLDecoder.decode(rawSrc, "UTF-8") }.getOrDefault(rawSrc)
                val resolvedPath = EpubPathResolver.resolvePath(chapterDir, decodedSrc).replace("\\", "/")
                val fileUri = savedImageCache[resolvedPath] ?: run {
                    val ze = zip.getEntry(resolvedPath)
                        ?: zipEntriesByLower[resolvedPath.lowercase(Locale.ROOT)]
                        ?: zipEntriesByLower.entries.firstOrNull {
                            it.key.endsWith("/" + resolvedPath.substringAfterLast('/').lowercase(Locale.ROOT))
                        }?.value
                    val saved = ze?.let { entry ->
                        runCatching {
                            com.nightread.app.util.ArchiveSafetyLimits.checkZipEntryDeclaredSize(
                                entry,
                                com.nightread.app.util.ArchiveSafetyLimits.MAX_IMAGE_ENTRY_BYTES.toLong()
                            )
                            zip.getInputStream(entry).use { ins ->
                                val bytes = com.nightread.app.util.ArchiveSafetyLimits.readBytesBounded(
                                    ins,
                                    com.nightread.app.util.ArchiveSafetyLimits.MAX_IMAGE_ENTRY_BYTES,
                                    throwOnOverflow = true
                                )
                                BookMediaHelper.saveRawImageBytes(
                                    mediaDir = mediaDir,
                                    logicalKey = resolvedPath,
                                    bytes = bytes,
                                    hintExtension = resolvedPath.substringAfterLast('.', "")
                                )
                            }
                        }.getOrNull()
                    }
                    if (saved != null) {
                        savedImageCache[resolvedPath] = saved
                    }
                    saved
                }
                if (fileUri.isNullOrBlank()) {
                    ""
                } else {
                    val altText = ALT_ATTR_REGEX.find(attrs)?.groupValues?.get(1)
                        ?.replace("\"", "")
                        ?.replace("<", "")
                        ?.replace(">", "")
                        ?.trim()
                        .orEmpty()
                    val idx = extractedImgTokens.size
                    extractedImgTokens.add("<img class=\"book-illustration\" src=\"$fileUri\" alt=\"$altText\" />")
                    "\n\n[[NR_EPUB_IMG_$idx]]\n\n"
                }
            }
        } else {
            noScripts
        }

        // Preserve footnote / internal anchor links
        val extractedLinkTargets = ArrayList<String>()
        val withLinkPlaceholders = ANCHOR_TAG_REGEX.replace(withImgPlaceholders) { match ->
            val attrs = match.groupValues[1]
            val inner = match.groupValues[2]
            val rawHref = HREF_ATTR_REGEX.find(attrs)?.groupValues?.get(1)?.trim().orEmpty()
            val isExternal = rawHref.startsWith("http://", ignoreCase = true) ||
                rawHref.startsWith("https://", ignoreCase = true) ||
                rawHref.startsWith("mailto:", ignoreCase = true)
            val hashId = when {
                isExternal -> ""
                rawHref.contains('#') -> rawHref.substringAfter('#').trim()
                else -> ""
            }.replace(Regex("[\"'<>]"), "")

            val attrsLower = attrs.lowercase(Locale.ROOT)
            val looksLikeFootnote = hashId.isNotEmpty() && (
                attrsLower.contains("noteref") ||
                    attrsLower.contains("footnote") ||
                    attrsLower.contains("note") ||
                    rawHref.contains("fn", ignoreCase = true) ||
                    rawHref.contains("note", ignoreCase = true) ||
                    inner.contains("<sup", ignoreCase = true) ||
                    Regex("""^\s*\[?\d+\]?\s*$""").matches(inner.replace(Regex("<[^>]+>"), ""))
                )

            if (looksLikeFootnote) {
                referencedFootnoteIds?.add(hashId)
                val idx = extractedLinkTargets.size
                extractedLinkTargets.add(hashId)
                "[[NR_EPUB_A_OPEN_$idx]]$inner[[NR_EPUB_A_CLOSE]]"
            } else {
                inner
            }
        }

        val formattedBlocks = withLinkPlaceholders
            .replace(Regex("<(p|div|section|article|h1|h2|h3|h4|h5|h6)[^>]*>", RegexOption.IGNORE_CASE), "\n\n")
            .replace(Regex("<(br|hr)[^>]*>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("</(p|div|section|article|h1|h2|h3|h4|h5|h6)>", RegexOption.IGNORE_CASE), "\n")

        // Нормализуем теги форматирования и удаляем только остальные HTML-теги
        val withInlineFormatting = formattedBlocks
            .replace(Regex("<(?:strong|b)\\b[^>]*>", RegexOption.IGNORE_CASE), "<b>")
            .replace(Regex("</(?:strong|b)>", RegexOption.IGNORE_CASE), "</b>")
            .replace(Regex("<(?:em|i)\\b[^>]*>", RegexOption.IGNORE_CASE), "<i>")
            .replace(Regex("</(?:em|i)>", RegexOption.IGNORE_CASE), "</i>")
            .replace(Regex("<u\\b[^>]*>", RegexOption.IGNORE_CASE), "<u>")
            .replace(Regex("</u>", RegexOption.IGNORE_CASE), "</u>")
            .replace(Regex("<(?:s|del|strike)\\b[^>]*>", RegexOption.IGNORE_CASE), "<s>")
            .replace(Regex("</(?:s|del|strike)>", RegexOption.IGNORE_CASE), "</s>")
            .replace(Regex("<(sup|sub|code)\\b[^>]*>", RegexOption.IGNORE_CASE), "<$1>")
            .replace(Regex("<(?!/?(?:b|i|u|s|sup|sub|code)\\b)[^>]*>", RegexOption.IGNORE_CASE), "")

        var restored = withInlineFormatting
            .replace(Regex("\\[\\[NR_EPUB_A_OPEN_(\\d+)]]")) { m ->
                val idx = m.groupValues[1].toIntOrNull() ?: -1
                val targetId = extractedLinkTargets.getOrNull(idx)
                if (!targetId.isNullOrEmpty()) "<a class=\"footnote-ref\" href=\"#$targetId\">" else ""
            }
            .replace("[[NR_EPUB_A_CLOSE]]", "</a>")

        if (extractedImgTokens.isNotEmpty()) {
            restored = restored.replace(Regex("\\[\\[NR_EPUB_IMG_(\\d+)]]")) { m ->
                val idx = m.groupValues[1].toIntOrNull() ?: -1
                extractedImgTokens.getOrNull(idx).orEmpty()
            }
        }

        val decoded = restored
            .replace("&nbsp;", " ")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
            .replace("&laquo;", "«")
            .replace("&raquo;", "»")
            .replace("&hellip;", "…")

        val lines = decoded.split('\n')
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isNotEmpty()) {
                sb.append(trimmed).append("\n\n")
            }
        }

        return sb.toString().trim()
    }
}