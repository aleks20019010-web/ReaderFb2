package com.nightread.app.data

import android.content.Context
import android.util.Log
import com.nightread.app.scanner.processors.ZipProcessor
import com.nightread.app.service.Fb2CoverExtractor
import com.nightread.app.service.Fb2Parser
import com.nightread.app.service.Fb3Parser
import com.nightread.app.service.MobiParser
import com.nightread.app.service.NewCoverExtractor
import java.io.File
import java.util.Locale

/**
 * Единый валидатор и парсер скачанных с облака файлов книг.
 * Гарантирует, что не-книжные .zip архивы (APK, исходники, фото, PDF/TXT-архивы)
 * никогда не попадут в библиотеку и не будут переданы сырыми байтами в Fb2Parser.
 */
object CloudBookParser {
    private const val TAG = "CloudBookParser"

    data class ParsedCloudBook(
        val sha1: String,
        val title: String,
        val author: String,
        val series: String?,
        val seriesIndex: Int?,
        val language: String,
        val coverPath: String?,
        val annotation: String?
    )

    fun parseDownloadedBook(
        tempFile: File,
        originalName: String,
        context: Context
    ): ParsedCloudBook? {
        if (!tempFile.exists() || !tempFile.isFile || tempFile.length() == 0L) return null

        val lowerName = originalName.lowercase(Locale.ROOT)
        val isZipLike = lowerName.endsWith(".zip") || lowerName.endsWith(".fbz")

        if (isZipLike) {
            if (!ZipProcessor.hasSupportedBookInside(tempFile)) {
                Log.w(TAG, "Skipping downloaded non-book archive: $originalName")
                return null
            }

            val extracted = ZipProcessor.extractInnerBookToTemp(tempFile, context.cacheDir)
            if (extracted == null) {
                Log.w(TAG, "No supported e-book entry found inside archive: $originalName")
                return null
            }

            try {
                if (extracted.tempFile != null && extracted.innerExt != null) {
                    val innerName = extracted.innerName ?: originalName
                    val parsed = parseSingleBookFile(
                        bookFile = extracted.tempFile,
                        displayName = innerName,
                        ext = extracted.innerExt,
                        precomputedSha1 = extracted.streamedInnerSha1,
                        context = context
                    )
                    if (parsed != null) return parsed
                    return null
                }

                if (extracted.isDirectFb3) {
                    return parseSingleBookFile(
                        bookFile = tempFile,
                        displayName = originalName,
                        ext = "fb3",
                        precomputedSha1 = null,
                        context = context
                    )
                }

                if (extracted.isDirectEpub) {
                    return parseSingleBookFile(
                        bookFile = tempFile,
                        displayName = originalName,
                        ext = "epub",
                        precomputedSha1 = null,
                        context = context
                    )
                }

                return null
            } finally {
                try {
                    extracted.tempFile?.delete()
                } catch (_: Throwable) {}
            }
        }

        val ext = when {
            lowerName.endsWith(".fb3") || Fb3Parser.isFb3(tempFile) -> "fb3"
            lowerName.endsWith(".epub") || EpubIdentifierHelper.isEpub(tempFile) -> "epub"
            lowerName.endsWith(".mobi") -> "mobi"
            lowerName.endsWith(".azw") -> "azw"
            lowerName.endsWith(".azw3") -> "azw3"
            lowerName.endsWith(".fb2") -> "fb2"
            else -> return null
        }

        return parseSingleBookFile(
            bookFile = tempFile,
            displayName = originalName,
            ext = ext,
            precomputedSha1 = null,
            context = context
        )
    }

