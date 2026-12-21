package com.nightread.app.service

import android.util.Log
import com.nightread.app.service.BookParser.ParsedBook
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

data class Fb3ParsedBook(
    val title: String,
    val author: String,
    val content: String,
    val annotation: String? = null,
    val coverBytes: ByteArray? = null,
    val series: String? = null,
    val seriesIndex: Int? = null,
    val language: String? = null,
    val notes: Map<String, String> = emptyMap()
)

object Fb3Parser : BookParser {
    private const val TAG = "Fb3Parser"

    fun isFb3(file: File): Boolean {
        val name = file.name.lowercase()
        if (name.endsWith(".fb3") || name.endsWith(".fb3.zip")) return true
        if (file.extension.lowercase() == "zip") {
            try {
                FileInputStream(file).use { fis ->
                    ZipInputStream(fis.buffered()).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            val entryName = entry.name.lowercase()
                            if (!entry.isDirectory && (entryName.endsWith(".fb3") || entryName.endsWith("description.xml") || entryName == "fb3/description.xml")) {
                                return true
                            }
                            entry = zis.nextEntry
                        }
                    }
                }
            } catch (_: Exception) {}
        }
        return false
    }

    override fun parse(file: File, defaultTitle: String): ParsedBook {
        val parsed = parseFb3(file, defaultTitle)
        return ParsedBook(
            title = parsed.title,
            author = parsed.author,
            content = parsed.content,
            notes = parsed.notes,
            coverBytes = parsed.coverBytes,
            annotation = parsed.annotation
        )
    }

    fun parseFb3(
        inputStream: InputStream,
        defaultTitle: String,
        extractContent: Boolean = true,
        mediaDir: File? = null
    ): Fb3ParsedBook {
        return parseStream(inputStream, defaultTitle, extractContent, mediaDir)
    }

    fun parseFb3(
        file: File,
        defaultTitle: String,
        extractContent: Boolean = true,
        mediaDir: File? = null
    ): Fb3ParsedBook {
        return try {
            FileInputStream(file).use { fis ->
                parseStream(fis, defaultTitle, extractContent, mediaDir)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing FB3 file: ${file.absolutePath}", e)
            Fb3ParsedBook(title = defaultTitle, author = "Неизвестен", content = "")
        }
    }

    fun parseBytes(
        bytes: ByteArray,
        defaultTitle: String,
        extractContent: Boolean = true,
        mediaDir: File? = null
    ): Fb3ParsedBook {
        return try {
            java.io.ByteArrayInputStream(bytes).use { bais ->
                parseStream(bais, defaultTitle, extractContent, mediaDir)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing FB3 bytes", e)
            Fb3ParsedBook(title = defaultTitle, author = "Неизвестен", content = "")
        }
    }

    private fun parseStream(
        inputStream: InputStream,
        defaultTitle: String,
        extractContent: Boolean,
        mediaDir: File?
    ): Fb3ParsedBook {
        return try {
            var descriptionXml: String? = null
            val bodyXmls = mutableListOf<String>()
            val zipEntriesMap = mutableMapOf<String, ByteArray>()
            val mediaUriMap = mutableMapOf<String, String>()
            var bodyRelsXml: String? = null
            var nestedFb3Bytes: ByteArray? = null
            var totalImgBytes = 0L

            ZipInputStream(inputStream.buffered()).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val name = entry.name.lowercase()
                    if (!entry.isDirectory) {
                        if (name.endsWith(".fb3")) {
                            nestedFb3Bytes = readEntryBytes(zis, 15 * 1024 * 1024)
                        } else if (name.endsWith("description.xml") || name == "fb3/description.xml") {
                            val bytes = readEntryBytes(zis, 2 * 1024 * 1024)
                            descriptionXml = String(bytes, Charsets.UTF_8)
                        } else if (extractContent && name.endsWith("body.xml.rels")) {
                            val bytes = readEntryBytes(zis, 512 * 1024)
                            bodyRelsXml = String(bytes, Charsets.UTF_8)
                        } else if (extractContent && (name.endsWith("body.xml") || (name.contains("body") && name.endsWith(".xml")))) {
                            val bytes = readEntryBytes(zis, 10 * 1024 * 1024)
                            bodyXmls.add(String(bytes, Charsets.UTF_8))
                        } else if (name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png") || name.endsWith(".webp") || name.endsWith(".gif")) {
                            val shouldKeepForReader = extractContent && mediaDir != null && totalImgBytes < 14L * 1024L * 1024L
                            val shouldKeepForCover = zipEntriesMap.size < 10 && (name.contains("cover") || name.contains("title") || zipEntriesMap.isEmpty())
                            if (shouldKeepForReader || shouldKeepForCover) {
                                val bytes = readEntryBytes(zis, 3 * 1024 * 1024)
                                if (bytes.isNotEmpty()) {
                                    if (shouldKeepForCover) {
                                        zipEntriesMap[entry.name] = bytes
                                        zipEntriesMap[name] = bytes
                                    }
                                    if (shouldKeepForReader && mediaDir != null) {
                                        val uri = com.nightread.app.data.BookMediaHelper.saveRawImageBytes(
                                            mediaDir = mediaDir,
                                            logicalKey = entry.name,
                                            bytes = bytes,
                                            hintExtension = name.substringAfterLast('.', "")
                                        )
                                        if (uri != null) {
                                            totalImgBytes += bytes.size
                                            mediaUriMap[entry.name.replace("\\", "/")] = uri
                                            mediaUriMap[name.replace("\\", "/")] = uri
                                            mediaUriMap[entry.name.substringAfterLast('/')] = uri
                                            mediaUriMap[name.substringAfterLast('/')] = uri
                                        }
                                    }
                                }
                            }
                        }
                    }
                    entry = zis.nextEntry
                }
            }

            if (nestedFb3Bytes != null && descriptionXml == null) {
                return parseBytes(nestedFb3Bytes!!, defaultTitle, extractContent, mediaDir)
            }

            // Extract metadata from description.xml
            var title = defaultTitle
            var author = "Неизвестен"
            var annotation: String? = null
            var series: String? = null
            var seriesIndex: Int? = null
            var language: String? = null
            var coverPathInZip: String? = null

            if (descriptionXml != null) {
                val desc = descriptionXml!!

                val titleMainMatch = Regex("<title[^>]*>\\s*<main>\\s*([^<]+?)\\s*</main>", RegexOption.IGNORE_CASE).find(desc)
                    ?: Regex("<book-title>\\s*([^<]+?)\\s*</book-title>", RegexOption.IGNORE_CASE).find(desc)
                    ?: Regex("<title>\\s*([^<]+?)\\s*</title>", RegexOption.IGNORE_CASE).find(desc)
                if (titleMainMatch != null) {
                    val extractedTitle = unescapeXml(titleMainMatch.groupValues[1].trim())
                    if (extractedTitle.isNotBlank()) {
                        title = extractedTitle
                    }
                }

                val authorMatches = Regex("<author[^>]*>\\s*(.*?)\\s*</author>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).findAll(desc).toList()
                val authorList = mutableListOf<String>()
                for (authMatch in authorMatches) {
                    val authBlock = authMatch.groupValues[1]
                    val fn = Regex("<first-name>\\s*([^<]+?)\\s*</first-name>", RegexOption.IGNORE_CASE).find(authBlock)?.groupValues?.get(1)?.trim()
                    val mn = Regex("<middle-name>\\s*([^<]+?)\\s*</middle-name>", RegexOption.IGNORE_CASE).find(authBlock)?.groupValues?.get(1)?.trim()
                    val ln = Regex("<last-name>\\s*([^<]+?)\\s*</last-name>", RegexOption.IGNORE_CASE).find(authBlock)?.groupValues?.get(1)?.trim()
                    val fullName = listOfNotNull(fn, mn, ln).joinToString(" ").trim()
                    if (fullName.isNotBlank()) {
                        authorList.add(unescapeXml(fullName))
                    }
                }
                if (authorList.isNotEmpty()) {
                    author = authorList.joinToString(", ")
                }

                val seqMatch = Regex("<sequence[^>]+>", RegexOption.IGNORE_CASE).find(desc)
                if (seqMatch != null) {
                    val attrs = seqMatch.groupValues[0]
                    val nameMatch = Regex("name\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(attrs)
                    val numMatch = Regex("number\\s*=\\s*[\"'](\\d+)[\"']", RegexOption.IGNORE_CASE).find(attrs)
                    if (nameMatch != null) series = unescapeXml(nameMatch.groupValues[1].trim())
                    if (numMatch != null) seriesIndex = numMatch.groupValues[1].toIntOrNull()
                }

                val langMatch = Regex("<lang>\\s*([^<]+?)\\s*</lang>", RegexOption.IGNORE_CASE).find(desc)
                    ?: Regex("<language>\\s*([^<]+?)\\s*</language>", RegexOption.IGNORE_CASE).find(desc)
                if (langMatch != null) {
                    language = langMatch.groupValues[1].trim()
                }

                val annotMatch = Regex("<annotation[^>]*>\\s*(.*?)\\s*</annotation>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).find(desc)
                if (annotMatch != null) {
                    val rawAnnot = annotMatch.groupValues[1]
                    annotation = stripTags(unescapeXml(rawAnnot)).trim()
                }

                val coverMatch = Regex("<cover[^>]*>\\s*<image[^>]+(?:src|href)=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(desc)
                    ?: Regex("<image[^>]+(?:src|href)=[\"']([^\"']+)[\"'][^>]*class=[\"'][^\"']*cover[^\"']*[\"']", RegexOption.IGNORE_CASE).find(desc)
                if (coverMatch != null) {
                    coverPathInZip = coverMatch.groupValues[1]
                }
            }

            // Map relationship IDs from body.xml.rels (FB3 <img src="rId..."> -> img/pic.jpg)
            if (bodyRelsXml != null && mediaUriMap.isNotEmpty()) {
                val relRegex = Regex("""<Relationship\b([^>]+)>""", RegexOption.IGNORE_CASE)
                val idRegex = Regex("""\bId\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                val targetRegex = Regex("""\bTarget\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                for (m in relRegex.findAll(bodyRelsXml!!)) {
                    val attrs = m.groupValues[1]
                    val relId = idRegex.find(attrs)?.groupValues?.get(1)?.trim().orEmpty()
                    val target = targetRegex.find(attrs)?.groupValues?.get(1)?.trim()?.removePrefix("/")?.lowercase().orEmpty()
                    if (relId.isNotEmpty() && target.isNotEmpty()) {
                        val resolvedUri = mediaUriMap[target]
                            ?: mediaUriMap[target.substringAfterLast('/')]
                        if (resolvedUri != null) {
                            mediaUriMap[relId] = resolvedUri
                        }
                    }
                }
            }

            var coverBytes: ByteArray? = null
            if (!coverPathInZip.isNullOrBlank()) {
                val key = coverPathInZip!!
                coverBytes = zipEntriesMap[key] ?: zipEntriesMap[key.lowercase()] ?: zipEntriesMap[key.removePrefix("fb3/")]
            }
            if (coverBytes == null) {
                coverBytes = zipEntriesMap.entries.firstOrNull { (k, _) ->
                    val lk = k.lowercase()
                    lk.contains("cover") && (lk.endsWith(".jpg") || lk.endsWith(".jpeg") || lk.endsWith(".png"))
                }?.value
            }

            val rawBody = if (extractContent && bodyXmls.isNotEmpty()) {
                bodyXmls.joinToString("\n")
            } else {
                ""
            }

            val notesMap = LinkedHashMap<String, String>()
            val formattedContent = if (extractContent) {
                formatFb3BodyToHtml(rawBody, mediaUriMap, notesMap)
            } else {
                ""
            }

            Fb3ParsedBook(
                title = title,
                author = author,
                content = formattedContent,
                annotation = annotation,
                coverBytes = coverBytes,
                series = series,
                seriesIndex = seriesIndex,
                language = language ?: "ru",
                notes = notesMap
            )
        } catch (e: Throwable) {
            Log.e(TAG, "Error in parseStream for FB3", e)
            Fb3ParsedBook(title = defaultTitle, author = "Неизвестен", content = "")
        }
    }

    private fun readEntryBytes(zis: ZipInputStream, maxBytes: Long = 5 * 1024 * 1024): ByteArray {
        val bos = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var read: Int
        var total = 0L
        while (zis.read(buffer, 0, buffer.size).also { read = it } != -1 && total < maxBytes) {
            bos.write(buffer, 0, read)
            total += read
        }
        return bos.toByteArray()
    }

    private fun formatFb3BodyToHtml(
        bodyXml: String,
        mediaUriMap: Map<String, String>,
        notesOut: MutableMap<String, String>
    ): String {
        if (bodyXml.isBlank()) return "<p>Содержимое книги пусто.</p>"

        // Extract <notes> / <notebody> sections into notesOut and strip notes block from main text flow
        val noteSecRegex = Regex(
            """<notebody\b[^>]*\bid\s*=\s*["']([^"']+)["'][^>]*>(.*?)</notebody>|<note\b[^>]*\bid\s*=\s*["']([^"']+)["'][^>]*>(.*?)</note>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        var html = bodyXml.replace(noteSecRegex) { m ->
            val id = (m.groupValues[1].ifEmpty { m.groupValues[3] }).trim()
            val inner = (m.groupValues[2].ifEmpty { m.groupValues[4] })
                .replace(Regex("</(?:p|title|subtitle)>", RegexOption.IGNORE_CASE), "\n")
                .let { stripTags(unescapeXml(it)) }
                .trim()
            if (id.isNotEmpty() && inner.isNotEmpty()) {
                notesOut[id] = inner
            }
            ""
        }
        html = html.replace(
            Regex("""<notes\b[^>]*>.*?</notes>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)),
            ""
        )

        // Convert <noteref id="...">text</noteref> and <a href="#...">text</a>
        html = html.replace(
            Regex("""<noteref\b[^>]*\bidref\s*=\s*["']([^"']+)["'][^>]*>(.*?)</noteref>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        ) { m ->
            val id = m.groupValues[1].trim().removePrefix("#")
            val text = m.groupValues[2]
            "<a class=\"footnote-ref\" href=\"#$id\">$text</a>"
        }

        // Convert <img src="..."> or <image ...> to local cached illustration URLs
        if (mediaUriMap.isNotEmpty()) {
            html = html.replace(
                Regex("""<(?:img|image)\b([^>]*)/?>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            ) { m ->
                val attrs = m.groupValues[1]
                val ref = Regex("""(?:\bsrc|\b(?:[a-zA-Z0-9_-]+:)?href)\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                    .find(attrs)?.groupValues?.get(1)?.trim()?.removePrefix("#")?.removePrefix("/")
                val uri = ref?.let { key ->
                    mediaUriMap[key]
                        ?: mediaUriMap[key.lowercase()]
                        ?: mediaUriMap[key.substringAfterLast('/')]
                        ?: mediaUriMap[key.substringAfterLast('/').lowercase()]
                }
                if (uri != null) {
                    "\n<img class=\"book-illustration\" src=\"$uri\" alt=\"\" />\n"
                } else {
                    ""
                }
            }
        }

        html = html
            .replace(Regex("<fb3-body[^>]*>", RegexOption.IGNORE_CASE), "<div>")
            .replace(Regex("</fb3-body>", RegexOption.IGNORE_CASE), "</div>")
            .replace(Regex("<section[^>]*>", RegexOption.IGNORE_CASE), "<section>")
            .replace(Regex("</section>", RegexOption.IGNORE_CASE), "</section>")
            .replace(Regex("<title[^>]*>", RegexOption.IGNORE_CASE), "<h2>")
            .replace(Regex("</title>", RegexOption.IGNORE_CASE), "</h2>")
            .replace(Regex("<subtitle[^>]*>", RegexOption.IGNORE_CASE), "<h3>")
            .replace(Regex("</subtitle>", RegexOption.IGNORE_CASE), "</h3>")

        if (!html.contains("<p") && !html.contains("<div")) {
            html = html.split("\n")
                .filter { it.isNotBlank() }
                .joinToString("\n") { "<p>${it.trim()}</p>" }
        }

        return html
    }

    private fun stripTags(xml: String): String {
        return xml.replace(Regex("<[^>]+>"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun unescapeXml(text: String): String {
        return text
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#160;", " ")
            .replace("&nbsp;", " ")
    }
}
