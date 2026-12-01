package com.nightread.app.data

import android.content.Context
import android.util.Log
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

object Sha1Helper {
    private const val TAG = "Sha1Helper"

    fun computeSha1(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-1")
        val hash = digest.digest(bytes)
        return hash.joinToString("") { "%02x".format(it) }
    }

    fun computeSha1Stream(inputStream: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-1")
        val data = ByteArray(65536)
        var nRead: Int
        while (inputStream.read(data, 0, data.size).also { nRead = it } != -1) {
            digest.update(data, 0, nRead)
        }
        val hash = digest.digest()
        return hash.joinToString("") { "%02x".format(it) }
    }

    fun computeSha1FileNio(file: File): String? {
        return try {
            file.inputStream().buffered().use { computeSha1Stream(it) }
        } catch (e: Throwable) {
            Log.e(TAG, "Error in computeSha1FileNio for ${file.name}", e)
            null
        }
    }

    fun computeSha1FromContent(file: File): String? {
        return try {
            val lowerName = file.name.lowercase()
            if (lowerName.endsWith(".fb2.zip") || lowerName.endsWith(".fb3.zip") || lowerName.endsWith(".fbz") || lowerName.endsWith(".zip")) {
                val isGenericZip = lowerName.endsWith(".zip") &&
                    !lowerName.endsWith(".fb2.zip") &&
                    !lowerName.endsWith(".fb3.zip")

                if (isGenericZip && !com.nightread.app.scanner.processors.ZipProcessor.hasSupportedBookInside(file)) {
                    return null
                }

                // Prefer ZipFile (UTF-8 then CP866 fallback for legacy Cyrillic zips)
                val charsets = listOf(Charsets.UTF_8, java.nio.charset.Charset.forName("CP866"))
                for (charset in charsets) {
                    try {
                        java.util.zip.ZipFile(file, charset).use { zf ->
                            val entries = zf.entries()
                            var entriesChecked = 0
                            var isContainerBook = false
                            while (entries.hasMoreElements() && entriesChecked++ < 200) {
                                val entry = entries.nextElement()
                                if (entry.isDirectory) continue
                                val entryName = entry.name.replace("\\", "/").lowercase()
                                if (entryName.contains("__macosx/") || entryName.substringAfterLast("/").startsWith("._")) continue
                                if (entryName.endsWith(".fb2") || entryName.endsWith(".fb3") ||
                                    entryName.endsWith(".epub") || entryName.endsWith(".mobi") ||
                                    entryName.endsWith(".azw") || entryName.endsWith(".azw3")
                                ) {
                                    return zf.getInputStream(entry).buffered().use { computeSha1Stream(it) }
                                }
                                if (entryName == "meta-inf/container.xml" || entryName == "fb3/description.xml") {
                                    isContainerBook = true
                                }
                            }
                            if (isContainerBook) {
                                return computeSha1FileNio(file)
                            }
                        }
                        break
                    } catch (_: Throwable) {
                        // try next charset
                    }
                }

                // Fallback to ZipInputStream
                try {
                    ZipInputStream(file.inputStream().buffered()).use { zip ->
                        var entry = zip.nextEntry
                        var entriesChecked = 0
                        while (entry != null && entriesChecked++ < 100) {
                            val entryName = entry.name.lowercase()
                            if (!entry.isDirectory && (entryName.endsWith(".fb2") || entryName.endsWith(".fb3"))) {
                                return computeSha1Stream(zip)
                            }
                            entry = zip.nextEntry
                        }
                    }
                } catch (_: Throwable) {}

                // Only allow hashing the zip archive itself for explicit .fb2.zip/.fb3.zip/.fbz
                if (!isGenericZip) computeSha1FileNio(file) else null
            } else {
                computeSha1FileNio(file)
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Error calculating SHA-1", e)
            null
        }
    }
}