    private fun parseSingleBookFile(
        bookFile: File,
        displayName: String,
        ext: String,
        precomputedSha1: String?,
        context: Context
    ): ParsedCloudBook? {
        return try {
            when (ext.lowercase(Locale.ROOT)) {
                "fb3" -> {
                    val fallbackTitle = displayName.substringBeforeLast(".").removeSuffix(".fb3")
                    val parsed = Fb3Parser.parseFb3(bookFile, fallbackTitle)
                    val sha1 = precomputedSha1?.takeIf { it.isNotBlank() }
                        ?: Sha1Helper.computeSha1FromContent(bookFile)
                        ?: Sha1Helper.computeSha1FileNio(bookFile)
                        ?: return null
                    val coverPath = if (parsed.coverBytes != null && parsed.coverBytes.isNotEmpty()) {
                        NewCoverExtractor.saveCoverBytes(parsed.coverBytes, sha1, context)
                    } else null
                    ParsedCloudBook(
                        sha1 = sha1,
                        title = parsed.title.takeIf { it.isNotBlank() } ?: fallbackTitle,
                        author = parsed.author.takeIf { it.isNotBlank() } ?: "Неизвестный автор",
                        series = parsed.series,
                        seriesIndex = parsed.seriesIndex,
                        language = parsed.language?.takeIf { it.isNotBlank() } ?: "ru",
                        coverPath = coverPath,
                        annotation = parsed.annotation?.take(1000)
                    )
                }
                "epub" -> {
                    val metadata = EpubIdentifierHelper.getEpubMetadata(bookFile)
                    val sha1 = metadata?.identifier?.takeIf { it.isNotBlank() }
                        ?: precomputedSha1?.takeIf { it.isNotBlank() }
                        ?: Sha1Helper.computeSha1FileNio(bookFile)
                        ?: return null
                    val coverPath = metadata?.coverPath?.let {
                        EpubIdentifierHelper.extractAndSaveEpubCover(bookFile, it, sha1, context)
                    }
                    ParsedCloudBook(
                        sha1 = sha1,
                        title = metadata?.title?.takeIf { it.isNotBlank() } ?: displayName.substringBeforeLast("."),
                        author = metadata?.author?.takeIf { it.isNotBlank() } ?: "Неизвестный автор",
                        series = null,
                        seriesIndex = null,
                        language = "ru",
                        coverPath = coverPath,
                        annotation = metadata?.description?.take(1000)
                    )
                }
                "mobi", "azw", "azw3" -> {
                    val fallbackTitle = displayName.substringBeforeLast(".")
                    val parsed = MobiParser.parse(bookFile, fallbackTitle)
                    val sha1 = precomputedSha1?.takeIf { it.isNotBlank() }
                        ?: Sha1Helper.computeSha1FileNio(bookFile)
                        ?: return null
                    var coverPath: String? = null
                    if (parsed.coverBytes != null && parsed.coverBytes.isNotEmpty()) {
                        try {
                            val coversDir = File(context.filesDir, "covers")
                            if (!coversDir.exists()) coversDir.mkdirs()
                            val coverFile = File(coversDir, "$sha1.jpg")
                            coverFile.writeBytes(parsed.coverBytes)
                            coverPath = coverFile.absolutePath
                        } catch (ce: Exception) {
                            Log.e(TAG, "Failed saving cover for mobi", ce)
                        }
                    }
                    ParsedCloudBook(
                        sha1 = sha1,
                        title = parsed.title.takeIf { it.isNotBlank() } ?: fallbackTitle,
                        author = parsed.author.takeIf { it.isNotBlank() } ?: "Неизвестный автор",
                        series = null,
                        seriesIndex = null,
                        language = "ru",
                        coverPath = coverPath,
                        annotation = null
                    )
                }
                "fb2" -> {
                    val meta = bookFile.inputStream().buffered().use { input ->
                        Fb2Parser.parse(input, displayName)
                    }
                    val sha1 = precomputedSha1?.takeIf { it.isNotBlank() }
                        ?: Sha1Helper.computeSha1FileNio(bookFile)
                        ?: return null
                    val coverPath = try {
                        bookFile.inputStream().buffered().use { input ->
                            Fb2CoverExtractor.extract(input, sha1, context)
                        }
                    } catch (_: Throwable) {
                        null
                    }
                    val cleanTitle = meta.title.takeIf { it.isNotBlank() }
                        ?: displayName.substringBeforeLast(".")
                    val cleanAuthor = meta.author.takeIf { it.isNotBlank() && !it.equals("Unknown Author", true) }
                        ?: "Неизвестный автор"
                    ParsedCloudBook(
                        sha1 = sha1,
                        title = cleanTitle,
                        author = cleanAuthor,
                        series = meta.series,
                        seriesIndex = meta.seriesIndex,
                        language = meta.language?.takeIf { it.isNotBlank() } ?: "ru",
                        coverPath = coverPath,
                        annotation = meta.annotation?.take(1000)
                    )
                }
                else -> null
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed parsing downloaded book $displayName (ext=$ext)", e)
            null
        }
    }
}
