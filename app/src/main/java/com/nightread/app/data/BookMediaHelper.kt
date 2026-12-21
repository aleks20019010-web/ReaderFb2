package com.nightread.app.data

import android.content.Context
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.SequenceInputStream
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * Помощник для хранения и извлечения иллюстраций книг и карты сносок в кэше читалки.
 */
object BookMediaHelper {
    private const val TAG = "BookMediaHelper"
    private const val MAX_SINGLE_BINARY_B64_CHARS = 3 * 1024 * 1024 // ~2.2 MB binary image
    private const val MAX_TOTAL_DECODED_BYTES = 16L * 1024L * 1024L // 16 MB cap per book
    private const val MAX_IMAGES_PER_BOOK = 60

    private val FB2_IMG_MARKER_REGEX = Regex("\\[\\[NR_IMG:([^\\]]+)\\]\\]")
    private val ENCODING_REGEX = Regex("encoding\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
    private val BINARY_ATTR_ID_REGEX = Regex("\\bid\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
    private val BINARY_ATTR_CT_REGEX = Regex("\\bcontent-type\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)

    fun getMediaDir(context: Context, sha1: String): File {
        val safeSha1 = sha1.ifBlank { "default" }.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val dir = File(context.cacheDir, "reader_media/$safeSha1")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    fun getNotesCacheFile(context: Context, sha1: String): File {
        val safeSha1 = sha1.ifBlank { "default" }.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(context.cacheDir, "$safeSha1.notes.v2.json")
    }

    fun saveNotes(context: Context, sha1: String, notes: Map<String, String>) {
        if (sha1.isBlank()) return
        try {
            val file = getNotesCacheFile(context, sha1)
            val json = JSONObject()
            for ((k, v) in notes) {
                val cleanKey = k.trim().removePrefix("#")
                val cleanVal = v.trim()
                if (cleanKey.isNotEmpty() && cleanVal.isNotEmpty()) {
                    json.put(cleanKey, cleanVal)
                }
            }
            file.writeText(json.toString(), Charsets.UTF_8)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save notes cache for $sha1", e)
        }
    }

    fun loadNotes(context: Context, sha1: String): Map<String, String> {
        if (sha1.isBlank()) return emptyMap()
        val file = getNotesCacheFile(context, sha1)
        if (!file.exists()) return emptyMap()
        return try {
            val raw = file.readText(Charsets.UTF_8)
            if (raw.isBlank()) return emptyMap()
            val json = JSONObject(raw)
            val out = LinkedHashMap<String, String>(json.length())
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val valStr = json.optString(key, "").trim()
                if (key.isNotEmpty() && valStr.isNotEmpty()) {
                    out[key] = valStr
                }
            }
            out
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load notes cache for $sha1", e)
            emptyMap()
        }
    }

    fun lookupNote(notes: Map<String, String>, hrefOrId: String): String? {
        if (notes.isEmpty() || hrefOrId.isBlank()) return null
        val raw = hrefOrId.trim()
        val noHash = raw.substringAfter('#', raw).trim()
        val candidates = listOfNotNull(
            raw.removePrefix("#").takeIf { it.isNotEmpty() },
            noHash.takeIf { it.isNotEmpty() },
            noHash.substringAfterLast('/').takeIf { it.isNotEmpty() },
            noHash.substringAfterLast(':').takeIf { it.isNotEmpty() }
        ).distinct()

        for (cand in candidates) {
            notes[cand]?.takeIf { it.isNotBlank() }?.let { return it }
        }
        val lowerMap = notes.entries.associateBy({ it.key.lowercase(Locale.ROOT) }, { it.value })
        for (cand in candidates) {
            lowerMap[cand.lowercase(Locale.ROOT)]?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return null
    }

    fun collectFb2ImageIds(content: String): Set<String> {
        if (!content.contains("[[NR_IMG:")) return emptySet()
        val ids = LinkedHashSet<String>()
        for (match in FB2_IMG_MARKER_REGEX.findAll(content)) {
            val id = match.groupValues[1].trim().removePrefix("#")
            if (id.isNotEmpty()) {
                ids.add(id)
            }
        }
        return ids
    }

    fun resolveFb2ImagePlaceholders(content: String, idToUri: Map<String, String>): String {
        if (!content.contains("[[NR_IMG:")) return content
        return FB2_IMG_MARKER_REGEX.replace(content) { match ->
            val rawId = match.groupValues[1].trim().removePrefix("#")
            val uri = idToUri[rawId]
                ?: idToUri.entries.firstOrNull { it.key.equals(rawId, ignoreCase = true) }?.value
            if (!uri.isNullOrBlank()) {
                "\n\n<img class=\"book-illustration\" src=\"$uri\" alt=\"\" />\n\n"
            } else {
                ""
            }
        }
    }

    fun extractFb2ImagesFromFile(
        file: File,
        mediaDir: File,
        wantedIds: Set<String>
    ): Map<String, String> {
        if (!file.exists() || wantedIds.isEmpty()) return emptyMap()
        return try {
            val lowerName = file.name.lowercase(Locale.ROOT)
            if (lowerName.endsWith(".zip") || lowerName.endsWith(".fbz") || lowerName.endsWith(".fb2.zip")) {
                FileInputStream(file).use { fis ->
                    ZipInputStream(BufferedInputStream(fis)).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            val eName = entry.name.lowercase(Locale.ROOT)
                            if (!entry.isDirectory && !eName.contains("__macosx/") && eName.endsWith(".fb2")) {
                                val res = extractFb2ImagesFromStream(zis, mediaDir, wantedIds)
                                if (res.isNotEmpty()) return res
                            }
                            entry = zis.nextEntry
                        }
                    }
                }
                emptyMap()
            } else {
                FileInputStream(file).use { fis ->
                    extractFb2ImagesFromStream(BufferedInputStream(fis), mediaDir, wantedIds)
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Failed extracting FB2 images from ${file.name}", e)
            emptyMap()
        }
    }

    fun extractFb2ImagesFromStream(
        stream: InputStream,
        mediaDir: File,
        wantedIds: Set<String>
    ): Map<String, String> {
        if (wantedIds.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        try {
            val header = ByteArray(2048)
            var headerRead = 0
            while (headerRead < header.size) {
                val r = stream.read(header, headerRead, header.size - headerRead)
                if (r <= 0) break
                headerRead += r
            }
            if (headerRead <= 0) return emptyMap()
            val actualHeader = if (headerRead == header.size) header else header.copyOf(headerRead)
            val charset = detectCharset(actualHeader)
            val combined = SequenceInputStream(ByteArrayInputStream(actualHeader), stream)
            val reader = java.io.BufferedReader(java.io.InputStreamReader(combined, charset), 32768)

            val wantedLower = wantedIds.associateBy { it.lowercase(Locale.ROOT) }
            val window = StringBuilder(65536)
            val buf = CharArray(16384)
            var totalDecodedBytes = 0L

            while (result.size < wantedIds.size && result.size < MAX_IMAGES_PER_BOOK && totalDecodedBytes < MAX_TOTAL_DECODED_BYTES) {
                val binStart = window.indexOf("<binary", 0, ignoreCase = true)
                if (binStart != -1) {
                    if (binStart > 0) {
                        window.delete(0, binStart)
                    }
                    var tagClose = window.indexOf('>')
                    while (tagClose == -1) {
                        val n = reader.read(buf)
                        if (n <= 0) break
                        window.append(buf, 0, n)
                        tagClose = window.indexOf('>')
                        if (window.length > 8192 && tagClose == -1) break
                    }
                    if (tagClose == -1) break

                    val openTag = window.substring(0, tagClose + 1)
                    val rawId = BINARY_ATTR_ID_REGEX.find(openTag)?.groupValues?.get(1)?.trim()?.removePrefix("#")
                    val contentType = BINARY_ATTR_CT_REGEX.find(openTag)?.groupValues?.get(1)?.trim()

                    val canonicalId = rawId?.let { id ->
                        if (wantedIds.contains(id)) id else wantedLower[id.lowercase(Locale.ROOT)]
                    }

                    // Discard opening tag
                    window.delete(0, tagClose + 1)

                    if (canonicalId == null) {
                        // Fast skip until </binary>
                        while (true) {
                            val endIdx = window.indexOf("</binary>", 0, ignoreCase = true)
                            if (endIdx != -1) {
                                window.delete(0, endIdx + 9)
                                break
                            }
                            if (window.length > 32) {
                                window.delete(0, window.length - 16)
                            }
                            val n = reader.read(buf)
                            if (n <= 0) break
                            window.append(buf, 0, n)
                        }
                        continue
                    }

                    // Read base64 payload until </binary>
                    val b64 = StringBuilder()
                    var oversized = false
                    var foundEnd = false
                    while (!foundEnd) {
                        val endIdx = window.indexOf("</binary>", 0, ignoreCase = true)
                        if (endIdx != -1) {
                            if (!oversized && b64.length + endIdx <= MAX_SINGLE_BINARY_B64_CHARS) {
                                b64.append(window, 0, endIdx)
                            } else {
                                oversized = true
                            }
                            window.delete(0, endIdx + 9)
                            foundEnd = true
                        } else {
                            val safeFlush = (window.length - 16).coerceAtLeast(0)
                            if (safeFlush > 0) {
                                if (!oversized && b64.length + safeFlush <= MAX_SINGLE_BINARY_B64_CHARS) {
                                    b64.append(window, 0, safeFlush)
                                } else {
                                    oversized = true
                                }
                                window.delete(0, safeFlush)
                            }
                            val n = reader.read(buf)
                            if (n <= 0) break
                            window.append(buf, 0, n)
                        }
                    }

                    if (!oversized && b64.isNotEmpty()) {
                        val savedUri = saveBase64Image(mediaDir, canonicalId, contentType, b64.toString())
                        if (savedUri != null) {
                            result[canonicalId] = savedUri.first
                            totalDecodedBytes += savedUri.second
                        }
                    }
                } else {
                    if (window.length > 32) {
                        window.delete(0, window.length - 16)
                    }
                    val n = reader.read(buf)
                    if (n <= 0) break
                    window.append(buf, 0, n)
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Stream binary scan stopped: ${e.message}")
        }
        return result
    }

    fun saveRawImageBytes(
        mediaDir: File,
        logicalKey: String,
        bytes: ByteArray,
        hintExtension: String? = null
    ): String? {
        if (bytes.isEmpty() || bytes.size > 4 * 1024 * 1024) return null
        return try {
            if (!mediaDir.exists()) mediaDir.mkdirs()
            val ext = resolveExtension(hintExtension, null, bytes)
            val fileName = "${sha256Short(logicalKey)}.$ext"
            val outFile = File(mediaDir, fileName)
            if (!outFile.exists() || outFile.length() == 0L) {
                outFile.writeBytes(bytes)
            }
            "file://${outFile.absolutePath}"
        } catch (e: Exception) {
            Log.w(TAG, "Failed saving image bytes for $logicalKey", e)
            null
        }
    }

    private fun saveBase64Image(
        mediaDir: File,
        id: String,
        contentType: String?,
        b64Raw: String
    ): Pair<String, Long>? {
        return try {
            val bytes = Base64.decode(b64Raw, Base64.DEFAULT)
            if (bytes.isEmpty()) return null
            if (!mediaDir.exists()) mediaDir.mkdirs()
            val ext = resolveExtension(id.substringAfterLast('.', ""), contentType, bytes)
            val outFile = File(mediaDir, "${sha256Short(id)}.$ext")
            outFile.writeBytes(bytes)
            "file://${outFile.absolutePath}" to bytes.size.toLong()
        } catch (e: Exception) {
            Log.w(TAG, "Failed decoding FB2 binary '$id': ${e.message}")
            null
        }
    }

    private fun resolveExtension(extHint: String?, contentType: String?, bytes: ByteArray): String {
        val ct = contentType?.lowercase(Locale.ROOT).orEmpty()
        when {
            ct.contains("png") -> return "png"
            ct.contains("webp") -> return "webp"
            ct.contains("gif") -> return "gif"
            ct.contains("jpeg") || ct.contains("jpg") -> return "jpg"
        }
        if (bytes.size >= 4) {
            if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte()) return "png"
            if (bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte()) return "gif"
            if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) return "jpg"
        }
        val cleaned = extHint?.lowercase(Locale.ROOT)?.replace(Regex("[^a-z0-9]"), "").orEmpty()
        return when (cleaned) {
            "png", "jpg", "jpeg", "webp", "gif" -> if (cleaned == "jpeg") "jpg" else cleaned
            else -> "jpg"
        }
    }

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(10).joinToString("") { "%02x".format(it) }
    }

    private fun detectCharset(bytes: ByteArray): Charset {
        return try {
            val prefix = String(bytes, 0, minOf(300, bytes.size), Charsets.ISO_8859_1)
            val enc = ENCODING_REGEX.find(prefix)?.groupValues?.get(1)?.trim()
            if (!enc.isNullOrBlank()) Charset.forName(enc) else Charsets.UTF_8
        } catch (_: Exception) {
            Charsets.UTF_8
        }
    }
}
