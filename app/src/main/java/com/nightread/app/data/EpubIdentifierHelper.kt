package com.nightread.app.data

import android.content.Context
import android.util.Log
import com.nightread.app.data.epub.EpubCoverExtractor
import com.nightread.app.data.epub.EpubPathResolver
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipInputStream

data class EpubMetadata(
    val identifier: String,
    val title: String,
    val author: String,
    val content: String,
    val coverPath: String? = null,
    val description: String? = null,
    val opfDir: String = ""
)

object EpubIdentifierHelper {
    private const val TAG = "EpubIdentifierHelper"

    fun isEpub(file: File): Boolean {
        if (file.extension.lowercase() == "epub") return true
        return try {
            ZipInputStream(file.inputStream().buffered()).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val normalizedName = entry.name.replace("\\", "/").trim().lowercase()
                    if (normalizedName == "mimetype") {
                        val content = com.nightread.app.util.ArchiveSafetyLimits.readBytesBounded(
                            zip,
                            com.nightread.app.util.ArchiveSafetyLimits.MAX_MIMETYPE_BYTES,
                            throwOnOverflow = false
                        ).toString(Charsets.UTF_8).trim()
                        return content.contains("application/epub+zip")
                    }
                    if (normalizedName == "meta-inf/container.xml" || normalizedName.endsWith(".opf")) {
                        return true
                    }
                    entry = zip.nextEntry
                }
            }
            false
        } catch (e: Throwable) {
            Log.e(TAG, "Error checking if file is EPUB: ${file.name}", e)
            false
        }
    }

    fun cleanZipPath(path: String): String = EpubPathResolver.cleanZipPath(path)

    fun cleanHtmlAndEntities(rawText: String?): String? = EpubPathResolver.cleanHtmlAndEntities(rawText)

    fun computeFileSha1(file: File): String? {
        if (!file.exists() || !file.isFile) return null
        return try {
            file.inputStream().use { fis ->
                val digest = MessageDigest.getInstance("SHA-1")
                val buffer = ByteArray(8192)
                var bytesRead: Int
                while (fis.read(buffer).also { bytesRead = it } != -1) {
                    digest.update(buffer, 0, bytesRead)
                }
                digest.digest().joinToString("") { "%02x".format(it) }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to compute SHA-1 of local file: ${file.absolutePath}", e)
            null
        }
    }

    fun getEpubMetadata(createInputStream: () -> InputStream?): EpubMetadata? {
        return getEpubMetadataImpl(createInputStream)
    }

    fun getEpubMetadata(bytes: ByteArray): EpubMetadata? {
        return getEpubMetadataImpl({ bytes.inputStream() })
    }

    fun getEpubMetadata(file: File): EpubMetadata? {
        if (!file.exists() || !file.isFile || !file.canRead()) return null
        val fastResult = try {
            getEpubMetadataFromZipFile(file)
        } catch (_: Throwable) {
            null
        }
        return fastResult ?: getEpubMetadataImpl({ file.inputStream() })
    }

    private fun readZipEntryBounded(input: InputStream, maxBytes: Int): ByteArray {
        val buffer = ByteArrayOutputStream()
        val data = ByteArray(8192)
        var nRead: Int
        var totalRead = 0
        while (input.read(data, 0, data.size).also { nRead = it } != -1 && totalRead < maxBytes) {
            buffer.write(data, 0, nRead)
            totalRead += nRead
        }
        return buffer.toByteArray()
    }

    private fun getEpubMetadataFromZipFile(file: File): EpubMetadata? {
        java.util.zip.ZipFile(file).use { zf ->
            var opfPath: String? = null
            var opfEntry: java.util.zip.ZipEntry? = null
            val entries = zf.entries()
            val entryByCleanName = HashMap<String, java.util.zip.ZipEntry>()
            var fallbackOpfEntry: java.util.zip.ZipEntry? = null

            while (entries.hasMoreElements()) {
                val e = entries.nextElement()
                if (e.isDirectory) continue
                val norm = cleanZipPath(e.name)
                entryByCleanName[norm] = e
                if (fallbackOpfEntry == null && norm.endsWith(".opf")) {
                    fallbackOpfEntry = e
                }
            }

            val containerEntry = entryByCleanName["meta-inf/container.xml"]
            if (containerEntry != null) {
                val content = zf.getInputStream(containerEntry).use { readZipEntryBounded(it, 64 * 1024) }
                val strContent = content.toString(Charsets.UTF_8)
                val match = Regex("<rootfile\\s+[^>]*full-path\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(strContent)
                opfPath = match?.groupValues?.get(1)
            }

            if (opfPath != null) {
                val decodedOpf = try { java.net.URLDecoder.decode(opfPath, "UTF-8") } catch (_: Exception) { opfPath }
                opfEntry = entryByCleanName[cleanZipPath(decodedOpf)] ?: entryByCleanName[cleanZipPath(opfPath)]
            }
            if (opfEntry == null) {
                opfEntry = fallbackOpfEntry
                opfPath = opfEntry?.name
            }
            if (opfEntry == null || opfPath == null) return null

            val opfBytes = zf.getInputStream(opfEntry).use { readZipEntryBounded(it, 512 * 1024) }
            val normalizedOpfPath = cleanZipPath(try { java.net.URLDecoder.decode(opfPath, "UTF-8") } catch (_: Exception) { opfPath })
            val opfDir = if (normalizedOpfPath.contains("/")) normalizedOpfPath.substringBeforeLast("/") else ""
            return parseOpfContent(opfBytes.toString(Charsets.UTF_8), opfDir)
        }
    }

    private fun getEpubMetadataImpl(createInputStream: () -> InputStream?): EpubMetadata? {
        return try {
            var opfPath: String? = null
            var opfContent: String? = null
            val zipFiles = mutableMapOf<String, ByteArray>()

            val inStream = try { createInputStream()?.buffered() } catch (e: Throwable) { null } ?: return null
            ZipInputStream(inStream).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val normalizedName = cleanZipPath(entry.name)
                    val ext = normalizedName.substringAfterLast(".", "").lowercase()
                    if (ext == "opf" || normalizedName == "meta-inf/container.xml") {
                        val content = readZipEntryBounded(zip, 512 * 1024)
                        if (normalizedName == "meta-inf/container.xml") {
                            val strContent = content.toString(Charsets.UTF_8)
                            val match = Regex("<rootfile\\s+[^>]*full-path\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(strContent)
                            opfPath = match?.groupValues?.get(1)
                        }
                        zipFiles[normalizedName] = content
                    }
                    entry = zip.nextEntry
                }
            }

            if (opfPath == null) {
                opfPath = zipFiles.keys.firstOrNull { it.endsWith(".opf") }
            }

            if (opfPath != null) {
                val decodedOpf = try { java.net.URLDecoder.decode(opfPath!!, "UTF-8") } catch (e: Exception) { opfPath!! }
                val normalizedOpfPath = cleanZipPath(decodedOpf)
                val opfDir = if (normalizedOpfPath.contains("/")) normalizedOpfPath.substringBeforeLast("/") else ""
                opfContent = zipFiles[normalizedOpfPath]?.toString(Charsets.UTF_8)
                    ?: zipFiles[cleanZipPath(opfPath!!)]?.toString(Charsets.UTF_8)
                    ?: zipFiles.values.firstOrNull { it.isNotEmpty() && (it.size > 50) && String(it.take(100).toByteArray()).contains("<package", ignoreCase = true) }?.toString(Charsets.UTF_8)

                if (opfContent != null) {
                    return parseOpfContent(opfContent, opfDir)
                }
            }
            null
        } catch (e: Throwable) {
            Log.e(TAG, "Error getting EPUB metadata", e)
            null
        }
    }

    private fun parseOpfContent(opfContent: String, opfDir: String): EpubMetadata {
        var coverPath: String? = null
                    val idMatch = Regex("<(?:\\w+:)?identifier[^>]*>([^<]+)</(?:\\w+:)?identifier>", RegexOption.IGNORE_CASE).find(opfContent)
                    val titleMatch = Regex("<(?:\\w+:)?title[^>]*>([^<]+)</(?:\\w+:)?title>", RegexOption.IGNORE_CASE).find(opfContent)
                    val authorMatch = Regex("<(?:\\w+:)?creator[^>]*>([^<]+)</(?:\\w+:)?creator>", RegexOption.IGNORE_CASE).find(opfContent)

                    val titleText = cleanHtmlAndEntities(titleMatch?.groupValues?.get(1)) ?: "Unknown"
                    val authorText = cleanHtmlAndEntities(authorMatch?.groupValues?.get(1)) ?: "Unknown"

                    var descriptionText: String? = null
                    val descMatch = Regex("<(?:\\w+:)?description[^>]*>(.*?)</(?:\\w+:)?description>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).find(opfContent)
                    if (descMatch != null) {
                        descriptionText = cleanHtmlAndEntities(descMatch.groupValues[1])
                    }

                    if (descriptionText.isNullOrBlank()) {
                        val metaDescMatches = Regex("<meta\\s+([^>]+)>", RegexOption.IGNORE_CASE).findAll(opfContent)
                        for (meta in metaDescMatches) {
                            val attrs = meta.groupValues[1]
                            val isDesc = Regex("(name|property)\\s*=\\s*[\"'][^\"']*description[\"']", RegexOption.IGNORE_CASE).containsMatchIn(attrs)
                            if (isDesc) {
                                val contentM = Regex("content\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(attrs)
                                if (contentM != null) {
                                    descriptionText = cleanHtmlAndEntities(contentM.groupValues[1])
                                    if (!descriptionText.isNullOrBlank()) break
                                }
                            }
                        }
                    }

                    var coverIdOrPath: String? = null
                    val metaMatches = Regex("<meta\\s+([^>]+)>", RegexOption.IGNORE_CASE).findAll(opfContent)
                    for (meta in metaMatches) {
                        val attrs = meta.groupValues[1]
                        val isCoverName = Regex("(name|property)\\s*=\\s*[\"'](?:cover|cover-image|calibre:cover|other\\.ms-coverimage-standard)[\"']", RegexOption.IGNORE_CASE).containsMatchIn(attrs)
                        if (isCoverName) {
                            val contentMatch = Regex("content\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(attrs)
                            if (contentMatch != null) {
                                coverIdOrPath = contentMatch.groupValues[1]
                                break
                            }
                        }
                    }

                    val manifestMap = mutableMapOf<String, String>()
                    val manifestMapLower = mutableMapOf<String, String>()
                    val manifestMediaTypeMap = mutableMapOf<String, String>()
                    var epub3CoverHref: String? = null
                    var firstImageHref: String? = null

                    val itemMatches = Regex("<item\\s+([^>]+)>", RegexOption.IGNORE_CASE).findAll(opfContent)
                    for (item in itemMatches) {
                        val attrs = item.groupValues[1]
                        val idM = Regex("\\bid\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(attrs)
                        val hrefM = Regex("href\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(attrs)
                        val mediaTypeM = Regex("media-type\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(attrs)
                        val propertiesM = Regex("properties\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(attrs)

                        val id = idM?.groupValues?.get(1) ?: ""
                        val href = hrefM?.groupValues?.get(1) ?: ""
                        val mediaType = mediaTypeM?.groupValues?.get(1) ?: ""
                        val properties = propertiesM?.groupValues?.get(1) ?: ""

                        if (id.isNotEmpty() && href.isNotEmpty()) {
                            manifestMap[id] = href
                            manifestMapLower[id.lowercase()] = href
                        }
                        if (href.isNotEmpty()) {
                            manifestMediaTypeMap[href] = mediaType
                            if (firstImageHref == null && mediaType.startsWith("image/", ignoreCase = true)) {
                                firstImageHref = href
                            }
                        }

                        if (properties.contains("cover-image", ignoreCase = true) && href.isNotEmpty()) {
                            epub3CoverHref = href
                        }
                    }

                    var rawCoverPath: String? = epub3CoverHref

                    if (rawCoverPath == null && coverIdOrPath != null) {
                        val keyLower = coverIdOrPath.lowercase()
                        rawCoverPath = manifestMap[coverIdOrPath]
                            ?: manifestMapLower[keyLower]
                            ?: if (coverIdOrPath.contains(".") || coverIdOrPath.contains("/")) coverIdOrPath else null
                    }

                    if (rawCoverPath == null) {
                        val coverKeys = listOf("cover", "cover-image", "coverimage", "cover_image", "cover-img", "img-cover", "title-page", "titlepage", "thumb", "thumbnail")
                        for (key in coverKeys) {
                            val found = manifestMapLower[key]
                            if (found != null) {
                                rawCoverPath = found
                                break
                            }
                        }
                    }

                    // Check EPUB 2 <guide><reference type="cover" href="..."/>
                    if (rawCoverPath == null) {
                        val refMatches = Regex("<reference\\s+([^>]+)>", RegexOption.IGNORE_CASE).findAll(opfContent)
                        for (ref in refMatches) {
                            val attrs = ref.groupValues[1]
                            val typeM = Regex("type\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(attrs)
                            val hrefM = Regex("href\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(attrs)
                            val refType = typeM?.groupValues?.get(1)?.lowercase() ?: ""
                            val refHref = hrefM?.groupValues?.get(1)?.substringBefore("#") ?: ""
                            if ((refType == "cover" || refType == "other.ms-coverimage-standard") && refHref.isNotEmpty()) {
                                rawCoverPath = refHref
                                break
                            }
                        }
                    }

                    if (rawCoverPath == null) {
                        rawCoverPath = firstImageHref
                    }

                    if (rawCoverPath != null) {
                        coverPath = EpubPathResolver.resolvePath(opfDir, rawCoverPath)
                    }

                    val identifier = idMatch?.groupValues?.get(1)?.trim() ?: UUID.randomUUID().toString()

        return EpubMetadata(
            identifier = identifier,
            title = titleText,
            author = authorText,
            content = "",
            coverPath = coverPath,
            description = descriptionText,
            opfDir = opfDir
        )
    }

    fun unzip(zipFile: File, targetDirectory: File) {
        if (targetDirectory.exists() && targetDirectory.list()?.isNotEmpty() == true) {
            return
        }
        targetDirectory.mkdirs()
        try {
            ZipInputStream(zipFile.inputStream().buffered()).use { zip ->
                var entry = zip.nextEntry
                var entryCount = 0
                var totalBytes = 0L
                while (entry != null && entryCount < com.nightread.app.util.ArchiveSafetyLimits.MAX_UNZIP_ENTRIES) {
                    entryCount++
                    val file = File(targetDirectory, entry.name)
                    if (!com.nightread.app.util.ArchiveSafetyLimits.isPathInsideDirectory(targetDirectory, file)) {
                        entry = zip.nextEntry
                        continue
                    }
                    if (entry.isDirectory) {
                        file.mkdirs()
                    } else {
                        val remaining = com.nightread.app.util.ArchiveSafetyLimits.MAX_UNZIP_TOTAL_BYTES - totalBytes
                        if (remaining <= 0L) {
                            Log.w(TAG, "Unzip stopped: total size limit exceeded for ${zipFile.name}")
                            break
                        }
                        file.parentFile?.mkdirs()
                        file.outputStream().use { output ->
                            totalBytes += com.nightread.app.util.ArchiveSafetyLimits.copyBounded(zip, output, remaining)
                        }
                    }
                    entry = zip.nextEntry
                }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Error unzipping file: ${zipFile.name}", e)
        }
    }

    fun extractAndSaveEpubCover(inputStream: InputStream, coverPath: String?, sha1: String, context: Context): String? {
        return EpubCoverExtractor.extractAndSaveEpubCover({ inputStream }, coverPath, sha1, context)
    }

    fun extractAndSaveEpubCover(bytes: ByteArray, coverPath: String?, sha1: String, context: Context): String? {
        return EpubCoverExtractor.extractAndSaveEpubCover({ bytes.inputStream() }, coverPath, sha1, context)
    }

    fun extractAndSaveEpubCover(createInputStream: () -> InputStream?, coverPath: String?, sha1: String, context: Context): String? {
        return EpubCoverExtractor.extractAndSaveEpubCover(createInputStream, coverPath, sha1, context)
    }

    fun extractAndSaveEpubCover(file: File, coverPath: String?, sha1: String, context: Context): String? {
        return EpubCoverExtractor.extractAndSaveEpubCover(file, coverPath, sha1, context)
    }
}
