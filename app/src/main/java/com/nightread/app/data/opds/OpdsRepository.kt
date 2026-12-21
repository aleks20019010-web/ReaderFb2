package com.nightread.app.data.opds

import android.content.Context
import android.net.Uri
import com.nightread.app.data.AppDatabase
import com.nightread.app.data.BookDeduplicator
import com.nightread.app.scanner.LibraryScanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

object OpdsRepository {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private fun Request.Builder.applyCatalogHeaders(catalog: OpdsCatalog): Request.Builder {
        header("User-Agent", "NightRead/1.0 (Android OPDS Client)")
        header("Accept", "application/atom+xml, application/xml, text/xml, */*;q=0.8")
        if (catalog.username.isNotBlank()) {
            header("Authorization", Credentials.basic(catalog.username, catalog.password))
        }
        return this
    }

    suspend fun fetchFeed(catalog: OpdsCatalog, feedUrl: String): OpdsFeed = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(feedUrl)
            .applyCatalogHeaders(catalog)
            .build()

        val bodyString = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code}: ${response.message}")
            }
            response.body?.string() ?: throw IOException("Empty OPDS response")
        }

        val parsed = OpdsParser.parseFeed(bodyString, feedUrl)
        if (parsed.searchTemplateUrl == null && !parsed.openSearchDescriptorUrl.isNullOrBlank()) {
            val resolvedTemplate = runCatching {
                val osReq = Request.Builder()
                    .url(parsed.openSearchDescriptorUrl)
                    .applyCatalogHeaders(catalog)
                    .build()
                client.newCall(osReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        resp.body?.string()?.let { xml ->
                            OpdsParser.parseOpenSearchTemplate(xml, parsed.openSearchDescriptorUrl)
                        }
                    } else null
                }
            }.getOrNull()
            if (!resolvedTemplate.isNullOrBlank()) {
                return@withContext parsed.copy(searchTemplateUrl = resolvedTemplate)
            }
        }
        parsed
    }

    suspend fun searchFeed(catalog: OpdsCatalog, searchTemplateUrl: String, query: String): OpdsFeed {
        val encoded = Uri.encode(query.trim())
        val searchUrl = searchTemplateUrl
            .replace("{searchTerms}", encoded, ignoreCase = true)
            .replace("{searchTerms?}", encoded, ignoreCase = true)
        return fetchFeed(catalog, searchUrl)
    }

    suspend fun downloadAndImportBook(
        context: Context,
        catalog: OpdsCatalog,
        entry: OpdsEntry,
        acquisition: OpdsAcquisition,
        skipIfDeleted: Boolean = false,
        markAsNew: Boolean = true,
        onProgress: (Int) -> Unit = {}
    ): OpdsDownloadResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        var tempFile: File? = null
        var resolvedExt = acquisition.extension.ifBlank { "epub" }
        try {
            val request = Request.Builder()
                .url(acquisition.href)
                .applyCatalogHeaders(catalog)
                .build()

            val response = client.newCall(request).execute()
            response.use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext OpdsDownloadResult(
                        success = false,
                        message = "HTTP ${resp.code}"
                    )
                }
                val body = resp.body ?: return@withContext OpdsDownloadResult(
                    success = false,
                    message = "Empty file response"
                )
                resolvedExt = resolveExtension(
                    acquisition = acquisition,
                    contentDisposition = resp.header("Content-Disposition"),
                    contentType = resp.header("Content-Type")
                )
                val contentLength = body.contentLength()
                tempFile = File.createTempFile("opds_", ".$resolvedExt", appContext.cacheDir)
                body.byteStream().use { input ->
                    tempFile!!.outputStream().use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var bytesReadTotal = 0L
                        var lastPct = -1
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            bytesReadTotal += read
                            if (contentLength > 0) {
                                val pct = ((bytesReadTotal * 100L) / contentLength).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct)
                                }
                            }
                        }
                    }
                }
            }

            val downloaded = tempFile ?: return@withContext OpdsDownloadResult(
                success = false,
                message = "Download failed"
            )

            val db = AppDatabase.getDatabase(appContext)
            val bookDao = db.bookDao()
            val scanner = LibraryScanner.getInstance(appContext, bookDao)
            val parsedBook = scanner.processSingleFile(downloaded)
            if (parsedBook == null) {
                downloaded.delete()
                return@withContext OpdsDownloadResult(
                    success = false,
                    message = "Unsupported or corrupted book file"
                )
            }

            val resolvedTitle = parsedBook.title.takeIf { it.isNotBlank() && !it.startsWith("opds_") }
                ?: entry.title
            val resolvedAuthor = parsedBook.author?.takeIf { it.isNotBlank() && it != "Неизвестный автор" }
                ?: entry.authors.ifBlank { parsedBook.author }

            val candidateBook = parsedBook.copy(
                title = resolvedTitle,
                author = resolvedAuthor
            )

            val existingBooks = runCatching { bookDao.getAllBooksSync() }.getOrElse { emptyList() }
            val duplicate = BookDeduplicator.findDuplicate(candidateBook, existingBooks)
            if (duplicate != null) {
                val existingPath = duplicate.existing.filePath
                if (!existingPath.isNullOrBlank() && File(existingPath).exists()) {
                    val merged = BookDeduplicator.mergeDuplicate(
                        duplicate.existing,
                        candidateBook.copy(filePath = existingPath)
                    )
                    if (merged != duplicate.existing) {
                        bookDao.updateBook(merged)
                    }
                    downloaded.delete()
                    return@withContext OpdsDownloadResult(
                        success = true,
                        book = merged,
                        alreadyInLibrary = true
                    )
                }
            }

            if (skipIfDeleted) {
                val deletedSha1s = runCatching { db.deletedBookDao().getAllDeletedSha1s() }.getOrElse { emptyList() }
                if (parsedBook.sha1 in deletedSha1s) {
                    downloaded.delete()
                    return@withContext OpdsDownloadResult(
                        success = false,
                        message = "Skipped previously deleted book"
                    )
                }
            }

            val booksDir = File(appContext.filesDir, "books").apply { if (!exists()) mkdirs() }
            val permanentFile = File(booksDir, "${parsedBook.sha1}.$resolvedExt")
            try {
                downloaded.copyTo(permanentFile, overwrite = true)
                downloaded.delete()
            } catch (_: Throwable) {
                downloaded.renameTo(permanentFile)
            }
            tempFile = null

            val finalBook = candidateBook.copy(
                filePath = permanentFile.absolutePath,
                isNew = markAsNew
            )
            if (!skipIfDeleted) {
                runCatching { db.deletedBookDao().deleteBySha1s(listOf(finalBook.sha1)) }
            }
            bookDao.importOrUpdateBookReturningIsNew(finalBook)

            OpdsDownloadResult(
                success = true,
                book = finalBook,
                alreadyInLibrary = false
            )
        } catch (t: Throwable) {
            runCatching { tempFile?.delete() }
            OpdsDownloadResult(
                success = false,
                message = t.localizedMessage ?: "Download error"
            )
        }
    }

    private fun resolveExtension(
        acquisition: OpdsAcquisition,
        contentDisposition: String?,
        contentType: String?
    ): String {
        val dispositionLower = contentDisposition?.lowercase().orEmpty()
        val ctLower = contentType?.lowercase().orEmpty()
        return when {
            dispositionLower.contains(".fb2.zip") || ctLower.contains("fb2+zip") -> "fb2.zip"
            dispositionLower.contains(".fbz") -> "fbz"
            dispositionLower.contains(".fb2") || ctLower.contains("fictionbook") -> "fb2"
            dispositionLower.contains(".fb3") -> "fb3"
            dispositionLower.contains(".epub") || ctLower.contains("epub") -> "epub"
            dispositionLower.contains(".azw3") -> "azw3"
            dispositionLower.contains(".mobi") || ctLower.contains("mobipocket") -> "mobi"
            dispositionLower.contains(".zip") -> "zip"
            else -> acquisition.extension.ifBlank { "epub" }
        }
    }
}
