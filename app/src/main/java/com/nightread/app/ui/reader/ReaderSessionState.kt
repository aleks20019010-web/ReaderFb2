package com.nightread.app.ui.reader

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.View
import android.view.WindowManager
import android.webkit.WebView
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nightread.app.data.AppDatabase
import com.nightread.app.data.BookDeduplicator
import com.nightread.app.data.BookEntity
import com.nightread.app.data.BookMediaHelper
import com.nightread.app.data.BookReadingStatus
import com.nightread.app.data.BookmarkDatabase
import com.nightread.app.data.BookmarkEntity
import com.nightread.app.data.BookmarkRepository
import com.nightread.app.data.BookmarkSyncManager
import com.nightread.app.data.DatabaseProvider
import com.nightread.app.data.NoteColorHelper
import com.nightread.app.data.NoteEntity
import com.nightread.app.data.NoteManager
import com.nightread.app.data.PositionHistoryManager
import com.nightread.app.data.ReaderDocumentCache
import com.nightread.app.data.ReaderTtsManager
import com.nightread.app.data.ReaderTtsState
import com.nightread.app.data.ReadingPositionAnchorHelper
import com.nightread.app.data.ReadingTimeEstimator
import com.nightread.app.data.RoomReadingProgressRepository
import com.nightread.app.data.SafeProgressManager
import com.nightread.app.data.SettingsManager
import com.nightread.app.data.SyncOutboxManager
import com.nightread.app.data.SyncSettingsManager
import com.nightread.app.data.ThemeHelper
import com.nightread.app.service.ProgressSyncWorker
import com.nightread.app.ui.BookReaderActivity
import com.nightread.app.ui.BookmarksListBottomSheet
import com.nightread.app.ui.BrightnessHelper
import com.nightread.app.ui.NoteActionDialogs
import com.nightread.app.ui.SelectionBottomSheet
import com.nightread.app.ui.SettingsBottomSheet
import com.nightread.app.ui.ThemeType
import com.nightread.app.ui.customlayout.ReaderChapter
import com.nightread.app.ui.customlayout.ReaderChapterExtractor
import com.nightread.app.ui.customlayout.ReaderSearchEngine
import com.nightread.app.ui.customlayout.ReaderSearchResult
import com.nightread.app.ui.customlayout.ReaderWebViewPaginator
import com.nightread.app.util.LauncherShortcutHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

private val readerPersistenceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

