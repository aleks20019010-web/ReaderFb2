package com.nightread.app.ui

import android.os.Bundle
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.lifecycle.lifecycleScope
import com.nightread.app.R
import com.nightread.app.MainActivity
import com.nightread.app.data.AppDatabase
import com.nightread.app.data.NoteManager
import com.nightread.app.data.SettingsManager
import com.nightread.app.data.DictionaryDownloader
import android.content.Intent
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withContext
import java.io.File

class BookReaderActivity : FragmentActivity() {

    private var openedBookTitle: String = ""
    private var openedBookSha1: String = ""
    private var openedBookText: String = ""
    private var hasBookLoadError: Boolean = false
    private var cloudCheckDone: Boolean = false
    private var readingSessionStartMs: Long = 0L
    var currentCharOffset: Int = 0
    var suppressLastBookRecord: Boolean = false
    var onNextPage: (() -> Unit)? = null
    var onPrevPage: (() -> Unit)? = null

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN ||
            event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP
        ) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                when (event.keyCode) {
                    android.view.KeyEvent.KEYCODE_VOLUME_DOWN -> onNextPage?.invoke()
                    android.view.KeyEvent.KEYCODE_VOLUME_UP -> onPrevPage?.invoke()
                }
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT

        val insetsController = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        insetsController.hide(androidx.core.view.WindowInsetsCompat.Type.statusBars())
        insetsController.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        val sha1 = intent.getStringExtra("BOOK_SHA1") ?: ""
        val initialNavigateOffset = intent.getIntExtra("NAVIGATE_TO_OFFSET", -1)
        openedBookSha1 = sha1
        if (sha1.isNotEmpty()) {
            com.nightread.app.data.SyncSettingsManager.recordLastReadBook(this, sha1)
            SettingsManager.setLastReadBookSha1(this, sha1)
            com.nightread.app.data.SafeProgressManager.getInstance(applicationContext).saveLastOpenedBookId(sha1)
            com.nightread.app.util.LauncherShortcutHelper.refresh(applicationContext)
        }

        setContent {
            var bookTitle by remember { mutableStateOf("Загрузка книги...") }
            var authorName by remember { mutableStateOf("") }
            var bookText by remember { mutableStateOf("") }
            var bookNotesMap by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
            var isLoading by remember { mutableStateOf(true) }
            var hasLoadError by remember { mutableStateOf(false) }

            LaunchedEffect(sha1) {
                if (sha1.isNotEmpty()) {
                    withContext(Dispatchers.IO) {
                        try {
                            val db = AppDatabase.getDatabase(applicationContext)
                            val book = db.bookDao().getBookBySha1(sha1)
                            if (book != null) {
                                bookTitle = book.title ?: "Без названия"
                                authorName = book.author ?: ""
                                openedBookTitle = bookTitle

                                val memCached = com.nightread.app.data.ReaderDocumentCache.getRawContent(sha1)
                                if (!memCached.isNullOrEmpty()) {
                                    bookText = memCached
                                    hasLoadError = false
                                    hasBookLoadError = false
                                    val cachedNotes = com.nightread.app.data.ReaderDocumentCache.getNotes(sha1)
                                        ?: com.nightread.app.data.BookMediaHelper.loadNotes(applicationContext, sha1)
                                    bookNotesMap = cachedNotes
                                    if (cachedNotes.isNotEmpty()) {
                                        com.nightread.app.data.ReaderDocumentCache.putNotes(sha1, cachedNotes)
                                    }
                                    openedBookText = bookText
                                    checkCloudProgressOnOpen(sha1)
                                } else {
                                    val legacyContentFile = File(cacheDir, "$sha1.rich.content")
                                    if (legacyContentFile.exists()) {
                                        runCatching { legacyContentFile.delete() }
                                    }
                                    val contentFile = File(cacheDir, "$sha1.rich.v2.content")
                                    val rawPath = book.filePath
                                    val quickFile = rawPath?.takeIf { it.isNotEmpty() && !it.startsWith("content://") }
                                        ?.let { File(it.removePrefix("file://")) }
                                    val diskFile = if (quickFile != null && quickFile.exists() && quickFile.length() > 0L) {
                                        quickFile
                                    } else {
                                        com.nightread.app.data.BookFileResolver.resolveBookFile(applicationContext, book, db)
                                    }

                                    var cachedContent: String? = null
                                    if (contentFile.exists()) {
                                        val cached = try { contentFile.readText() } catch (e: Throwable) {
                                            android.util.Log.w("BookReaderActivity", "Failed to read cached content for $sha1", e)
                                            ""
                                        }
                                        val diskLen = diskFile?.takeIf { it.exists() }?.length() ?: 0L
                                        val looksTruncated = diskLen > 8000L && cached.length < 1500 && !cached.contains("[CHAPTER]")
                                        val missingParagraphBreaks = cached.length > 2000 && !cached.contains("\n")
                                        val hasUnresolvedMarkers = cached.contains("[[NR_IMG:")
                                        if (cached.isBlank() || cached.contains("\ufffd") || cached.startsWith("[sGv") || looksTruncated || missingParagraphBreaks || hasUnresolvedMarkers) {
                                            contentFile.delete()
                                        } else {
                                            cachedContent = cached
                                        }
                                    }

                                    var loadErrorMessage: String? = null
                                    var parsedText = ""
                                    var pendingCacheText: String? = null
                                    var pendingNotesToSave: Map<String, String>? = null
                                    if (cachedContent != null) {
                                        val fromCache = cleanHtmlContent(cachedContent)
                                        if (fromCache.isNotBlank()) {
                                            parsedText = fromCache
                                            val diskNotes = com.nightread.app.data.BookMediaHelper.loadNotes(applicationContext, sha1)
                                            bookNotesMap = diskNotes
                                            if (diskNotes.isNotEmpty()) {
                                                com.nightread.app.data.ReaderDocumentCache.putNotes(sha1, diskNotes)
                                            }
                                        } else {
                                            runCatching { contentFile.delete() }
                                        }
                                    }

                                    if (parsedText.isBlank()) {
                                        if (diskFile != null && diskFile.exists()) {
                                            val mediaDir = com.nightread.app.data.BookMediaHelper.getMediaDir(applicationContext, sha1)
                                            val ext = diskFile.extension.lowercase()
                                            val (rawText, parsedNotes) = when (ext) {
                                                "fb3" -> {
                                                    val parsed = com.nightread.app.service.Fb3Parser.parseFb3(
                                                        file = diskFile,
                                                        defaultTitle = diskFile.nameWithoutExtension,
                                                        extractContent = true,
                                                        mediaDir = mediaDir
                                                    )
                                                    parsed.content to parsed.notes
                                                }
                                                "epub" -> {
                                                    val parsed = com.nightread.app.service.EpubParser.parseForReader(
                                                        file = diskFile,
                                                        defaultTitle = diskFile.nameWithoutExtension,
                                                        mediaDir = mediaDir
                                                    )
                                                    parsed.content to parsed.notes
                                                }
                                                "fb2" -> {
                                                    val parsed = com.nightread.app.service.Fb2Parser.parseFullFb2(diskFile, diskFile.nameWithoutExtension)
                                                    val imgIds = com.nightread.app.data.BookMediaHelper.collectFb2ImageIds(parsed.content)
                                                    val resolved = if (imgIds.isNotEmpty()) {
                                                        val idToUri = com.nightread.app.data.BookMediaHelper.extractFb2ImagesFromFile(diskFile, mediaDir, imgIds)
                                                        com.nightread.app.data.BookMediaHelper.resolveFb2ImagePlaceholders(parsed.content, idToUri)
                                                    } else {
                                                        parsed.content
                                                    }
                                                    resolved to parsed.notes
                                                }
                                                "mobi", "azw", "azw3" -> {
                                                    val parsed = com.nightread.app.service.MobiParser.parse(diskFile, diskFile.nameWithoutExtension)
                                                    parsed.content to parsed.notes
                                                }
                                                "zip", "fbz" -> {
                                                    val zipRes = readZipFile(diskFile, mediaDir)
                                                    zipRes.content to zipRes.notes
                                                }
                                                else -> decodeBytesToString(diskFile.readBytes()) to emptyMap()
                                            }
                                            val cleaned = cleanHtmlContent(rawText)
                                            if (cleaned.isNotBlank()) {
                                                pendingCacheText = cleaned
                                            }
                                            bookNotesMap = parsedNotes
                                            pendingNotesToSave = parsedNotes
                                            if (parsedNotes.isNotEmpty()) {
                                                com.nightread.app.data.ReaderDocumentCache.putNotes(sha1, parsedNotes)
                                            }
                                            parsedText = cleaned
                                            if (parsedText.isBlank()) {
                                                loadErrorMessage = "Не удалось прочитать содержимое книги (файл пуст или повреждён)"
                                            }
                                        } else {
                                            loadErrorMessage = "Файл книги не найден на диске"
                                        }
                                    }

                                    if (loadErrorMessage == null && parsedText.isNotBlank()) {
                                        val dbAnnot = book.annotation
                                        if (!dbAnnot.isNullOrBlank() && !parsedText.take(4000).contains("[ANNOTATION]") && !parsedText.take(300).contains("Аннотация", ignoreCase = true)) {
                                            parsedText = "[ANNOTATION]\n$dbAnnot\n[/ANNOTATION]\n\n$parsedText"
                                        }
                                        hasLoadError = false
                                        hasBookLoadError = false
                                        bookText = parsedText
                                        com.nightread.app.data.ReaderDocumentCache.putRawContent(sha1, bookText)
                                        openedBookText = bookText
                                        if (pendingCacheText != null || pendingNotesToSave != null) {
                                            val appCtx = applicationContext
                                            val cacheToWrite = pendingCacheText
                                            val notesToWrite = pendingNotesToSave
                                            com.nightread.app.util.AppScopes.io.launch {
                                                if (cacheToWrite != null) {
                                                    try {
                                                        contentFile.writeText(cacheToWrite)
                                                    } catch (e: Exception) {
                                                        android.util.Log.w("BookReaderActivity", "Failed to write content cache for $sha1", e)
                                                    }
                                                }
                                                if (notesToWrite != null) {
                                                    try {
                                                        com.nightread.app.data.BookMediaHelper.saveNotes(appCtx, sha1, notesToWrite)
                                                    } catch (e: Exception) {
                                                        android.util.Log.w("BookReaderActivity", "Failed to save notes cache for $sha1", e)
                                                    }
                                                }
                                            }
                                        }
                                        checkCloudProgressOnOpen(sha1)
                                    } else {
                                        hasLoadError = true
                                        hasBookLoadError = true
                                        bookText = loadErrorMessage ?: "Не удалось открыть книгу"
                                        openedBookText = ""
                                    }
                                }
                            } else {
                                withContext(Dispatchers.Main) {
                                    CustomToast.show(this@BookReaderActivity, "Книга не найдена, открываем библиотеку")
                                    startActivity(Intent(this@BookReaderActivity, MainActivity::class.java).apply {
                                        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                                    })
                                    finish()
                                }
                            }
                        } catch (e: Exception) {
                            android.util.Log.w("BookReaderActivity", "Error loading book", e)
                            withContext(Dispatchers.Main) {
                                CustomToast.show(this@BookReaderActivity, "Ошибка открытия книги, возвращаемся в библиотеку")
                                startActivity(Intent(this@BookReaderActivity, MainActivity::class.java).apply {
                                    flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                                })
                                finish()
                            }
                        } finally {
                            isLoading = false
                        }
                    }
                } else {
                    hasLoadError = true
                    hasBookLoadError = true
                    bookTitle = "Ошибка"
                    bookText = "Не указан идентификатор книги"
                    openedBookText = ""
                    isLoading = false
                }
            }

            ReaderComposeScreen(
                sha1 = sha1,
                bookTitle = bookTitle,
                authorAndChapter = if (authorName.isNotEmpty()) authorName else "Чтение",
                mainText = bookText,
                notesMap = bookNotesMap,
                isLoading = isLoading,
                hasLoadError = hasLoadError,
                initialOffsetExtra = initialNavigateOffset,
                onBackClick = { finish() }
            )
        }
    }

    fun navigateToParagraph(paragraphIndex: Int) {
        CustomToast.show(this, "Переход к абзацу ${paragraphIndex + 1}", Toast.LENGTH_SHORT)
    }

    fun loadPage(pageIndex: Int) {
        CustomToast.show(this, "Переход к странице ${pageIndex + 1}", Toast.LENGTH_SHORT)
    }

    val navigationEvents = MutableSharedFlow<Int>(extraBufferCapacity = 1)

    fun navigateToOffset(offset: Int) {
        navigationEvents.tryEmit(offset)
    }

    private fun checkCloudProgressOnOpen(sha1: String) {
        if (cloudCheckDone || sha1.isBlank()) return
        cloudCheckDone = true
        lifecycleScope.launch {
            kotlinx.coroutines.delay(300L)
            if (isFinishing || isDestroyed) return@launch
            val check = try {
                kotlinx.coroutines.withTimeoutOrNull(10_000L) {
                    com.nightread.app.data.CloudProgressSyncHelper.inspectCloudProgressForBook(
                        applicationContext,
                        sha1
                    )
                }
            } catch (_: Exception) {
                null
            } ?: return@launch

            if (isFinishing || isDestroyed) return@launch

            fun applyCloudPosition(
                targetOffset: Int,
                targetPage: Int,
                totalChars: Int,
                timestamp: Long,
                anchorSnippet: String,
                percent: Int,
                toastMessage: String,
                pushToClouds: Boolean = false
            ) {
                lifecycleScope.launch(Dispatchers.IO) {
                    if (check.localOffset > 0) {
                        val localAnchor = check.localAnchorSnippet.ifBlank {
                            com.nightread.app.data.ReadingPositionAnchorHelper.extractSnippet(
                                openedBookText,
                                check.localOffset
                            )
                        }
                        com.nightread.app.data.PositionHistoryManager.recordPoint(
                            context = applicationContext,
                            sha1 = sha1,
                            charOffset = check.localOffset,
                            page = check.localPage,
                            totalChars = totalChars,
                            anchorSnippet = localAnchor,
                            reason = "before_cloud",
                            timestamp = check.localTimestamp.takeIf { it > 0L } ?: System.currentTimeMillis()
                        )
                    }
                    com.nightread.app.data.PositionHistoryManager.clearPendingCloudConflict(applicationContext, sha1)
                    if (anchorSnippet.isNotBlank()) {
                        com.nightread.app.data.ReadingPositionAnchorHelper.saveLastAnchorSnippet(
                            applicationContext,
                            sha1,
                            anchorSnippet
                        )
                    }
                    val db = AppDatabase.getDatabase(applicationContext)
                    db.bookDao().updateProgressAndPage(
                        sha1 = sha1,
                        charOffset = targetOffset,
                        pageIndex = targetPage,
                        totalChars = totalChars,
                        timestamp = timestamp
                    )
                    getSharedPreferences("reader_prefs", android.content.Context.MODE_PRIVATE).edit()
                        .putInt("book_page_$sha1", targetPage)
                        .putInt("book_char_offset_$sha1", targetOffset)
                        .putLong("book_last_timestamp_$sha1", timestamp)
                        .apply()
                    runCatching {
                        com.nightread.app.data.SafeProgressManager.getInstance(applicationContext)
                            .saveProgressWithTimestamp(
                                bookId = sha1,
                                pageIndex = targetPage,
                                totalPages = 0,
                                textOffset = targetOffset,
                                timestamp = timestamp
                            )
                    }
                    com.nightread.app.data.SyncSettingsManager.markProgressPushed(
                        applicationContext,
                        sha1,
                        targetOffset,
                        timestamp
                    )
                    withContext(Dispatchers.Main) {
                        currentCharOffset = targetOffset
                        navigateToOffset(targetOffset)
                        CustomToast.show(this@BookReaderActivity, toastMessage)
                    }
                    if (pushToClouds) {
                        runCatching {
                            com.nightread.app.data.CloudProgressSyncHelper.pushProgressToConfiguredBackends(
                                context = applicationContext,
                                sha1 = sha1,
                                progressChar = targetOffset,
                                respectGlobalCancel = false,
                                forceOverwriteRemote = true
                            )
                        }
                    }
                }
            }

            if (check.autoApply && check.resolved != null) {
                val resolved = check.resolved
                val anchoredOffset = com.nightread.app.data.ReadingPositionAnchorHelper.resolveOffsetWithAnchor(
                    mainText = openedBookText,
                    expectedOffset = resolved.charOffset,
                    totalChars = resolved.totalChars,
                    anchorSnippet = check.cloudAnchorSnippet
                )
                val finalTotal = openedBookText.length.takeIf { it > 0 } ?: resolved.totalChars
                applyCloudPosition(
                    targetOffset = anchoredOffset,
                    targetPage = resolved.pageIndex,
                    totalChars = finalTotal,
                    timestamp = resolved.lastReadTime,
                    anchorSnippet = check.cloudAnchorSnippet,
                    percent = check.cloudPercent,
                    toastMessage = "Восстановлен прогресс из облака: ${check.cloudPercent}%"
                )
                return@launch
            }

            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed) return@withContext
                runCatching {
                    CloudConflictDialogHelper.showConflictDialog(
                        context = this@BookReaderActivity,
                        sha1 = sha1,
                        bookText = openedBookText,
                        check = check,
                        onApplyPosition = { offset, page, totalChars, ts, anchor, pct ->
                            applyCloudPosition(
                                targetOffset = offset,
                                targetPage = page,
                                totalChars = totalChars,
                                timestamp = ts,
                                anchorSnippet = anchor,
                                percent = pct,
                                toastMessage = "Переход к позиции $pct%",
                                pushToClouds = true
                            )
                        },
                        onKeepLocal = {
                            com.nightread.app.data.PositionHistoryManager.recordPoint(
                                context = applicationContext,
                                sha1 = sha1,
                                charOffset = check.cloudOffset,
                                page = check.cloudPage,
                                totalChars = check.cloudTotalChars,
                                anchorSnippet = check.cloudAnchorSnippet,
                                reason = "cloud_skipped",
                                timestamp = check.cloudTimestamp,
                                deviceName = check.deviceName
                            )
                            com.nightread.app.data.SyncSettingsManager.recordDismissedCloudConflict(
                                applicationContext,
                                sha1,
                                check.cloudTimestamp,
                                check.cloudOffset
                            )
                            for (alt in check.alternateOptions) {
                                com.nightread.app.data.PositionHistoryManager.recordPoint(
                                    context = applicationContext,
                                    sha1 = sha1,
                                    charOffset = alt.charOffset,
                                    page = alt.page,
                                    totalChars = alt.totalChars,
                                    anchorSnippet = alt.anchorSnippet,
                                    reason = "cloud_skipped",
                                    timestamp = alt.lastReadTime,
                                    deviceName = alt.deviceName
                                )
                                com.nightread.app.data.SyncSettingsManager.recordDismissedCloudConflict(
                                    applicationContext,
                                    sha1,
                                    alt.lastReadTime,
                                    alt.charOffset
                                )
                            }
                            com.nightread.app.data.PositionHistoryManager.clearPendingCloudConflict(applicationContext, sha1)
                            val localNow = System.currentTimeMillis()
                            lifecycleScope.launch(Dispatchers.IO) {
                                val db = AppDatabase.getDatabase(applicationContext)
                                db.bookDao().updateProgressAndPage(
                                    sha1 = sha1,
                                    charOffset = check.localOffset,
                                    pageIndex = check.localPage,
                                    totalChars = openedBookText.length.takeIf { it > 0 } ?: check.cloudTotalChars,
                                    timestamp = localNow
                                )
                                com.nightread.app.data.SyncSettingsManager.markProgressPushed(
                                    applicationContext,
                                    sha1,
                                    check.localOffset,
                                    localNow
                                )
                                val pushed = runCatching {
                                    com.nightread.app.data.CloudProgressSyncHelper.pushProgressToConfiguredBackends(
                                        context = applicationContext,
                                        sha1 = sha1,
                                        progressChar = check.localOffset,
                                        respectGlobalCancel = false,
                                        forceOverwriteRemote = true
                                    )
                                }.getOrDefault(false)
                                if (pushed) {
                                    withContext(Dispatchers.Main) {
                                        if (!isFinishing && !isDestroyed) {
                                            CustomToast.show(this@BookReaderActivity, "Локальная позиция (${check.localPercent}%) отправлена в облака")
                                        }
                                    }
                                }
                            }
                        }
                    )
                }
            }
        }
    }

    fun fetchAndShowFreeDictionary(word: String) {
        if (word.isBlank()) return
        lifecycleScope.launch {
            val result = DictionaryDownloader.lookupOffline(this@BookReaderActivity, word)
            val message = DictionaryDownloader.formatLookupSummary(result)
            val hasTranslation = !result.translation.isNullOrBlank()
            GlassDialogHelper.showDialog(
                context = this@BookReaderActivity,
                title = "Словарь: ${word.trim()}",
                message = message,
                iconRes = R.drawable.ic_word_translate,
                positiveText = "Понятно",
                neutralText = if (hasTranslation) "Сохранить в заметки" else null,
                onNeutral = if (hasTranslation) {
                    {
                        saveNoteForBook(word.trim(), result.translation!!)
                    }
                } else null
            )
        }
    }

    fun onReaderAutoThemeSettingChanged() {
        SettingsManager.setAutoThemeEnabled(this, true)
    }

    fun onAutoBrightnessSettingChanged(enabled: Boolean) {
        SettingsManager.setAutoBrightnessEnabled(this, enabled)
        if (enabled) {
            window.attributes = window.attributes.apply {
                screenBrightness = android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
        }
    }

    fun getOpenedBookTitle(): String = openedBookTitle


    fun performSmartSearch(query: String) {
        if (query.isBlank() || openedBookText.isBlank()) return
        val matches = openedBookText.windowed(query.length, 1).count { it.equals(query, ignoreCase = true) }
        GlassDialogHelper.showDialog(
            context = this,
            title = "Поиск: «$query»",
            message = if (matches > 0) "Найдено совпадений: $matches" else "Совпадений не найдено",
            iconRes = R.drawable.ic_action_search,
            positiveText = "ОК"
        )
    }

    fun saveNoteForBook(
        word: String,
        note: String,
        color: Int = com.nightread.app.data.NoteColorHelper.DEFAULT_COLOR
    ) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val bookId = openedBookSha1.ifEmpty { "default_book" }
                val safeOffset = currentCharOffset.coerceAtLeast(0)
                val anchorSnippet = com.nightread.app.data.ReadingPositionAnchorHelper.extractSnippet(
                    openedBookText,
                    safeOffset
                )
                NoteManager(this@BookReaderActivity).addNote(
                    bookId = bookId,
                    bookTitle = openedBookTitle.ifEmpty { "Книга" },
                    selectedText = word,
                    noteText = note,
                    charOffset = safeOffset,
                    color = color,
                    anchorSnippet = anchorSnippet
                )
                withContext(Dispatchers.Main) {
                    CustomToast.show(this@BookReaderActivity, "Заметка сохранена", Toast.LENGTH_SHORT)
                }
                val backends = com.nightread.app.data.SyncBackendFactory.getConfiguredBackends(applicationContext)
                for (backend in backends) {
                    if (backend.hasNetworkConnection(applicationContext)) {
                        runCatching {
                            com.nightread.app.data.CloudProgressSyncHelper.syncNotesWithBackend(
                                applicationContext,
                                backend,
                                targetBookSha1 = bookId
                            )
                        }
                    }
                }
                com.nightread.app.service.ProgressSyncWorker.schedulePendingSync(applicationContext)
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    CustomToast.show(this@BookReaderActivity, "Ошибка сохранения заметки", Toast.LENGTH_SHORT)
                }
            }
        }
    }

    private data class ZipReadResult(
        val content: String,
        val notes: Map<String, String> = emptyMap()
    )

    private fun cleanHtmlContent(html: String): String {
        if (html.isBlank()) return ""
        val hasHtmlTags = Regex("<(?:p|div|br|h[1-6]|html|body|span|section|blockquote|li|tr)\\b", RegexOption.IGNORE_CASE).containsMatchIn(html)
        if (!hasHtmlTags) {
            return html
                .replace(Regex("\\[\\[NR_IMG:[^\\]]+\\]\\]"), "")
                .replace("\r\n", "\n")
                .replace("\r", "\n")
                .replace("&nbsp;", " ")
                .replace("&mdash;", "—")
                .replace("&ndash;", "–")
                .replace("&laquo;", "«")
                .replace("&raquo;", "»")
                .replace("&hellip;", "…")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace(Regex("[ \t]+\\n"), "\n")
                .replace(Regex("\\n[ \t]+"), "\n")
                .replace(Regex("\\n{3,}"), "\n\n")
                .trim()
        }
        return try {
            val stashedTags = mutableListOf<String>()
            fun stashSafeTag(tagHtml: String): String {
                val idx = stashedTags.size
                stashedTags.add(tagHtml)
                return "@@NR_SAFE_${idx}@@"
            }

            var preprocessed = html.replace(Regex("\\[\\[NR_IMG:[^\\]]+\\]\\]"), "")

            // Preserve safe local book illustrations (<img src="file://..."|data:image/...>)
            val imgRegex = Regex("<img\\b([^>]*)/?>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            preprocessed = imgRegex.replace(preprocessed) { m ->
                val attrs = m.groupValues[1]
                val src = Regex("""\bsrc\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                    .find(attrs)?.groupValues?.get(1)?.trim().orEmpty()
                if (src.startsWith("file://", ignoreCase = true) || src.startsWith("data:image/", ignoreCase = true)) {
                    val alt = Regex("""\balt\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE)
                        .find(attrs)?.groupValues?.get(1)?.trim().orEmpty()
                    val safeSrc = src.replace("\"", "&quot;")
                    val safeAlt = alt.replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
                    "\n\n" + stashSafeTag("<img class=\"book-illustration\" src=\"$safeSrc\" alt=\"$safeAlt\" />") + "\n\n"
                } else {
                    ""
                }
            }

            // Preserve safe internal footnote anchors (<a href="#..." ...>...</a>)
            val anchorRegex = Regex("<a\\b([^>]*)>(.*?)</a>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            preprocessed = anchorRegex.replace(preprocessed) { m ->
                val attrs = m.groupValues[1]
                val innerRaw = m.groupValues[2]
                val href = Regex("""\bhref\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                    .find(attrs)?.groupValues?.get(1)?.trim().orEmpty()
                val cls = Regex("""\bclass\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                    .find(attrs)?.groupValues?.get(1)?.trim().orEmpty()
                val isSafeInternal = href.startsWith("#") ||
                    (cls.contains("footnote-ref", ignoreCase = true) && !href.contains("javascript:", ignoreCase = true))
                if (isSafeInternal && href.isNotEmpty()) {
                    val targetId = href.substringAfter('#', href).trim()
                    val safeHref = "#${targetId.replace("\"", "&quot;")}"
                    val cleanInner = innerRaw
                        .replace(Regex("<(?!/?(?:sup|sub|b|i|span)\\b)[^>]*>", RegexOption.IGNORE_CASE), "")
                        .replace(Regex("\\s+"), " ")
                        .trim()
                    if (cleanInner.isNotEmpty() && targetId.isNotEmpty()) {
                        stashSafeTag("<a class=\"footnote-ref\" href=\"$safeHref\">$cleanInner</a>")
                    } else {
                        innerRaw
                    }
                } else {
                    innerRaw
                }
            }

            var normalizedHtml = preprocessed
                .replace(Regex("<script[^>]*>.*?</script>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "")
                .replace(Regex("<style[^>]*>.*?</style>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "")
                .replace(Regex("<h[1-3][^>]*>(.*?)</h[1-3]>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))) { m ->
                    val heading = m.groupValues[1].replace(Regex("<[^>]*>"), "").trim()
                    if (heading.isNotEmpty()) "\n[CHAPTER]$heading[/CHAPTER]\n\n" else ""
                }
                .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
                .replace(Regex("</(?:p|div|li|blockquote|section|tr|h[4-6])>", RegexOption.IGNORE_CASE), "\n\n")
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

            if (stashedTags.isNotEmpty()) {
                normalizedHtml = Regex("@@NR_SAFE_(\\d+)@@").replace(normalizedHtml) { m ->
                    val idx = m.groupValues[1].toIntOrNull() ?: -1
                    if (idx in stashedTags.indices) stashedTags[idx] else ""
                }
            }

            normalizedHtml
                .replace("&nbsp;", " ")
                .replace("&mdash;", "—")
                .replace("&ndash;", "–")
                .replace("&laquo;", "«")
                .replace("&raquo;", "»")
                .replace("&hellip;", "…")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace(Regex("[ \t]+\\n"), "\n")
                .replace(Regex("\\n[ \t]+"), "\n")
                .replace(Regex("\\n{3,}"), "\n\n")
                .trim()
        } catch (e: Exception) {
            html.replace(Regex("<(?!/?(?:b|i|u|s|sup|sub|code)\\b)[^>]*>", RegexOption.IGNORE_CASE), "")
                .replace("&nbsp;", " ")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace(Regex("\\n{3,}"), "\n\n")
                .trim()
        }
    }

    private fun readZipFile(file: File, mediaDir: File): ZipReadResult {
        if (com.nightread.app.service.Fb3Parser.isFb3(file)) {
            val parsed = com.nightread.app.service.Fb3Parser.parseFb3(
                file = file,
                defaultTitle = file.nameWithoutExtension,
                extractContent = true,
                mediaDir = mediaDir
            )
            if (parsed.content.isNotBlank()) return ZipReadResult(parsed.content, parsed.notes)
        }
        if (com.nightread.app.data.EpubIdentifierHelper.isEpub(file)) {
            val parsed = com.nightread.app.service.EpubParser.parseForReader(
                file = file,
                defaultTitle = file.nameWithoutExtension,
                mediaDir = mediaDir
            )
            if (parsed.content.isNotBlank()) return ZipReadResult(parsed.content, parsed.notes)
        }
        try {
            java.io.FileInputStream(file).buffered().use { fis ->
                java.util.zip.ZipInputStream(fis).use { zis ->
                    var entry = zis.nextEntry
                    var fallbackContent: String? = null
                    while (entry != null) {
                        val entryName = entry.name.replace("\\", "/").lowercase()
                        val fileName = entryName.substringAfterLast("/")
                        if (!entry.isDirectory && !entryName.contains("__macosx/") && !fileName.startsWith("._") && fileName != ".ds_store") {
                            when {
                                entryName.endsWith(".fb3") -> {
                                    val bytes = zis.readBytes()
                                    val parsed = com.nightread.app.service.Fb3Parser.parseBytes(
                                        bytes = bytes,
                                        defaultTitle = fileName.removeSuffix(".fb3"),
                                        extractContent = true,
                                        mediaDir = mediaDir
                                    )
                                    if (parsed.content.isNotBlank()) return ZipReadResult(parsed.content, parsed.notes)
                                }
                                entryName.endsWith(".fb2") -> {
                                    val parsed = com.nightread.app.service.Fb2Parser.parseFullFb2Stream(zis, fileName.removeSuffix(".fb2"))
                                    if (parsed.content.isNotBlank()) {
                                        val imgIds = com.nightread.app.data.BookMediaHelper.collectFb2ImageIds(parsed.content)
                                        val resolved = if (imgIds.isNotEmpty()) {
                                            val idToUri = com.nightread.app.data.BookMediaHelper.extractFb2ImagesFromFile(file, mediaDir, imgIds)
                                            com.nightread.app.data.BookMediaHelper.resolveFb2ImagePlaceholders(parsed.content, idToUri)
                                        } else {
                                            parsed.content
                                        }
                                        return ZipReadResult(resolved, parsed.notes)
                                    }
                                }
                                entryName.endsWith(".epub") -> {
                                    val tempEpub = File.createTempFile("read_epub_", ".epub", cacheDir)
                                    try {
                                        tempEpub.outputStream().buffered().use { fos -> zis.copyTo(fos) }
                                        val parsed = com.nightread.app.service.EpubParser.parseForReader(
                                            file = tempEpub,
                                            defaultTitle = fileName.removeSuffix(".epub"),
                                            mediaDir = mediaDir
                                        )
                                        if (parsed.content.isNotBlank()) return ZipReadResult(parsed.content, parsed.notes)
                                    } finally {
                                        tempEpub.delete()
                                    }
                                }
                                entryName.endsWith(".mobi") || entryName.endsWith(".azw") || entryName.endsWith(".azw3") -> {
                                    val bytes = zis.readBytes()
                                    val parsed = com.nightread.app.service.MobiParser.parseBytes(bytes, fileName.substringBeforeLast("."))
                                    if (parsed.content.isNotBlank()) return ZipReadResult(parsed.content, parsed.notes)
                                }
                                entryName.endsWith(".xml") || entryName.endsWith(".html") || entryName.endsWith(".htm") -> {
                                    val decoded = decodeBytesToString(zis.readBytes())
                                    if (decoded.isNotBlank()) return ZipReadResult(decoded)
                                }
                                fallbackContent == null -> {
                                    fallbackContent = decodeBytesToString(zis.readBytes())
                                }
                            }
                        }
                        entry = zis.nextEntry
                    }
                    fallbackContent?.let {
                        if (it.isNotBlank()) return ZipReadResult(it)
                    }
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("BookReaderActivity", "Error reading zip file ${file.name}", e)
        }
        return ZipReadResult("")
    }

    override fun onResume() {
        super.onResume()
        readingSessionStartMs = android.os.SystemClock.elapsedRealtime()
        if (openedBookSha1.isNotEmpty()) {
            com.nightread.app.data.RecommendationSignalStore.recordBookOpened(applicationContext, openedBookSha1)
        }
    }

    override fun onPause() {
        super.onPause()
        if (readingSessionStartMs > 0L) {
            val elapsedMs = android.os.SystemClock.elapsedRealtime() - readingSessionStartMs
            readingSessionStartMs = 0L
            com.nightread.app.data.ReadingStatsManager.recordReadingSession(applicationContext, elapsedMs)
            if (openedBookSha1.isNotEmpty()) {
                com.nightread.app.data.RecommendationSignalStore.recordBookReadingTime(
                    applicationContext,
                    openedBookSha1,
                    elapsedMs
                )
            }
        }
        if (openedBookSha1.isNotEmpty() && !hasBookLoadError) {
            val sp = getSharedPreferences("reader_prefs", android.content.Context.MODE_PRIVATE)
            val savedOffset = sp.getInt("book_char_offset_$openedBookSha1", -1)
            val offset = if (currentCharOffset > 0) currentCharOffset else savedOffset
            val page = sp.getInt("book_page_$openedBookSha1", 0)
            val totalPages = sp.getInt("book_total_pages_$openedBookSha1", 0)
            if (offset > 0 || page > 0) {
                val safeOffset = offset.coerceAtLeast(0)
                val existingTs = sp.getLong("book_last_timestamp_$openedBookSha1", 0L)
                val offsetChanged = safeOffset != savedOffset.coerceAtLeast(0)
                val ts = if (!offsetChanged && existingTs > 0L) existingTs else System.currentTimeMillis()
                sp.edit()
                    .putInt("book_char_offset_$openedBookSha1", safeOffset)
                    .putLong("book_last_timestamp_$openedBookSha1", ts)
                    .commit()

                try {
                    com.nightread.app.data.SafeProgressManager.getInstance(this).saveProgressWithTimestamp(
                        bookId = openedBookSha1,
                        pageIndex = page,
                        totalPages = totalPages,
                        textOffset = safeOffset,
                        timestamp = ts
                    )
                } catch (e: Exception) {
                    android.util.Log.e("BookReaderActivity", "Failed to flush progress onPause", e)
                }

                if (!suppressLastBookRecord) {
                    com.nightread.app.data.SyncSettingsManager.recordLastReadBook(this, openedBookSha1)
                    SettingsManager.setLastReadBookSha1(this, openedBookSha1)
                    com.nightread.app.data.SafeProgressManager.getInstance(this).saveLastOpenedBookIdSync(openedBookSha1)
                    com.nightread.app.util.LauncherShortcutHelper.refresh(applicationContext)
                }
                com.nightread.app.service.ProgressSyncWorker.scheduleProgressSync(
                    context = applicationContext,
                    sha1 = openedBookSha1,
                    charOffset = safeOffset,
                    timestamp = ts,
                    delaySeconds = 2L
                )
                if (totalPages > 0 && ((page + 1).toFloat() / totalPages.toFloat()) >= 0.80f) {
                    com.nightread.app.service.SilentBookPrefetchWorker.scheduleNextSeriesVolumePrefetch(applicationContext)
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        com.nightread.app.service.ProgressSyncWorker.schedulePendingSync(
            context = applicationContext,
            delaySeconds = 2L
        )
    }

    private fun decodeBytesToString(bytes: ByteArray): String {
        try {
            val headerSize = if (bytes.size > 1024) 1024 else bytes.size
            val header = String(bytes, 0, headerSize, java.nio.charset.StandardCharsets.ISO_8859_1)
            val match = """encoding=["']([^"']+)["']""".toRegex(RegexOption.IGNORE_CASE).find(header)
            if (match != null) {
                val encName = match.groupValues[1].trim()
                try {
                    return String(bytes, java.nio.charset.Charset.forName(encName))
                } catch (e: Exception) {}
            }
        } catch (e: Exception) {}

        try {
            val utf8Decoder = java.nio.charset.StandardCharsets.UTF_8.newDecoder()
            utf8Decoder.onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            val charBuffer = utf8Decoder.decode(java.nio.ByteBuffer.wrap(bytes))
            return charBuffer.toString()
        } catch (e: Exception) {
            try {
                return String(bytes, java.nio.charset.Charset.forName("Windows-1251"))
            } catch (e2: Exception) {
                return String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1)
            }
        }
    }
}