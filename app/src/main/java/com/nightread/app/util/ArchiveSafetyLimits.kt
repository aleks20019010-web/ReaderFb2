package com.nightread.app.util

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry

/**
 * Shared decompression and stream reading caps to prevent OOM errors and zip-bomb amplification
 * when opening or preloading malformed books and archives.
 */
object ArchiveSafetyLimits {
    const val MAX_MIMETYPE_BYTES = 256
    const val MAX_CONTAINER_XML_BYTES = 512 * 1024 // 512 KB
    const val MAX_OPF_BYTES = 4 * 1024 * 1024 // 4 MB
    const val MAX_EPUB_CHAPTER_BYTES = 8 * 1024 * 1024 // 8 MB per chapter HTML
    const val MAX_IMAGE_ENTRY_BYTES = 8 * 1024 * 1024 // 8 MB per extracted image
    const val MAX_TEXT_ENTRY_BYTES = 16 * 1024 * 1024 // 16 MB for single plain/XML entry
    const val MAX_PLAIN_FILE_BYTES = 24 * 1024 * 1024 // 24 MB for standalone text/fallback book
    const val MAX_INNER_BOOK_BYTES = 32 * 1024 * 1024L // 32 MB for nested book inside ZIP
    const val MAX_UNZIP_TOTAL_BYTES = 64L * 1024L * 1024L // 64 MB total unpacked archive size
    const val MAX_UNZIP_ENTRIES = 2000

    fun checkZipEntryDeclaredSize(entry: ZipEntry, maxBytes: Long) {
        val declared = entry.size
        if (declared > maxBytes) {
            throw IOException("Archive entry '${entry.name}' declared size ($declared) exceeds limit ($maxBytes)")
        }
    }

    fun readBytesBounded(
        input: InputStream,
        maxBytes: Int,
        throwOnOverflow: Boolean = false
    ): ByteArray {
        require(maxBytes >= 0) { "maxBytes must be non-negative" }
        if (maxBytes == 0) return ByteArray(0)

        val out = ByteArrayOutputStream(minOf(maxBytes, 16 * 1024))
        val buffer = ByteArray(8 * 1024)
        var total = 0

        while (total < maxBytes) {
            val remaining = maxBytes - total
            val toRead = minOf(buffer.size, remaining)
            val read = input.read(buffer, 0, toRead)
            if (read == -1) {
                return out.toByteArray()
            }
            out.write(buffer, 0, read)
            total += read
        }

        if (throwOnOverflow) {
            val extra = input.read()
            if (extra != -1) {
                throw IOException("Stream exceeds safe limit of $maxBytes bytes")
            }
        }
        return out.toByteArray()
    }

    fun readTextBounded(
        input: InputStream,
        maxBytes: Int,
        charset: Charset = Charsets.UTF_8,
        throwOnOverflow: Boolean = false
    ): String {
        val bytes = readBytesBounded(input, maxBytes, throwOnOverflow)
        return String(bytes, charset)
    }

    fun copyBounded(
        input: InputStream,
        output: OutputStream,
        maxBytes: Long
    ): Long {
        require(maxBytes >= 0L) { "maxBytes must be non-negative" }
        val buffer = ByteArray(8 * 1024)
        var total = 0L

        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                throw IOException("Copied stream exceeds safe limit of $maxBytes bytes")
            }
            output.write(buffer, 0, read)
        }
        return total
    }

    fun isPathInsideDirectory(targetDir: File, candidateFile: File): Boolean {
        val baseCanonical = runCatching { targetDir.canonicalPath }.getOrNull() ?: return false
        val targetCanonical = runCatching { candidateFile.canonicalPath }.getOrNull() ?: return false
        val prefix = if (baseCanonical.endsWith(File.separator)) baseCanonical else baseCanonical + File.separator
        return targetCanonical == baseCanonical || targetCanonical.startsWith(prefix)
    }
}