@Stable
internal class ReaderSessionState(
    val context: Context,
    val view: View,
    val coroutineScope: CoroutineScope,
    val sha1: String,
    bookTitle: String,
    mainText: String,
    notesMap: Map<String, String>,
    val bookmarkRepo: BookmarkRepository,
    val noteManager: NoteManager,
    val database: AppDatabase,
    val progressRepository: RoomReadingProgressRepository
) {
    var bookTitle: String = bookTitle
    var mainText: String = mainText
    var notesMap: Map<String, String> = notesMap
    val fragmentActivity: FragmentActivity? = context as? FragmentActivity
    val activity: Activity? = context as? Activity

    var ttsSettingsVersion by mutableIntStateOf(0)
    var autoScrollSettingsVersion by mutableIntStateOf(0)

    var fontSize by mutableFloatStateOf(SettingsManager.getFontSize(context))
    var lineSpacing by mutableFloatStateOf(SettingsManager.getLineSpacing(context))
    var letterSpacingEm by mutableFloatStateOf(SettingsManager.getLetterSpacing(context))
    var wordSpacingEm by mutableFloatStateOf(SettingsManager.getWordSpacing(context))
    var fontFamilyStr by mutableStateOf(SettingsManager.getFontFamily(context))
    var fontWeightInt by mutableIntStateOf(SettingsManager.getFontWeightAsInt(context))
    var readingThemeStr by mutableStateOf(SettingsManager.getReadingTheme(context))
    var isAutoThemeEnabled by mutableStateOf(SettingsManager.isReaderAutoThemeEnabled(context))
    var isAmberEnabled by mutableStateOf(SettingsManager.isAmberFilterEnabled(context))
    var currentWarmth by mutableIntStateOf(SettingsManager.getAmberFilterIntensity(context))
    var isExtraDimEnabled by mutableStateOf(SettingsManager.isExtraDimEnabled(context))
    var extraDimIntensity by mutableIntStateOf(SettingsManager.getExtraDimIntensity(context))
    var isSilentModeEnabled by mutableStateOf(SettingsManager.isSilentModeEnabled(context))
    var isStatusBarEnabled by mutableStateOf(SettingsManager.isStatusBarEnabled(context))
    var isStatusBarShowTimeLeft by mutableStateOf(SettingsManager.isStatusBarShowTimeLeftEnabled(context))
    var isFootnotePopupEnabled by mutableStateOf(SettingsManager.isFootnotePopupEnabled(context))
    var isImageZoomEnabled by mutableStateOf(SettingsManager.isImageZoomEnabled(context))
    var tapZoneScheme by mutableStateOf(SettingsManager.getTapZoneScheme(context))
    var readingCharsPerMinute by mutableIntStateOf(SettingsManager.getReadingCharsPerMinute(context))
    var isHyphenationEnabled by mutableStateOf(SettingsManager.isHyphenationEnabled(context))
    var textAlignment by mutableStateOf(SettingsManager.getTextAlignment(context))
    var sideMarginsDp by mutableIntStateOf(SettingsManager.getSideMarginsDp(context))
    var paragraphIndentDp by mutableIntStateOf(SettingsManager.getParagraphIndent(context))
    var isSleepTimerEnabled by mutableStateOf(SettingsManager.isSleepTimerEnabled(context))
    var sleepTimerDuration by mutableIntStateOf(SettingsManager.getSleepTimerDuration(context))
    var isShakeToExtendEnabled by mutableStateOf(SettingsManager.isShakeToExtendEnabled(context))
    var pageAnimation by mutableStateOf(SettingsManager.getPageAnimation(context))
    var isDistractionFreeSaved by mutableStateOf(SettingsManager.isDistractionFreeEnabled(context))

    var isTtsHighlightEnabled by mutableStateOf(SettingsManager.isTtsHighlightEnabled(context))
    var ttsHighlightColor by mutableStateOf(SettingsManager.getTtsHighlightColor(context))
    var isTtsFadeOutEnabled by mutableStateOf(SettingsManager.isTtsSleepFadeOutEnabled(context))

    var isAutoScrollEnabled by mutableStateOf(SettingsManager.isAutoScrollEnabled(context))
    var autoScrollSecondsPerPage by mutableIntStateOf(SettingsManager.getAutoScrollSecondsPerPage(context))

    var currentBrightness by mutableFloatStateOf(
        SettingsManager.getBrightness(context).let { b ->
            if (b < 0) (context as? Activity)?.let { BrightnessHelper.getBrightness(it) } ?: 0.5f else b
        }
    )
    var isAutoBrightnessEnabled by mutableStateOf(SettingsManager.isAutoBrightnessEnabled(context))
    var hasProgressToPersist by mutableStateOf(false)

    var isAutoScrollPaused by mutableStateOf(false)
    var autoScrollProgress by mutableFloatStateOf(0f)
    var sleepTimerRemaining by mutableLongStateOf(0L)
    var sleepTimerResetNonce by mutableIntStateOf(0)

    var isDistractionFreeMode by mutableStateOf(isDistractionFreeSaved)
    var isHideBars by mutableStateOf(isDistractionFreeSaved)
    var lastInteractionTime by mutableLongStateOf(System.currentTimeMillis())

    var activeFootnotePopup by mutableStateOf<ReaderFootnotePopupState?>(null)
    var zoomedImageState by mutableStateOf<ReaderImageZoomState?>(null)

    var searchQuery by mutableStateOf("")
    var searchResults by mutableStateOf<List<ReaderSearchResult>>(emptyList())
    var currentSearchIndex by mutableIntStateOf(-1)
    var isSearchMode by mutableStateOf(false)
    var isSearching by mutableStateOf(false)
    var showSearchResultsList by mutableStateOf(true)
    var searchOriginPoint by mutableStateOf<ReaderJumpBackPoint?>(null)

    var pendingTargetOffset by mutableStateOf<Int?>(null)
    var savedTextOffset by mutableIntStateOf(0)
    var showTocSheet by mutableStateOf(false)
    var jumpBackPoint by mutableStateOf<ReaderJumpBackPoint?>(null)
    var showJumpToPageDialog by mutableStateOf(false)

    var gestureIndicatorText by mutableStateOf<String?>(null)
    var gestureIndicatorIcon by mutableStateOf<ImageVector?>(null)
    var showGestureIndicatorTime by mutableLongStateOf(0L)

    var chapters by mutableStateOf<List<ReaderChapter>>(emptyList())
    var isRestoringProgress by mutableStateOf(true)
    var isProgressLoaded by mutableStateOf(sha1.isEmpty())
    var currentWebViewPage by mutableIntStateOf(0)
    var totalWebViewPages by mutableIntStateOf(1)
    var nextSeriesBook by mutableStateOf<BookEntity?>(null)
    var nextSeriesPositionText by mutableStateOf("")
    var isNextSeriesCardDismissed by mutableStateOf(false)

    var webViewRef by mutableStateOf<WebView?>(null)

    lateinit var ttsManager: ReaderTtsManager

    val currentChapter: ReaderChapter?
        get() = chapters.lastOrNull { it.startOffset <= savedTextOffset }

    val themeType: ThemeType
        get() = if (isAutoThemeEnabled) {
            if (ThemeHelper.isNightTime()) ThemeType.NIGHT else ThemeType.DAY
        } else {
            when (readingThemeStr.lowercase()) {
                "day", "light" -> ThemeType.DAY
                "night", "dark", "amoled" -> ThemeType.NIGHT
                "sepia" -> ThemeType.SEPIA
                "sepia_contrast", "sepia-contrast" -> ThemeType.SEPIA_CONTRAST
                "contrast" -> ThemeType.HIGH_CONTRAST
                else -> ThemeType.SEPIA
            }
        }

    val themeColors: Pair<Color, Color>
        get() = when (themeType) {
            ThemeType.DAY -> Color(0xFFFBF9F1) to Color(0xFF1C1C1C)
            ThemeType.NIGHT -> when {
                isAutoThemeEnabled -> Color(0xFF181A20) to Color(0xFFE5E5E5)
                readingThemeStr.equals("amoled", ignoreCase = true) -> Color.Black to Color(0xFFE0E0E0)
                else -> Color(0xFF181A20) to Color(0xFFE5E5E5)
            }
            ThemeType.SEPIA -> Color(0xFFF4ECD8) to Color(0xFF3A3026)
            ThemeType.SEPIA_CONTRAST -> Color(0xFFE5D5B5) to Color(0xFF140E08)
            ThemeType.HIGH_CONTRAST -> Color(0xFFFFFFFF) to Color.Black
        }

    val mappedFontFamily: FontFamily
        get() = when (fontFamilyStr) {
            "Default" -> FontFamily.Default
            "Merriweather", "Serif", "Georgia", "Times New Roman", "Lora", "EB Garamond", "Literata", "PT Serif", "Spectral" -> FontFamily.Serif
            "Roboto", "Roboto Condensed", "SansSerif", "OpenDyslexic" -> FontFamily.SansSerif
            "Monospace", "JetBrains Mono" -> FontFamily.Monospace
            else -> FontFamily.Default
        }

    val mappedFontWeight: FontWeight
        get() = FontWeight(fontWeightInt.coerceIn(100, 900))

    val isFullScreenCleanMode: Boolean
        get() = isHideBars || isDistractionFreeMode

    fun canTurnPageWithVolumeKey(): Boolean {
        if (!isProgressLoaded ||
            isSearchMode ||
            showTocSheet ||
            showJumpToPageDialog ||
            zoomedImageState != null ||
            activeFootnotePopup != null
        ) {
            return false
        }
        if (::ttsManager.isInitialized && ttsManager.state.value.isPlaying) {
            return false
        }
        val hasOpenSheetOrDialog = fragmentActivity?.supportFragmentManager?.fragments?.any { frag ->
            frag is androidx.fragment.app.DialogFragment && frag.dialog?.isShowing == true
        } == true
        return !hasOpenSheetOrDialog
    }

    fun reloadGeneralSettings() {
        fontSize = SettingsManager.getFontSize(context)
        lineSpacing = SettingsManager.getLineSpacing(context)
        letterSpacingEm = SettingsManager.getLetterSpacing(context)
        wordSpacingEm = SettingsManager.getWordSpacing(context)
        fontFamilyStr = SettingsManager.getFontFamily(context)
        fontWeightInt = SettingsManager.getFontWeightAsInt(context)
        readingThemeStr = SettingsManager.getReadingTheme(context)
        isAutoThemeEnabled = SettingsManager.isReaderAutoThemeEnabled(context)
        isAmberEnabled = SettingsManager.isAmberFilterEnabled(context)
        currentWarmth = SettingsManager.getAmberFilterIntensity(context)
        isExtraDimEnabled = SettingsManager.isExtraDimEnabled(context)
        extraDimIntensity = SettingsManager.getExtraDimIntensity(context)
        isSilentModeEnabled = SettingsManager.isSilentModeEnabled(context)
        isStatusBarEnabled = SettingsManager.isStatusBarEnabled(context)
        isStatusBarShowTimeLeft = SettingsManager.isStatusBarShowTimeLeftEnabled(context)
        isFootnotePopupEnabled = SettingsManager.isFootnotePopupEnabled(context)
        isImageZoomEnabled = SettingsManager.isImageZoomEnabled(context)
        tapZoneScheme = SettingsManager.getTapZoneScheme(context)
        readingCharsPerMinute = SettingsManager.getReadingCharsPerMinute(context)
        isHyphenationEnabled = SettingsManager.isHyphenationEnabled(context)
        textAlignment = SettingsManager.getTextAlignment(context)
        sideMarginsDp = SettingsManager.getSideMarginsDp(context)
        paragraphIndentDp = SettingsManager.getParagraphIndent(context)
        isSleepTimerEnabled = SettingsManager.isSleepTimerEnabled(context)
        sleepTimerDuration = SettingsManager.getSleepTimerDuration(context)
        isShakeToExtendEnabled = SettingsManager.isShakeToExtendEnabled(context)
        pageAnimation = SettingsManager.getPageAnimation(context)
        isDistractionFreeSaved = SettingsManager.isDistractionFreeEnabled(context)
        isAutoBrightnessEnabled = SettingsManager.isAutoBrightnessEnabled(context)
    }

    fun reloadTtsSettings() {
        isTtsHighlightEnabled = SettingsManager.isTtsHighlightEnabled(context)
        ttsHighlightColor = SettingsManager.getTtsHighlightColor(context)
        isTtsFadeOutEnabled = SettingsManager.isTtsSleepFadeOutEnabled(context)
    }

    fun reloadAutoScrollSettings() {
        isAutoScrollEnabled = SettingsManager.isAutoScrollEnabled(context)
        autoScrollSecondsPerPage = SettingsManager.getAutoScrollSecondsPerPage(context)
    }

    fun showGestureIndicator(text: String, icon: ImageVector) {
        gestureIndicatorText = text
        gestureIndicatorIcon = icon
        showGestureIndicatorTime = System.currentTimeMillis()
    }

    fun makeJumpBackLabel(offset: Int, page: Int): String {
        return if (totalWebViewPages > 1) {
            "стр. ${page + 1}"
        } else {
            val pct = ((offset.toFloat() / mainText.length.coerceAtLeast(1).toFloat()) * 100f).toInt().coerceIn(0, 100)
            "$pct%"
        }
    }

    fun recordJumpOriginIfSignificant(targetOffset: Int, targetPageHint: Int = -1) {
        val diffOffset = abs(targetOffset - savedTextOffset)
        val diffPage = if (targetPageHint >= 0) abs(targetPageHint - currentWebViewPage) else 0
        if (diffOffset > 50 || diffPage > 0) {
            hasProgressToPersist = true
            jumpBackPoint = ReaderJumpBackPoint(
                offset = savedTextOffset,
                page = currentWebViewPage,
                label = makeJumpBackLabel(savedTextOffset, currentWebViewPage)
            )
            if (sha1.isNotEmpty() && savedTextOffset > 0) {
                val anchor = ReadingPositionAnchorHelper.extractSnippet(mainText, savedTextOffset)
                PositionHistoryManager.recordPoint(
                    context = context,
                    sha1 = sha1,
                    charOffset = savedTextOffset,
                    page = currentWebViewPage,
                    totalChars = mainText.length.coerceAtLeast(1),
                    anchorSnippet = anchor,
                    reason = "jump"
                )
            }
        }
    }

    fun jumpToOffset(targetOffset: Int, scrollToZeroPage: Boolean = false) {
        recordJumpOriginIfSignificant(targetOffset)
        if (targetOffset > 0 || savedTextOffset > 0 || currentWebViewPage > 0) {
            hasProgressToPersist = true
        }
        if (scrollToZeroPage && totalWebViewPages > 1) {
            webViewRef?.evaluateJavascript("window.scrollToPage && window.scrollToPage(0);", null)
        } else {
            pendingTargetOffset = targetOffset
        }
    }

    fun jumpBackToPoint(backPoint: ReaderJumpBackPoint) {
        val targetOff = backPoint.offset
        jumpBackPoint = null
        hasProgressToPersist = true
        if (targetOff <= 0 && totalWebViewPages > 1) {
            webViewRef?.evaluateJavascript("window.scrollToPage && window.scrollToPage(0);", null)
        } else {
            pendingTargetOffset = targetOff
        }
    }

    fun jumpToPage(targetPage: Int, approxOffset: Int) {
        recordJumpOriginIfSignificant(approxOffset, targetPageHint = targetPage)
        if (targetPage > 0 || approxOffset > 0 || savedTextOffset > 0 || currentWebViewPage > 0) {
            hasProgressToPersist = true
        }
        webViewRef?.evaluateJavascript("window.scrollToPage && window.scrollToPage($targetPage);", null)
    }

    fun openSearch() {
        searchOriginPoint = ReaderJumpBackPoint(
            offset = savedTextOffset,
            page = currentWebViewPage,
            label = makeJumpBackLabel(savedTextOffset, currentWebViewPage)
        )
        isSearchMode = true
    }

    fun clearSearch() {
        searchQuery = ""
        searchResults = emptyList()
        currentSearchIndex = -1
        webViewRef?.evaluateJavascript("window.clearSearchHighlight && window.clearSearchHighlight();", null)
    }

    fun closeSearch() {
        val origin = searchOriginPoint
        if (origin != null && (abs(origin.offset - savedTextOffset) > 50 || abs(origin.page - currentWebViewPage) > 0)) {
            jumpBackPoint = origin
        }
        searchOriginPoint = null
        isSearchMode = false
        searchQuery = ""
        searchResults = emptyList()
        currentSearchIndex = -1
        webViewRef?.evaluateJavascript("window.clearSearchHighlight && window.clearSearchHighlight();", null)
        isHideBars = false
    }

    fun jumpToSearchMatchAt(index: Int, results: List<ReaderSearchResult> = searchResults) {
        val item = results.getOrNull(index) ?: return
        if (searchOriginPoint == null) {
            searchOriginPoint = ReaderJumpBackPoint(
                offset = savedTextOffset,
                page = currentWebViewPage,
                label = makeJumpBackLabel(savedTextOffset, currentWebViewPage)
            )
        }
        currentSearchIndex = index
        val wv = webViewRef
        val snippet = listOf(item.contextBefore, item.matchedText, item.contextAfter)
            .joinToString("")
            .trim()
        if (wv != null) {
            val qJson = JSONObject.quote(item.matchedText)
            val sJson = JSONObject.quote(snippet)
            wv.evaluateJavascript(
                "window.highlightSearchMatch ? window.highlightSearchMatch($qJson, ${item.sourceStartOffset}, $sJson) : false;"
            ) { raw ->
                if (raw != "true") {
                    pendingTargetOffset = item.sourceStartOffset
                }
            }
        } else {
            pendingTargetOffset = item.sourceStartOffset
        }
    }

    fun triggerVibration(isWakeUp: Boolean) {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator != null && vibrator.hasVibrator()) {
                if (isWakeUp) {
                    val timings = longArrayOf(0L, 400L, 150L, 400L, 150L, 500L)
                    val amplitudes = intArrayOf(0, 255, 0, 255, 0, 255)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val attrs = VibrationAttributes.Builder()
                            .setUsage(VibrationAttributes.USAGE_ALARM)
                            .build()
                        vibrator.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1), attrs)
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        val attrs = AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                        @Suppress("DEPRECATION")
                        vibrator.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1), attrs)
                    } else {
                        @Suppress("DEPRECATION")
                        vibrator.vibrate(timings, -1)
                    }
                } else {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val attrs = VibrationAttributes.Builder()
                            .setUsage(VibrationAttributes.USAGE_ALARM)
                            .build()
                        vibrator.vibrate(VibrationEffect.createOneShot(35L, 255), attrs)
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        val attrs = AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                        @Suppress("DEPRECATION")
                        vibrator.vibrate(VibrationEffect.createOneShot(35L, 255), attrs)
                    } else {
                        @Suppress("DEPRECATION")
                        vibrator.vibrate(35L)
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    fun toggleBookmarkAtCurrentOffset(bookmarks: List<BookmarkEntity>, showIndicator: Boolean) {
        val currentOffset = savedTextOffset
        val isBookmarked = bookmarks.any { abs(it.charOffset - currentOffset) < 50 }
        val snippetAnchor = com.nightread.app.data.ReadingPositionAnchorHelper.extractSnippet(mainText, currentOffset)
        coroutineScope.launch {
            if (isBookmarked) {
                val target = bookmarks.firstOrNull { abs(it.charOffset - currentOffset) < 50 }
                if (target != null) {
                    val now = System.currentTimeMillis()
                    BookmarkSyncManager.markDeletedKey(
                        context,
                        BookmarkSyncManager.buildSyncKey(target.bookTitle, target.charOffset, target.snippet)
                    )
                    if (target.syncUuid.isBlank()) {
                        val ensuredUuid = BookmarkSyncManager.deterministicLegacyUuid(
                            target.bookTitle,
                            target.charOffset,
                            target.snippet
                        )
                        BookmarkDatabase.getDatabase(context).bookmarkDao().updateSyncMetadata(target.id, ensuredUuid, now)
                    }
                    bookmarkRepo.deleteBookmarkAtOffset(sha1, target.charOffset)
                    SyncOutboxManager.markBookmarksDirty(context, now, sha1)
                    ProgressSyncWorker.schedulePendingSync(context)
                }
            } else {
                val now = System.currentTimeMillis()
                val snippet = "Стр. ${currentWebViewPage + 1}"
                val uuid = java.util.UUID.randomUUID().toString()
                BookmarkSyncManager.unmarkDeletedKey(
                    context,
                    BookmarkSyncManager.buildSyncKey(bookTitle, currentOffset, snippet)
                )
                bookmarkRepo.insertBookmark(
                    BookmarkEntity(
                        bookSha1 = sha1,
                        bookTitle = bookTitle,
                        charOffset = currentOffset,
                        pageIndex = currentWebViewPage,
                        snippet = snippet,
                        timestamp = now,
                        syncUuid = uuid,
                        updatedAt = now,
                        isDeleted = false,
                        anchorSnippet = snippetAnchor
                    )
                )
                SyncOutboxManager.markBookmarksDirty(context, now, sha1)
                ProgressSyncWorker.schedulePendingSync(context)
            }
        }
        if (showIndicator) {
            if (SettingsManager.isHapticFeedbackEnabled(context)) triggerVibration(false)
            showGestureIndicator(
                if (isBookmarked) "Закладка удалена" else "Закладка добавлена",
                if (isBookmarked) Icons.Filled.BookmarkBorder else Icons.Filled.Bookmark
            )
        }
    }

    fun toggleDistractionFreeMode() {
        val newMode = !(isHideBars || isDistractionFreeMode)
        isDistractionFreeMode = newMode
        isHideBars = newMode
        SettingsManager.setDistractionFreeEnabled(context, newMode)
    }

    fun toggleBarsFromWebView() {
        val nextHidden = !(isHideBars || isDistractionFreeMode)
        isHideBars = nextHidden
        isDistractionFreeMode = nextHidden
        SettingsManager.setDistractionFreeEnabled(context, nextHidden)
        lastInteractionTime = System.currentTimeMillis()
    }

    fun cycleQuickThemeFromTopBar() {
        val themes = listOf("light", "sepia", "sepia_contrast", "dark", "amoled")
        val normalized = when (readingThemeStr.lowercase()) {
            "day" -> "light"
            "night" -> "dark"
            "sepia-contrast" -> "sepia_contrast"
            else -> readingThemeStr.lowercase()
        }
        val currentIdx = themes.indexOf(normalized).coerceAtLeast(0)
        val nextTheme = themes[(currentIdx + 1) % themes.size]
        SettingsManager.setReadingTheme(context, nextTheme)
    }

    fun toggleDayNightFromCornerTap() {
        val currentTheme = SettingsManager.getReadingTheme(context).lowercase()
        val isCurrentlyNight = SettingsManager.isNightTheme(currentTheme) || currentTheme == "amoled"
        val prefs = context.getSharedPreferences("reader_prefs", Context.MODE_PRIVATE)
        if (isCurrentlyNight) {
            val savedDayTheme = prefs.getString("user_preferred_day_theme", null)
                ?.takeIf {
                    it.isNotBlank() &&
                        !SettingsManager.isNightTheme(it.lowercase()) &&
                        it.lowercase() != "amoled"
                }
                ?: SettingsManager.getUserPreferredDayTheme(context)
            SettingsManager.setReadingTheme(context, savedDayTheme)
            readingThemeStr = savedDayTheme
            val labelName = when (savedDayTheme.lowercase()) {
                "light", "day" -> "День"
                "sepia_contrast", "sepia-contrast" -> "Сепия контраст"
                "sepia" -> "Сепия"
                else -> savedDayTheme
            }
            showGestureIndicator("Тема: $labelName", Icons.Filled.WbSunny)
        } else {
            prefs.edit().putString("user_preferred_day_theme", currentTheme).apply()
            SettingsManager.setReadingTheme(context, "amoled")
            readingThemeStr = "amoled"
            showGestureIndicator("Тема: Ночь", Icons.Filled.WbSunny)
        }
    }

    fun handleNoteClicked(noteId: String) {
        if (isFootnotePopupEnabled) {
            val cleanId = noteId.trim().removePrefix("#").replace("'", "\\'")
            val wv = webViewRef
            if (wv != null && cleanId.isNotEmpty()) {
                val js = "(function(){ var el = document.getElementById('$cleanId') || document.querySelector('[name=\"$cleanId\"]'); return el ? (el.innerText || el.textContent || '') : ''; })()"
                wv.evaluateJavascript(js) { raw ->
                    val decoded = raw?.let {
                        try { JSONTokener(it).nextValue()?.toString() } catch (_: Exception) { null }
                    }?.trim()
                    val body = decoded?.takeIf { it.isNotBlank() && it != "null" }
                        ?: BookMediaHelper.lookupNote(notesMap, noteId)
                        ?: "Текст сноски не найден ($cleanId)"
                    activeFootnotePopup = ReaderFootnotePopupState(
                        label = cleanId,
                        href = noteId,
                        body = body
                    )
                }
            } else {
                val body = BookMediaHelper.lookupNote(notesMap, noteId)
                    ?: "Текст сноски не найден"
                activeFootnotePopup = ReaderFootnotePopupState(
                    label = cleanId,
                    href = noteId,
                    body = body
                )
            }
        } else {
            jumpBackPoint = ReaderJumpBackPoint(
                offset = savedTextOffset,
                page = currentWebViewPage,
                label = makeJumpBackLabel(savedTextOffset, currentWebViewPage)
            )
        }
    }

    fun handleFootnoteClicked(href: String, label: String) {
        if (isFootnotePopupEnabled) {
            val cleanId = href.trim().removePrefix("#").replace("'", "\\'")
            val displayLabel = label.trim().ifEmpty { cleanId }
            val wv = webViewRef
            fun finishLookup(domText: String?) {
                val body = domText?.takeIf { it.isNotBlank() && it != "null" }
                    ?: BookMediaHelper.lookupNote(notesMap, href)
                    ?: "Текст сноски не найден (${cleanId.ifEmpty { href }})"
                activeFootnotePopup = ReaderFootnotePopupState(
                    label = displayLabel,
                    href = href,
                    body = body
                )
            }
            if (wv != null && cleanId.isNotEmpty()) {
                val js = "(function(){ var el = document.getElementById('$cleanId') || document.querySelector('[name=\"$cleanId\"]'); return el ? (el.innerText || el.textContent || '') : ''; })()"
                wv.evaluateJavascript(js) { raw ->
                    val decoded = raw?.let {
                        try { JSONTokener(it).nextValue()?.toString() } catch (_: Exception) { null }
                    }?.trim()
                    finishLookup(decoded)
                }
            } else {
                finishLookup(null)
            }
        } else {
            jumpBackPoint = ReaderJumpBackPoint(
                offset = savedTextOffset,
                page = currentWebViewPage,
                label = makeJumpBackLabel(savedTextOffset, currentWebViewPage)
            )
        }
    }

    fun handleWordSelected(selectedText: String) {
        if (selectedText.isNotBlank()) {
            fragmentActivity?.supportFragmentManager?.let { fm ->
                if (!fm.isStateSaved) {
                    (fm.findFragmentByTag("SelectionBottomSheet") as? SelectionBottomSheet)
                        ?.dismissAllowingStateLoss()
                    val sheet = SelectionBottomSheet.newInstance(selectedText)
                    sheet.show(fm, "SelectionBottomSheet")
                }
            }
        }
    }

    fun handleVerticalScroll(screenWidthPx: Int, startX: Float, dragAmount: Float) {
        if (abs(dragAmount) > 1.5f) {
            lastInteractionTime = System.currentTimeMillis()
            if (startX < screenWidthPx / 2f) {
                if (isAutoBrightnessEnabled) {
                    isAutoBrightnessEnabled = false
                    SettingsManager.setAutoBrightnessEnabled(context, false)
                }
                currentBrightness = (currentBrightness - dragAmount / 600f).coerceIn(0.02f, 1f)
                if (activity != null) {
                    BrightnessHelper.setBrightness(activity, currentBrightness)
                }
                SettingsManager.setBrightness(context, currentBrightness)
                showGestureIndicator("Яркость: ${(currentBrightness * 100).toInt()}%", Icons.Filled.WbSunny)
            } else {
                currentWarmth = (currentWarmth - dragAmount / 5f).toInt().coerceIn(0, 100)
                val warmOn = currentWarmth > 0
                isAmberEnabled = warmOn
                SettingsManager.setAmberFilterIntensity(context, currentWarmth)
                SettingsManager.setAmberFilterEnabled(context, warmOn)
                showGestureIndicator(
                    "Теплота: $currentWarmth%",
                    Icons.Filled.Thermostat
                )
            }
        }
    }

    fun openBookmarksSheet() {
        fragmentActivity?.supportFragmentManager?.let { fm ->
            BookmarksListBottomSheet.newInstance(sha1).show(fm, "BookmarksList")
        }
    }

    fun openSettingsSheet() {
        fragmentActivity?.supportFragmentManager?.let { fm ->
            SettingsBottomSheet().show(fm, "SettingsBottomSheet")
        }
    }

    fun openNextSeriesBook(nb: BookEntity) {
        (context as? BookReaderActivity)?.suppressLastBookRecord = true
        SafeProgressManager.getInstance(context).saveLastOpenedBookIdSync(nb.sha1)
        SettingsManager.setLastReadBookSha1(context, nb.sha1)
        SyncSettingsManager.recordLastReadBook(context, nb.sha1)
        val openNext = Intent(context, BookReaderActivity::class.java).apply {
            putExtra("BOOK_SHA1", nb.sha1)
        }
        context.startActivity(openNext)
        activity?.finish()
    }
}

