package com.nightread.app.data

import android.content.Context
import android.util.Log
import com.nightread.app.service.EpubParser
import com.nightread.app.service.Fb2Parser
import com.nightread.app.service.Fb3Parser
import com.nightread.app.service.MobiParser
import com.nightread.app.util.AppScopes
import com.nightread.app.util.ArchiveSafetyLimits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream

object BookPreloader {

    private const val TAG = "BookPreloader"
    private const val MAX_PRELOAD_FILE_BYTES = 30L * 1024L * 1024L
    private const val MAX_PRELOAD_TEXT_CHARS = 8 * 1024 * 1024
    private const val RICH_CACHE_SUFFIX = BookHtmlCleaner.RICH_CACHE_SUFFIX
    private val XML_ENCODING_REGEX = Regex("""encoding=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val activePreloads: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private data class PreloadResult(
        val content: String,
        val notes: Map<String, String> = emptyMap()
    )

    fun preload(context: Context, sha1: String, filePath: String?) {
        if (filePath.isNullOrEmpty() || sha1.isEmpty()) return
        val appContext = context.applicationContext

        // Already warmed in RAM cache used by BookReaderActivity
        if (!ReaderDocumentCache.getRawContent(sha1).isNullOrEmpty()) return

        val richCacheFile = File(appContext.cacheDir, "$sha1$RICH_CACHE_SUFFIX")
        if (richCacheFile.exists() && richCacheFile.length() > 0L) return
        if (activePreloads.isNotEmpty() || !activePreloads.add(sha1)) return

        AppScopes.io.launch {
            try {
                val file = File(filePath)
                if (!file.exists() || !file.isFile) return@launch
                if (file.length() > MAX_PRELOAD_FILE_BYTES) {
                    Log.w(TAG, "Skipping preload for large file: ${file.name} (${file.length()} bytes)")
                    return@launch
                }

                val mediaDir = BookMediaHelper.getMediaDir(appContext, sha1)
                val ext = file.extension.lowercase()
                val parsed = when {
                    ext == "fb3" -> {
                        val res = Fb3Parser.parseFb3(
                            file = file,
                            defaultTitle = file.nameWithoutExtension,
                            extractContent = true,
                            mediaDir = mediaDir
                        )
                        PreloadResult(res.content, res.notes)
                    }
                    ext == "epub" -> {
                        val res = EpubParser.parseForReader(
                            file = file,
                            defaultTitle = file.nameWithoutExtension,
                            mediaDir = mediaDir
                        )
                        PreloadResult(res.content, res.notes)
                    }
                    ext == "fb2" -> {
                        val res = Fb2Parser.parseFullFb2(file, file.nameWithoutExtension)
                        val imgIds = BookMediaHelper.collectFb2ImageIds(res.content)
                        val resolved = if (imgIds.isNotEmpty()) {
                            val idToUri = BookMediaHelper.extractFb2ImagesFromFile(file, mediaDir, imgIds)
                            BookMediaHelper.resolveFb2ImagePlaceholders(res.content, idToUri)
                        } else {
                            res.content
                        }
                        PreloadResult(resolved, res.notes)
                    }
                    ext == "mobi" || ext == "azw" || ext == "azw3" -> {
                        val res = MobiParser.parse(file, file.nameWithoutExtension)
                        PreloadResult(res.content, res.notes)
                    }
                    ext == "zip" || ext == "fbz" || file.name.endsWith(".fb2.zip", true) || file.name.endsWith(".fb3.zip", true) -> {
                        readZipContent(appContext, file, mediaDir)
                    }
                    else -> PreloadResult(decodeFileToStringWithLimit(file))
                }

                val rawText = parsed.content
                if (rawText.isBlank() || rawText.length > MAX_PRELOAD_TEXT_CHARS) return@launch
                if (rawText.contains("[[NR_IMG:") || rawText.contains("\ufffd")) return@launch

                val text = BookHtmlCleaner.cleanHtmlContent(rawText)
                if (text.isBlank() || text.length > MAX_PRELOAD_TEXT_CHARS) return@launch
                if (text.contains("[[NR_IMG:") || text.contains("\ufffd")) return@launch

                for (legacySuffix in BookHtmlCleaner.LEGACY_CACHE_SUFFIXES) {
                    val legacyFile = File(appContext.cacheDir, "$sha1$legacySuffix")
                    if (legacyFile.exists()) {
                        runCatching { legacyFile.delete() }
                    }
                }

                // Write atomically to the exact pre-cleaned cache file BookReaderActivity reads (.rich.v3.content)
                runCatching {
                    val tmpFile = File(appContext.cacheDir, "$sha1$RICH_CACHE_SUFFIX.tmp")
                    tmpFile.writeText(text)
                    if (!tmpFile.renameTo(richCacheFile)) {
                        richCacheFile.writeText(text)
                        tmpFile.delete()
                    }
                }.onFailure { e ->
                    Log.w(TAG, "Failed to write rich preload cache for $sha1", e)
                }

                if (parsed.notes.isNotEmpty()) {
                    runCatching {
                        BookMediaHelper.saveNotes(appContext, sha1, parsed.notes)
                        ReaderDocumentCache.putNotes(sha1, parsed.notes)
                    }.onFailure { e ->
                        Log.w(TAG, "Failed to cache notes for $sha1", e)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: OutOfMemoryError) {
                Log.e(TAG, "Out of memory while preloading $filePath", e)
                System.gc()
            } catch (e: Throwable) {
                Log.e(TAG, "Preloading failed for $filePath", e)
            } finally {
                activePreloads.remove(sha1)
            }
        }
    }

    private fun readZipContent(appContext: Context, file: File, mediaDir: File): PreloadResult {
        try {
            if (file.length() > MAX_PRELOAD_FILE_BYTES) {
                Log.w(TAG, "Skipping zip preload for large file: ${file.name}")
                return PreloadResult("")
            }
            if (Fb3Parser.isFb3(file)) {
                val res = Fb3Parser.parseFb3(
                    file = file,
                    defaultTitle = file.nameWithoutExtension,
                    extractContent = true,
                    mediaDir = mediaDir
                )
                return PreloadResult(res.content, res.notes)
            }

            FileInputStream(file).buffered().use { fis ->
                ZipInputStream(fis).use { zis ->
                    var entry = zis.nextEntry
                    var entryCount = 0
                    while (entry != null && entryCount < ArchiveSafetyLimits.MAX_UNZIP_ENTRIES) {
                        entryCount++
                        val entryName = entry.name.replace("\\", "/").lowercase()
                        val fileName = entryName.substringAfterLast("/")
                        if (!entry.isDirectory && !entryName.contains("__macosx/") && !fileName.startsWith("._") && fileName != ".ds_store") {
                            try {
                                when {
                                    entryName.endsWith(".fb3") -> {
                                        val maxBytes = ArchiveSafetyLimits.MAX_INNER_BOOK_BYTES
                                        ArchiveSafetyLimits.checkZipEntryDeclaredSize(entry, maxBytes)
                                        val bytes = ArchiveSafetyLimits.readBytesBounded(
                                            zis,
                                            maxBytes.toInt(),
                                            throwOnOverflow = true
                                        )
                                        val res = Fb3Parser.parseBytes(
                                            bytes = bytes,
                                            defaultTitle = fileName.removeSuffix(".fb3"),
                                            extractContent = true,
                                            mediaDir = mediaDir
                                        )
                                        if (res.content.isNotBlank()) return PreloadResult(res.content, res.notes)
                                    }
                                    entryName.endsWith(".fb2") -> {
                                        val res = Fb2Parser.parseFullFb2Stream(zis, fileName.removeSuffix(".fb2"))
                                        if (res.content.isNotBlank()) {
                                            val imgIds = BookMediaHelper.collectFb2ImageIds(res.content)
                                            val resolved = if (imgIds.isNotEmpty()) {
                                                val idToUri = BookMediaHelper.extractFb2ImagesFromFile(file, mediaDir, imgIds)
                                                BookMediaHelper.resolveFb2ImagePlaceholders(res.content, idToUri)
                                            } else {
                                                res.content
                                            }
                                            return PreloadResult(resolved, res.notes)
                                        }
                                    }
                                    entryName.endsWith(".epub") -> {
                                        val maxBytes = ArchiveSafetyLimits.MAX_INNER_BOOK_BYTES
                                        ArchiveSafetyLimits.checkZipEntryDeclaredSize(entry, maxBytes)
                                        val tempEpub = File.createTempFile("preload_epub_", ".epub", appContext.cacheDir)
                                        try {
                                            tempEpub.outputStream().buffered().use { fos ->
                                                ArchiveSafetyLimits.copyBounded(zis, fos, maxBytes)
                                            }
                                            val res = EpubParser.parseForReader(
                                                file = tempEpub,
                                                defaultTitle = fileName.removeSuffix(".epub"),
                                                mediaDir = mediaDir
                                            )
                                            if (res.content.isNotBlank()) return PreloadResult(res.content, res.notes)
                                        } finally {
                                            tempEpub.delete()
                                        }
                                    }
                                    entryName.endsWith(".mobi") || entryName.endsWith(".azw") || entryName.endsWith(".azw3") -> {
                                        val maxBytes = ArchiveSafetyLimits.MAX_INNER_BOOK_BYTES
                                        ArchiveSafetyLimits.checkZipEntryDeclaredSize(entry, maxBytes)
                                        val bytes = ArchiveSafetyLimits.readBytesBounded(
                                            zis,
                                            maxBytes.toInt(),
                                            throwOnOverflow = true
                                        )
                                        val res = MobiParser.parseBytes(bytes, fileName.substringBeforeLast("."))
                                        if (res.content.isNotBlank()) return PreloadResult(res.content, res.notes)
                                    }
                                    entryName.endsWith(".xml") || entryName.endsWith(".html") || entryName.endsWith(".htm") -> {
                                        val decoded = decodeStreamToStringWithLimit(zis)
                                        if (decoded.isNotBlank()) return PreloadResult(decoded)
                                    }
                                }
                            } catch (entryErr: IOException) {
                                Log.w(TAG, "Skipped oversized/unreadable preload entry ${entry.name}", entryErr)
                            }
                        }
                        entry = zis.nextEntry
                    }
                }
            }
        } catch (e: OutOfMemoryError) {
            Log.e(TAG, "Out of memory while reading zip ${file.name}", e)
            System.gc()
        } catch (e: Exception) {
            Log.e(TAG, "Error preloading zip file ${file.name}", e)
        }
        return PreloadResult("")
    }

    private fun decodeFileToStringWithLimit(file: File, maxBytes: Int = 5 * 1024 * 1024): String {
        try {
            FileInputStream(file).use { fis ->
                return decodeStreamToStringWithLimit(fis, maxBytes)
            }
        } catch (e: OutOfMemoryError) {
            Log.e(TAG, "Out of memory while decoding file ${file.name}", e)
            System.gc()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decode file ${file.name}", e)
        }
        return ""
    }

    private fun decodeStreamToStringWithLimit(input: InputStream, maxBytes: Int = 5 * 1024 * 1024): String {
        try {
            val bytes = ArchiveSafetyLimits.readBytesBounded(input, maxBytes, throwOnOverflow = false)

            try {
                val headerSize = if (bytes.size > 1024) 1024 else bytes.size
                val header = String(bytes, 0, headerSize, java.nio.charset.StandardCharsets.ISO_8859_1)
                val match = XML_ENCODING_REGEX.find(header)
                if (match != null) {
                    val encName = match.groupValues[1].trim()
                    try {
                        return String(bytes, java.nio.charset.Charset.forName(encName))
                    } catch (_: Exception) {
                        // fall through
                    }
                }
            } catch (_: Exception) {
                // ignore and fallback
            }

            try {
                val utf8Decoder = java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                utf8Decoder.onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                val charBuffer = utf8Decoder.decode(java.nio.ByteBuffer.wrap(bytes))
                return charBuffer.toString()
            } catch (e: OutOfMemoryError) {
                Log.e(TAG, "Out of memory while decoding UTF-8 string", e)
                System.gc()
            } catch (e: Exception) {
                try {
                    return String(bytes, java.nio.charset.Charset.forName("Windows-1251"))
                } catch (_: Exception) {
                    return String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1)
                }
            }
        } catch (e: OutOfMemoryError) {
            Log.e(TAG, "Out of memory while decoding stream", e)
            System.gc()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decode stream", e)
        }

        return ""
    }
}
