package com.nightread.app.data

import java.io.File

object BookFormatHelper {
    // Ebook formats displayed in the main Library screen
    val EBOOK_EXTENSIONS = setOf(
        "fb2", "fb3", "zip", "epub", "mobi", "azw", "azw3"
    )

    fun isEbook(filePath: String?): Boolean {
        if (filePath == null) return false
        val ext = File(filePath).extension.lowercase()
        // Special cases: fb2.zip or fb3.zip are ebooks
        if (filePath.lowercase().endsWith(".fb2.zip") || filePath.lowercase().endsWith(".fb3.zip")) return true
        return EBOOK_EXTENSIONS.contains(ext)
    }

    fun isWebViewBook(filePath: String?): Boolean {
        if (filePath == null) return false
        var ext = File(filePath).extension.lowercase()
        
        if (ext.isEmpty() || ext == "bin") {
            try {
                val file = File(filePath)
                if (file.exists() && file.length() > 4) {
                    val stream = java.io.FileInputStream(file)
                    val header = ByteArray(4)
                    stream.read(header)
                    stream.close()
                    if (header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte()) {
                        ext = "jpg"
                    } else if (header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte() && header[2] == 3.toByte() && header[3] == 4.toByte()) {
                        ext = "zip"
                    }
                }
            } catch (e: Exception) {}
        }
        
        if (filePath.lowercase().endsWith(".fb2.zip") || filePath.lowercase().endsWith(".fb3.zip")) return true
        if (ext == "jpg" || ext == "jpeg" || ext == "png" || ext == "gif") return false
        // All supported formats are rendered via WebView
        return EBOOK_EXTENSIONS.contains(ext)
    }

    private const val MAX_GENERIC_ZIP_BYTES = 50L * 1024 * 1024 // 50 MB

    private val NON_BOOK_ZIP_NAME_REGEX = Regex(
        "(?:^|[._\\-\\s])(?:apk|release|debug|backup|backups|firmware|driver|drivers|setup|installer|hisuite|magisk|twrp|gapps|sdk|jdk|android|screenshot|screenshots|dcim|photos?|camera)(?:$|[._\\-\\s\\d])" +
            "|-(?:main|master|dev|develop|release)\\.zip$" +
            "|^(?:img|dsc|vid|pxl|mvimg|wp|snap)_" +
            "|\\.a[46]\\.zip$",
        RegexOption.IGNORE_CASE
    )

    fun isSupported(filePath: String?): Boolean {
        return isEbook(filePath)
    }

    /**
     * Предварительная фильтрация файлов в облаке (до скачивания с Яндекс Диска).
     * Пропускает все явные форматы книг и отсекает очевидные не-книжные .zip архивы
     * (APK, исходники GitHub *-main.zip, фото IMG_*.zip, PDF-архивы *.a6.zip, бэкапы).
     */
    fun isCloudBookCandidate(fileName: String?, fileSize: Long? = null): Boolean {
        if (fileName.isNullOrBlank()) return false
        val lower = fileName.trim().lowercase()
        if (lower.startsWith(".")) return false

        if (lower.endsWith(".fb2") ||
            lower.endsWith(".fb2.zip") ||
            lower.endsWith(".fb3") ||
            lower.endsWith(".fb3.zip") ||
            lower.endsWith(".epub") ||
            lower.endsWith(".mobi") ||
            lower.endsWith(".azw") ||
            lower.endsWith(".azw3") ||
            lower.endsWith(".fbz")
        ) {
            return true
        }

        if (lower.endsWith(".zip")) {
            if (fileSize != null && fileSize > MAX_GENERIC_ZIP_BYTES) return false
            if (NON_BOOK_ZIP_NAME_REGEX.containsMatchIn(lower)) return false
            return true
        }

        return false
    }
}