@Composable
internal fun rememberReaderSessionState(
    sha1: String,
    bookTitle: String,
    authorAndChapter: String,
    mainText: String,
    notesMap: Map<String, String>,
    hasLoadError: Boolean,
    initialOffsetExtra: Int
): Triple<ReaderSessionState, List<BookmarkEntity>, Pair<List<NoteEntity>, String>> {
    val context = LocalContext.current
    val view = LocalView.current
    val coroutineScope = rememberCoroutineScope()

    val bookmarkDb = remember(context) { BookmarkDatabase.getDatabase(context) }
    val bookmarkRepo = remember(bookmarkDb) { BookmarkRepository(bookmarkDb.bookmarkDao()) }
    val noteManager = remember(context) { NoteManager(context) }
    val database = remember { DatabaseProvider.getInstance(context) }
    val progressRepository = remember { RoomReadingProgressRepository(database.bookDao()) }

    val state = remember(sha1) {
        ReaderSessionState(
            context = context,
            view = view,
            coroutineScope = coroutineScope,
            sha1 = sha1,
            bookTitle = bookTitle,
            mainText = mainText,
            notesMap = notesMap,
            bookmarkRepo = bookmarkRepo,
            noteManager = noteManager,
            database = database,
            progressRepository = progressRepository
        )
    }
    state.bookTitle = bookTitle
    state.mainText = mainText
    state.notesMap = notesMap

    val bookmarks by bookmarkRepo.getBookmarksForBook(sha1).collectAsState(initial = emptyList())
    val bookNotes by noteManager.getNotesForBook(sha1.ifEmpty { "default_book" }).collectAsState(initial = emptyList())
    val noteHighlightsJson = remember(bookNotes) {
        val arr = JSONArray()
        bookNotes.forEach { note ->
            val q = note.selectedText.trim()
            if (q.length >= 2) {
                val c = NoteColorHelper.normalizeColor(note.color)
                val r = android.graphics.Color.red(c)
                val g = android.graphics.Color.green(c)
                val b = android.graphics.Color.blue(c)
                arr.put(
                    JSONObject().apply {
                        put("id", note.id)
                        put("offset", note.charOffset)
                        put("text", q)
                        put("bg", "rgba($r,$g,$b,0.24)")
                        put("border", "rgba($r,$g,$b,0.72)")
                    }
                )
            }
        }
        arr.toString()
    }

    val ttsManager = remember(context) {
        ReaderTtsManager(
            context = context,
            onOffsetChanged = { newOffset ->
                if (newOffset >= 0) {
                    state.savedTextOffset = newOffset
                    (context as? BookReaderActivity)?.currentCharOffset = newOffset
                }
            },
            onChapterEndStopped = {
                state.showGestureIndicator("Озвучка остановлена в конце главы", Icons.Filled.Headphones)
            },
            onAudioBecomingNoisy = {
                state.showGestureIndicator("Наушники отключены — пауза", Icons.Filled.Headphones)
            }
        )
    }
    state.ttsManager = ttsManager
    val ttsState by ttsManager.state.collectAsState()

    val searchEngine = remember(mainText) { ReaderSearchEngine(mainText) }

    LaunchedEffect(Unit) {
        SettingsManager.settingsChanged.collect {
            state.reloadGeneralSettings()
        }
    }
    LaunchedEffect(Unit) {
        SettingsManager.ttsSettingsChanged.collect {
            state.reloadTtsSettings()
            state.ttsSettingsVersion++
        }
    }
    LaunchedEffect(Unit) {
        SettingsManager.autoScrollSettingsChanged.collect {
            state.reloadAutoScrollSettings()
            state.autoScrollSettingsVersion++
        }
    }

    LaunchedEffect(state.isAutoScrollEnabled) {
        if (state.isAutoScrollEnabled) {
            state.isAutoScrollPaused = false
            state.autoScrollProgress = 0f
        } else {
            state.autoScrollProgress = 0f
        }
    }

    LaunchedEffect(state.isDistractionFreeSaved) {
        if (state.isDistractionFreeMode != state.isDistractionFreeSaved) {
            state.isDistractionFreeMode = state.isDistractionFreeSaved
            if (state.isDistractionFreeSaved) {
                state.isHideBars = true
            }
        }
    }

    LaunchedEffect(state.showGestureIndicatorTime) {
        if (state.showGestureIndicatorTime > 0L) {
            delay(1500L)
            state.gestureIndicatorText = null
        }
    }

    LaunchedEffect(mainText) {
        ttsManager.prepareBookAsync(mainText)
    }
    LaunchedEffect(sha1, bookTitle, authorAndChapter) {
        ttsManager.setBookMetadata(sha1 = sha1, title = bookTitle, author = authorAndChapter)
    }
    LaunchedEffect(state.ttsSettingsVersion, ttsManager) {
        ttsManager.syncSettingsFromPrefs()
    }
    DisposableEffect(ttsManager) {
        onDispose {
            ttsManager.release()
        }
    }

    val fragmentActivity = state.fragmentActivity
    LaunchedEffect(fragmentActivity) {
        if (fragmentActivity is BookReaderActivity) {
            fragmentActivity.navigationEvents.collect { offset ->
                state.recordJumpOriginIfSignificant(offset)
                state.pendingTargetOffset = offset
            }
        }
    }

    LaunchedEffect(state.currentBrightness, state.isAutoBrightnessEnabled) {
        (context as? Activity)?.let { act ->
            if (state.isAutoBrightnessEnabled) {
                act.window.attributes = act.window.attributes.apply {
                    screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                }
            } else {
                BrightnessHelper.setBrightness(act, state.currentBrightness)
            }
        }
    }

    val window = (context as? Activity)?.window
    val themeType = state.themeType
    val isFullScreenCleanMode = state.isFullScreenCleanMode
    DisposableEffect(window, themeType, isFullScreenCleanMode) {
        if (window != null) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            val insetsController = WindowCompat.getInsetsController(window, view)
            val isDarkTheme = themeType == ThemeType.NIGHT
            insetsController.isAppearanceLightStatusBars = !isDarkTheme
            insetsController.isAppearanceLightNavigationBars = !isDarkTheme
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            window.navigationBarColor = android.graphics.Color.TRANSPARENT

            if (isFullScreenCleanMode) {
                insetsController.hide(WindowInsetsCompat.Type.systemBars())
                insetsController.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                insetsController.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            if (window != null) {
                val insetsController = WindowCompat.getInsetsController(window, view)
                insetsController.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    LaunchedEffect(sha1) {
        if (sha1.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                try {
                    val dao = database.bookDao()
                    val currentBook = dao.getBookBySha1(sha1)
                    val seriesName = currentBook?.series?.trim()
                    if (!seriesName.isNullOrEmpty()) {
                        val targetNorm = BookDeduplicator.normalizeSeries(seriesName)
                        val seriesBooks = if (targetNorm.isNotEmpty()) {
                            dao.getAllBooksSync()
                                .filter { BookDeduplicator.normalizeSeries(it.series) == targetNorm }
                                .sortedWith(
                                    compareBy(
                                        { it.seriesIndex ?: Int.MAX_VALUE },
                                        { it.title.lowercase(Locale.ROOT) }
                                    )
                                )
                        } else {
                            dao.getBooksBySeriesSync(seriesName)
                        }
                        val idx = seriesBooks.indexOfFirst { it.sha1 == sha1 }
                        if (idx != -1 && idx + 1 < seriesBooks.size) {
                            state.nextSeriesBook = seriesBooks[idx + 1]
                            state.nextSeriesPositionText = "${idx + 2} из ${seriesBooks.size}"
                        } else {
                            state.nextSeriesBook = null
                            state.nextSeriesPositionText = ""
                        }
                    } else {
                        state.nextSeriesBook = null
                        state.nextSeriesPositionText = ""
                    }
                } catch (_: Exception) {
                    state.nextSeriesBook = null
                }
            }
        }
    }

    LaunchedEffect(mainText, sha1, hasLoadError) {
        if (mainText.isNotEmpty() && !hasLoadError) {
            val cachedChapters = ReaderDocumentCache.getChapters(sha1)
            if (cachedChapters != null) {
                state.chapters = cachedChapters
            } else {
                val parsed = ReaderChapterExtractor.parseChapters(mainText)
                if (sha1.isNotEmpty()) {
                    ReaderDocumentCache.putChapters(sha1, parsed)
                }
                state.chapters = parsed
            }
        } else {
            state.chapters = emptyList()
        }
    }

    LaunchedEffect(state.isSearchMode, state.searchQuery, mainText) {
        if (!state.isSearchMode) {
            state.isSearching = false
            state.webViewRef?.evaluateJavascript("window.clearSearchHighlight && window.clearSearchHighlight();", null)
            return@LaunchedEffect
        }
        val trimmed = state.searchQuery.trim()
        if (trimmed.isEmpty()) {
            state.searchResults = emptyList()
            state.currentSearchIndex = -1
            state.isSearching = false
            state.webViewRef?.evaluateJavascript("window.clearSearchHighlight && window.clearSearchHighlight();", null)
            return@LaunchedEffect
        }
        state.isSearching = true
        delay(180L)
        val results = searchEngine.search(trimmed)
        state.searchResults = results
        state.isSearching = false
        if (results.isNotEmpty()) {
            val currentOffset = state.savedTextOffset
            var nearestIndex = 0
            for (i in results.indices) {
                if (results[i].sourceStartOffset >= currentOffset) {
                    nearestIndex = i
                    break
                }
            }
            state.jumpToSearchMatchAt(nearestIndex, results)
        } else {
            state.currentSearchIndex = -1
            state.webViewRef?.evaluateJavascript("window.clearSearchHighlight && window.clearSearchHighlight();", null)
        }
    }

    LaunchedEffect(state.isSilentModeEnabled, state.webViewRef) {
        try {
            view.isSoundEffectsEnabled = !state.isSilentModeEnabled
            state.webViewRef?.isSoundEffectsEnabled = !state.isSilentModeEnabled
        } catch (_: Exception) {
        }
    }

    LaunchedEffect(state.webViewRef, state.isProgressLoaded, state.ttsHighlightColor, state.themeType) {
        val wv = state.webViewRef ?: return@LaunchedEffect
        if (!state.isProgressLoaded) return@LaunchedEffect
        val isDarkNow = state.themeType == ThemeType.NIGHT
        val (bgRgba, outlineRgba) = ReaderWebViewPaginator.resolveTtsHighlightColors(state.ttsHighlightColor, isDarkNow)
        val escapedBg = JSONObject.quote(bgRgba)
        val escapedOutline = JSONObject.quote(outlineRgba)
        wv.evaluateJavascript(
            "window.setTtsHighlightStyle && window.setTtsHighlightStyle($escapedBg, $escapedOutline);",
            null
        )
    }

    LaunchedEffect(
        state.webViewRef,
        state.isProgressLoaded,
        state.isTtsHighlightEnabled,
        ttsState.isActive,
        ttsState.currentSegmentIndex,
        ttsState.currentCharOffset,
        ttsState.currentSnippet
    ) {
        val wv = state.webViewRef ?: return@LaunchedEffect
        if (!state.isProgressLoaded) return@LaunchedEffect
        if (ttsState.isActive && state.isTtsHighlightEnabled && ttsState.currentSnippet.isNotBlank()) {
            val escapedSnippet = JSONObject.quote(ttsState.currentSnippet)
            val targetOffset = ttsState.currentCharOffset
            wv.evaluateJavascript(
                "window.highlightTtsSegment ? window.highlightTtsSegment($escapedSnippet, $targetOffset) : false;"
            ) { result ->
                if (result == "false" || result == "null") {
                    state.pendingTargetOffset = targetOffset
                }
            }
        } else {
            wv.evaluateJavascript("window.clearTtsHighlight && window.clearTtsHighlight();", null)
        }
    }

    DisposableEffect(state.webViewRef) {
        onDispose {
            state.webViewRef?.evaluateJavascript("window.clearTtsHighlight && window.clearTtsHighlight();", null)
        }
    }

    LaunchedEffect(ttsState.isPlaying) {
        if (ttsState.isPlaying && state.isAutoScrollEnabled && !state.isAutoScrollPaused) {
            state.isAutoScrollPaused = true
        }
    }

    LaunchedEffect(
        state.isAutoScrollEnabled,
        state.isAutoScrollPaused,
        state.autoScrollSecondsPerPage,
        state.currentWebViewPage,
        state.totalWebViewPages,
        ttsState.isPlaying,
        ttsState.isActive,
        state.isSearchMode,
        state.isProgressLoaded
    ) {
        val shouldRun = state.isAutoScrollEnabled &&
            !state.isAutoScrollPaused &&
            !ttsState.isPlaying &&
            !ttsState.isActive &&
            !state.isSearchMode &&
            state.isProgressLoaded &&
            state.totalWebViewPages > 1

        if (!shouldRun) {
            if (state.isAutoScrollEnabled && state.totalWebViewPages > 1 && state.currentWebViewPage >= state.totalWebViewPages - 1) {
                state.autoScrollProgress = 1f
            } else if (!state.isAutoScrollEnabled) {
                state.autoScrollProgress = 0f
            }
            return@LaunchedEffect
        }

        if (state.currentWebViewPage >= state.totalWebViewPages - 1) {
            state.isAutoScrollPaused = true
            state.autoScrollProgress = 1f
            return@LaunchedEffect
        }

        state.autoScrollProgress = 0f
        val durationMs = (state.autoScrollSecondsPerPage.coerceIn(5, 90) * 1000L)
        val tickMs = 50L
        var elapsedMs = 0L
        while (elapsedMs < durationMs) {
            delay(tickMs)
            elapsedMs += tickMs
            state.autoScrollProgress = (elapsedMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        }
        state.autoScrollProgress = 0f
        state.webViewRef?.evaluateJavascript("if (window.nextPage) { window.nextPage(); }", null)
    }

    val awakeLifecycleOwner = LocalLifecycleOwner.current
    var isReaderResumed by remember(awakeLifecycleOwner) {
        mutableStateOf(awakeLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(awakeLifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isReaderResumed = true
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP,
                Lifecycle.Event.ON_DESTROY -> isReaderResumed = false
                else -> Unit
            }
        }
        awakeLifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            awakeLifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(
        isReaderResumed,
        state.isSilentModeEnabled,
        state.isAutoScrollEnabled,
        state.isAutoScrollPaused,
        state.currentWebViewPage,
        ttsState.isPlaying
    ) {
        val act = context as? Activity
        if (!isReaderResumed) {
            try {
                act?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } catch (_: Exception) {}
            return@LaunchedEffect
        }
        val keepAwake = state.isSilentModeEnabled || (state.isAutoScrollEnabled && !state.isAutoScrollPaused)
        if (!keepAwake) {
            try {
                act?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } catch (_: Exception) {}
            return@LaunchedEffect
        }
        try {
            act?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } catch (_: Exception) {}
        if (!state.isSilentModeEnabled || ttsState.isPlaying) {
            return@LaunchedEffect
        }
        delay(4 * 60 * 1000L)
        if (!awakeLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            return@LaunchedEffect
        }
        state.triggerVibration(true)
        while (true) {
            delay(60 * 1000L)
            if (!awakeLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                return@LaunchedEffect
            }
            state.triggerVibration(true)
        }
    }

    LaunchedEffect(state.isSleepTimerEnabled, state.sleepTimerDuration, state.sleepTimerResetNonce) {
        if (state.isSleepTimerEnabled) {
            state.sleepTimerRemaining = state.sleepTimerDuration * 60 * 1000L
            while (state.sleepTimerRemaining > 0 && state.isSleepTimerEnabled) {
                delay(1000L)
                state.sleepTimerRemaining -= 1000L
            }
            if (state.isSleepTimerEnabled && state.sleepTimerRemaining <= 0) {
                ttsManager.pause()
                ttsManager.setSleepFadeVolume(1.0f)
                if (state.isAutoScrollEnabled) {
                    state.isAutoScrollPaused = true
                }
                SettingsManager.setSleepTimerEnabled(context, false)
                state.isSleepTimerEnabled = false
                state.showGestureIndicator("Таймер сна: озвучка на паузе", Icons.Filled.Timer)
            }
        } else {
            state.sleepTimerRemaining = 0L
            ttsManager.setSleepFadeVolume(1.0f)
        }
    }

    LaunchedEffect(
        state.isSleepTimerEnabled,
        state.isTtsFadeOutEnabled,
        state.sleepTimerRemaining,
        state.sleepTimerDuration,
        ttsState.isPlaying
    ) {
        if (!state.isSleepTimerEnabled || !state.isTtsFadeOutEnabled || !ttsState.isPlaying || state.sleepTimerRemaining <= 0L) {
            ttsManager.setSleepFadeVolume(1.0f)
            return@LaunchedEffect
        }
        val totalMs = (state.sleepTimerDuration.coerceAtLeast(1) * 60_000L)
        val fadeWindowMs = minOf(60_000L, (totalMs * 0.25f).toLong().coerceAtLeast(10_000L))
        if (state.sleepTimerRemaining <= fadeWindowMs) {
            val scale = (state.sleepTimerRemaining.toFloat() / fadeWindowMs.toFloat()).coerceIn(0.08f, 1.0f)
            ttsManager.setSleepFadeVolume(scale)
        } else {
            ttsManager.setSleepFadeVolume(1.0f)
        }
    }

    DisposableEffect(state.isSleepTimerEnabled, state.isShakeToExtendEnabled) {
        if (!state.isSleepTimerEnabled || !state.isShakeToExtendEnabled) {
            onDispose { }
        } else {
            val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            val accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            var lastShakeAt = 0L
            val shakeListener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent?) {
                    if (event == null || state.sleepTimerRemaining <= 0L) return
                    val gx = event.values[0] / SensorManager.GRAVITY_EARTH
                    val gy = event.values[1] / SensorManager.GRAVITY_EARTH
                    val gz = event.values[2] / SensorManager.GRAVITY_EARTH
                    val gForce = sqrt(gx * gx + gy * gy + gz * gz)
                    val now = System.currentTimeMillis()
                    if (gForce > 2.35f && now - lastShakeAt > 3000L) {
                        lastShakeAt = now
                        state.sleepTimerRemaining += 10 * 60 * 1000L
                        state.triggerVibration(false)
                        state.showGestureIndicator("Таймер продлён: +10 мин", Icons.Filled.Timer)
                    }
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
            }
            if (accelerometer != null) {
                sensorManager.registerListener(shakeListener, accelerometer, SensorManager.SENSOR_DELAY_UI)
            }
            onDispose {
                sensorManager?.unregisterListener(shakeListener)
            }
        }
    }

    LaunchedEffect(state.chapters) {
        ttsManager.setChapterBoundaries(state.chapters.map { it.endOffset })
    }

    var lastPacePage by remember(sha1) { mutableIntStateOf(-1) }
    var lastPaceTimestamp by remember(sha1) { mutableLongStateOf(0L) }
    LaunchedEffect(state.currentWebViewPage, state.isRestoringProgress, state.isProgressLoaded, ttsState.isPlaying) {
        if (!state.isProgressLoaded || state.isRestoringProgress || ttsState.isPlaying) {
            lastPacePage = state.currentWebViewPage
            lastPaceTimestamp = System.currentTimeMillis()
            return@LaunchedEffect
        }
        val now = System.currentTimeMillis()
        if (lastPacePage >= 0 && state.currentWebViewPage == lastPacePage + 1 && lastPaceTimestamp > 0L) {
            val elapsed = now - lastPaceTimestamp
            ReadingTimeEstimator.recordPageRead(
                context = context,
                elapsedMs = elapsed,
                totalChars = mainText.length,
                totalPages = state.totalWebViewPages
            )
            state.readingCharsPerMinute = SettingsManager.getReadingCharsPerMinute(context)
        }
        lastPacePage = state.currentWebViewPage
        lastPaceTimestamp = now
    }

    var loadedBookTotalChars by remember(sha1) { mutableIntStateOf(0) }
    var anchorRefinedOnOpen by remember(sha1) { mutableStateOf(false) }

    LaunchedEffect(sha1, initialOffsetExtra) {
        if (initialOffsetExtra >= 0) {
            state.savedTextOffset = initialOffsetExtra
            state.pendingTargetOffset = initialOffsetExtra
            state.isRestoringProgress = initialOffsetExtra > 0
            state.isProgressLoaded = true
        } else if (sha1.isNotEmpty()) {
            val bookEntity = database.bookDao().getBookBySha1(sha1)
            loadedBookTotalChars = bookEntity?.totalCharacters ?: 0
            val progress = progressRepository.getProgress(sha1)
            val readerPrefs = context.getSharedPreferences("reader_prefs", Context.MODE_PRIVATE)
            val spOffset = readerPrefs.getInt("book_char_offset_$sha1", 0)
            val spPage = readerPrefs.getInt("book_page_$sha1", 0)
            val spTimestamp = readerPrefs.getLong("book_last_timestamp_$sha1", 0L)
            val safeRecord = SafeProgressManager.getInstance(context).loadProgressRecord(sha1)

            val roomOffset = progress?.sourceOffset ?: 0
            val roomPage = bookEntity?.currentPageIndex ?: 0
            val roomTimestamp = progress?.updatedAt ?: 0L

            class ProgressCandidate(val offset: Int, val page: Int, val timestamp: Long)
            val candidates = listOf(
                ProgressCandidate(roomOffset, roomPage, roomTimestamp),
                ProgressCandidate(spOffset, spPage, spTimestamp),
                ProgressCandidate(safeRecord.textOffset, safeRecord.pageIndex, safeRecord.timestamp)
            )
            val timedCandidates = buildList {
                if (roomTimestamp > 0L && (roomOffset > 0 || roomPage > 0)) {
                    add(ProgressCandidate(roomOffset, roomPage, roomTimestamp))
                }
                if (spTimestamp > 0L) {
                    add(ProgressCandidate(spOffset, spPage, spTimestamp))
                }
                if (safeRecord.timestamp > 0L) {
                    add(ProgressCandidate(safeRecord.textOffset, safeRecord.pageIndex, safeRecord.timestamp))
                }
            }
            val best = if (timedCandidates.isNotEmpty()) {
                timedCandidates.maxByOrNull { it.timestamp }!!
            } else {
                candidates.maxByOrNull { it.offset }!!
            }

            val restoredOffset = best.offset
            state.savedTextOffset = restoredOffset
            state.currentWebViewPage = if (best.offset > 0 || best.page > 0 || best.timestamp > 0L) {
                best.page.coerceAtLeast(0)
            } else {
                0
            }
            state.hasProgressToPersist = best.offset > 0 || best.page > 0 || spTimestamp > 0L || safeRecord.timestamp > 0L
            if (safeRecord.totalPages > 0) {
                state.totalWebViewPages = safeRecord.totalPages
            }

            if (restoredOffset > 0) {
                state.pendingTargetOffset = restoredOffset
            } else {
                state.isRestoringProgress = false
            }
            state.isProgressLoaded = true
            android.util.Log.d("ReadingProgress", "RESTORE bookId=$sha1 offset=$restoredOffset page=${state.currentWebViewPage}/${state.totalWebViewPages} ts=${best.timestamp}")
        }
    }

    LaunchedEffect(mainText, state.isProgressLoaded, hasLoadError) {
        if (!anchorRefinedOnOpen &&
            initialOffsetExtra < 0 &&
            sha1.isNotEmpty() &&
            state.isProgressLoaded &&
            !hasLoadError &&
            mainText.isNotEmpty() &&
            state.savedTextOffset > 0
        ) {
            anchorRefinedOnOpen = true
            val lengthDiffers = loadedBookTotalChars > 0 && abs(loadedBookTotalChars - mainText.length) > 120
            if (lengthDiffers) {
                val anchor = ReadingPositionAnchorHelper.getLastAnchorSnippet(context, sha1)
                if (anchor.isNotBlank()) {
                    val resolved = ReadingPositionAnchorHelper.resolveOffsetWithAnchor(
                        mainText = mainText,
                        expectedOffset = state.savedTextOffset,
                        totalChars = loadedBookTotalChars,
                        anchorSnippet = anchor
                    )
                    if (abs(resolved - state.savedTextOffset) > 12) {
                        state.savedTextOffset = resolved
                        state.pendingTargetOffset = resolved
                    }
                }
            }
        }
    }

    LaunchedEffect(state.savedTextOffset, sha1, state.currentWebViewPage, state.totalWebViewPages, hasLoadError) {
        if (!state.isRestoringProgress && !hasLoadError && sha1.isNotEmpty() && state.savedTextOffset >= 0) {
            delay(400)

            val totalChars = if (mainText.isNotEmpty()) {
                mainText.length
            } else {
                database.bookDao().getBookBySha1(sha1)?.totalCharacters ?: 0
            }
            val effectiveOffset = BookReadingStatus.computeEffectiveCharOffset(
                rawOffset = state.savedTextOffset,
                pageIndex = state.currentWebViewPage,
                totalPages = state.totalWebViewPages,
                totalChars = totalChars
            )
            if (effectiveOffset <= 0 && state.currentWebViewPage <= 0 && !state.hasProgressToPersist) {
                return@LaunchedEffect
            }

            val now = System.currentTimeMillis()
            val anchorSnippet = if (mainText.isNotEmpty()) {
                ReadingPositionAnchorHelper.extractSnippet(mainText, effectiveOffset)
            } else {
                ""
            }
            if (anchorSnippet.isNotBlank()) {
                ReadingPositionAnchorHelper.saveLastAnchorSnippet(context, sha1, anchorSnippet)
            }
            PositionHistoryManager.recordPoint(
                context = context,
                sha1 = sha1,
                charOffset = effectiveOffset,
                page = state.currentWebViewPage,
                totalChars = totalChars,
                anchorSnippet = anchorSnippet,
                reason = "read",
                timestamp = now
            )

            android.util.Log.d("ReadingProgress", "SAVE (debounce) bookId=$sha1 offset=$effectiveOffset (raw=${state.savedTextOffset}) page=${state.currentWebViewPage}/${state.totalWebViewPages} totalChars=$totalChars")
            database.bookDao().updateProgressAndPage(
                sha1 = sha1,
                charOffset = effectiveOffset,
                pageIndex = state.currentWebViewPage,
                totalChars = totalChars,
                timestamp = now
            )
            SafeProgressManager.getInstance(context).saveProgressWithTimestamp(
                bookId = sha1,
                pageIndex = state.currentWebViewPage,
                totalPages = state.totalWebViewPages,
                textOffset = effectiveOffset,
                timestamp = now
            )
            context.getSharedPreferences("reader_prefs", Context.MODE_PRIVATE).edit()
                .putInt("book_page_$sha1", state.currentWebViewPage)
                .putInt("book_total_pages_$sha1", state.totalWebViewPages)
                .putInt("book_char_offset_$sha1", effectiveOffset)
                .putLong("book_last_timestamp_$sha1", now)
                .apply()
            SafeProgressManager.getInstance(context).saveLastOpenedBookId(sha1)
            SettingsManager.setLastReadBookSha1(context, sha1)
            SyncSettingsManager.recordLastReadBook(context, sha1)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    val latestSavedOffset by rememberUpdatedState(state.savedTextOffset)
    val latestWebViewPage by rememberUpdatedState(state.currentWebViewPage)
    val latestTotalPages by rememberUpdatedState(state.totalWebViewPages)
    val latestMainTextLength by rememberUpdatedState(mainText.length)
    val latestHasLoadError by rememberUpdatedState(hasLoadError)
    val latestHasProgressToPersist by rememberUpdatedState(state.hasProgressToPersist)

    DisposableEffect(lifecycleOwner, sha1) {
        var lastDispatchedOffset = -1
        var lastDispatchedPage = -1
        var lastDispatchedAt = 0L

        fun persistProgressAsync() {
            if (latestHasLoadError) return
            val rawOffsetToSave = latestSavedOffset
            val pageToSave = latestWebViewPage
            val totalToSave = latestTotalPages
            val textLengthSnapshot = latestMainTextLength
            val hadProgressSnapshot = latestHasProgressToPersist
            if (sha1.isNotEmpty() && rawOffsetToSave >= 0) {
                val quickEffectiveOffset = BookReadingStatus.computeEffectiveCharOffset(
                    rawOffset = rawOffsetToSave,
                    pageIndex = pageToSave,
                    totalPages = totalToSave,
                    totalChars = textLengthSnapshot
                )
                if (quickEffectiveOffset <= 0 && pageToSave <= 0 && !hadProgressSnapshot) {
                    return
                }
                val now = System.currentTimeMillis()
                if (quickEffectiveOffset == lastDispatchedOffset &&
                    pageToSave == lastDispatchedPage &&
                    now - lastDispatchedAt < 1500L
                ) {
                    return
                }
                lastDispatchedOffset = quickEffectiveOffset
                lastDispatchedPage = pageToSave
                lastDispatchedAt = now

                val appContext = context.applicationContext
                val suppressLastBook = (context as? BookReaderActivity)?.suppressLastBookRecord == true
                appContext.getSharedPreferences("reader_prefs", Context.MODE_PRIVATE).edit()
                    .putInt("book_page_$sha1", pageToSave)
                    .putInt("book_total_pages_$sha1", totalToSave)
                    .putInt("book_char_offset_$sha1", quickEffectiveOffset)
                    .putLong("book_last_timestamp_$sha1", now)
                    .apply()
                readerPersistenceScope.launch {
                    withContext(NonCancellable) {
                        runCatching {
                            val totalChars = if (textLengthSnapshot > 0) {
                                textLengthSnapshot
                            } else {
                                database.bookDao().getBookBySha1(sha1)?.totalCharacters ?: 0
                            }
                            val effectiveOffset = BookReadingStatus.computeEffectiveCharOffset(
                                rawOffset = rawOffsetToSave,
                                pageIndex = pageToSave,
                                totalPages = totalToSave,
                                totalChars = totalChars
                            )
                            if (effectiveOffset <= 0 && pageToSave <= 0 && !hadProgressSnapshot) return@runCatching

                            val cachedRaw = ReaderDocumentCache.getRawContent(sha1)
                            val anchorSnippet = if (!cachedRaw.isNullOrBlank()) {
                                ReadingPositionAnchorHelper.extractSnippet(cachedRaw, effectiveOffset)
                            } else {
                                ReadingPositionAnchorHelper.getLastAnchorSnippet(appContext, sha1)
                            }
                            if (anchorSnippet.isNotBlank()) {
                                ReadingPositionAnchorHelper.saveLastAnchorSnippet(appContext, sha1, anchorSnippet)
                            }
                            PositionHistoryManager.recordPoint(
                                context = appContext,
                                sha1 = sha1,
                                charOffset = effectiveOffset,
                                page = pageToSave,
                                totalChars = totalChars,
                                anchorSnippet = anchorSnippet,
                                reason = "read",
                                timestamp = now
                            )

                            database.bookDao().updateProgressAndPage(
                                sha1 = sha1,
                                charOffset = effectiveOffset,
                                pageIndex = pageToSave,
                                totalChars = totalChars,
                                timestamp = now
                            )
                            SafeProgressManager.getInstance(appContext).saveProgressWithTimestamp(
                                bookId = sha1,
                                pageIndex = pageToSave,
                                totalPages = totalToSave,
                                textOffset = effectiveOffset,
                                timestamp = now
                            )
                            appContext.getSharedPreferences("reader_prefs", Context.MODE_PRIVATE).edit()
                                .putInt("book_page_$sha1", pageToSave)
                                .putInt("book_total_pages_$sha1", totalToSave)
                                .putInt("book_char_offset_$sha1", effectiveOffset)
                                .putLong("book_last_timestamp_$sha1", now)
                                .apply()
                            if (!suppressLastBook) {
                                SafeProgressManager.getInstance(appContext).saveLastOpenedBookIdSync(sha1)
                                SettingsManager.setLastReadBookSha1(appContext, sha1)
                                SyncSettingsManager.recordLastReadBook(appContext, sha1)
                                LauncherShortcutHelper.refresh(appContext)
                            }
                            ProgressSyncWorker.scheduleProgressSync(
                                context = appContext,
                                sha1 = sha1,
                                charOffset = effectiveOffset,
                                timestamp = now
                            )
                        }
                    }
                }
            }
        }

        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                persistProgressAsync()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            persistProgressAsync()
        }
    }

    val activity = context as? BookReaderActivity
    DisposableEffect(state.webViewRef) {
        activity?.shouldInterceptVolumeKeys = { state.canTurnPageWithVolumeKey() }
        activity?.onNextPage = {
            state.webViewRef?.evaluateJavascript("window.nextPage();", null)
            if (SettingsManager.isHapticFeedbackEnabled(context)) state.triggerVibration(false)
        }
        activity?.onPrevPage = {
            state.webViewRef?.evaluateJavascript("window.prevPage();", null)
            if (SettingsManager.isHapticFeedbackEnabled(context)) state.triggerVibration(false)
        }
        onDispose {
            activity?.onNextPage = null
            activity?.onPrevPage = null
            activity?.shouldInterceptVolumeKeys = null
        }
    }

    return Triple(state, bookmarks, bookNotes to noteHighlightsJson)
}
