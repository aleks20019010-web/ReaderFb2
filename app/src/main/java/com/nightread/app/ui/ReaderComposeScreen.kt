package com.nightread.app.ui

import android.view.KeyEvent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nightread.app.data.ReadingTimeEstimator
import com.nightread.app.data.SettingsManager
import com.nightread.app.ui.customlayout.ReaderWebViewComponent
import com.nightread.app.ui.customlayout.ReaderWebViewEngine
import com.nightread.app.ui.reader.ReaderAutoScrollBar
import com.nightread.app.ui.reader.ReaderBottomBar
import com.nightread.app.ui.reader.ReaderFootnotePopupOverlay
import com.nightread.app.ui.reader.ReaderGestureIndicatorOverlay
import com.nightread.app.ui.reader.ReaderImageZoomOverlayContainer
import com.nightread.app.ui.reader.ReaderImageZoomState
import com.nightread.app.ui.reader.ReaderJumpToPageDialog
import com.nightread.app.ui.reader.ReaderNextSeriesCard
import com.nightread.app.ui.reader.ReaderSearchOverlay
import com.nightread.app.ui.reader.ReaderStatusBarOverlay
import com.nightread.app.ui.reader.ReaderTocBottomSheet
import com.nightread.app.ui.reader.ReaderTopBar
import com.nightread.app.ui.reader.ReaderTtsMiniPlayerBar
import com.nightread.app.ui.reader.rememberReaderSessionState
import kotlin.math.abs

enum class ThemeType(val displayName: String) {
    DAY("День"),
    NIGHT("Ночь"),
    SEPIA("Сепия"),
    SEPIA_CONTRAST("Сепия контраст"),
    HIGH_CONTRAST("Высокая контрастность")
}

private data class PreparedReaderHtml(
    val html: String,
    val styleKey: String,
    val animationMode: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderComposeScreen(
    sha1: String = "",
    bookTitle: String = "",
    authorAndChapter: String = "",
    mainText: String = "",
    notesMap: Map<String, String> = emptyMap(),
    isLoading: Boolean = false,
    hasLoadError: Boolean = false,
    initialOffsetExtra: Int = -1,
    onBackClick: () -> Unit = {}
) {
    val context = LocalContext.current
    val layoutDirection = LocalLayoutDirection.current

    val (state, bookmarks, notesPair) = rememberReaderSessionState(
        sha1 = sha1,
        bookTitle = bookTitle,
        authorAndChapter = authorAndChapter,
        mainText = mainText,
        notesMap = notesMap,
        hasLoadError = hasLoadError,
        initialOffsetExtra = initialOffsetExtra
    )
    val (bookNotes, noteHighlightsJson) = notesPair
    val ttsState by state.ttsManager.state.collectAsState()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val (bgColor, textColor) = state.themeColors
    val font = state.mappedFontFamily
    val mappedFontWeight = state.mappedFontWeight

    val currentChapter = remember(state.savedTextOffset, state.chapters) {
        state.currentChapter
    }

    val remainingTimeEstimate = remember(
        mainText.length,
        state.savedTextOffset,
        currentChapter,
        state.readingCharsPerMinute
    ) {
        if (mainText.isEmpty()) null
        else ReadingTimeEstimator.estimate(
            totalChars = mainText.length,
            currentOffset = state.savedTextOffset,
            chapterEndOffset = currentChapter?.endOffset,
            charsPerMinute = state.readingCharsPerMinute
        )
    }

    val remainingTimeLabel = remember(remainingTimeEstimate, state.chapters.size) {
        remainingTimeEstimate?.let {
            ReadingTimeEstimator.formatStatusBarLabel(it, hasMultipleChapters = state.chapters.size > 1)
        }.orEmpty()
    }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    val cutoutInsets = WindowInsets.displayCutout.asPaddingValues()

    Scaffold(
        containerColor = bgColor,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        modifier = Modifier
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && state.canTurnPageWithVolumeKey()) {
                    when (event.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_VOLUME_DOWN -> {
                            state.webViewRef?.evaluateJavascript("window.nextPage();", null)
                            if (SettingsManager.isHapticFeedbackEnabled(context)) state.triggerVibration(false)
                            true
                        }
                        KeyEvent.KEYCODE_VOLUME_UP -> {
                            state.webViewRef?.evaluateJavascript("window.prevPage();", null)
                            if (SettingsManager.isHapticFeedbackEnabled(context)) state.triggerVibration(false)
                            true
                        }
                        else -> false
                    }
                } else false
            }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            if (isLoading) {
                val infiniteTransition = rememberInfiniteTransition(label = "pulse")
                val loadingAlpha by infiniteTransition.animateFloat(
                    initialValue = 0.3f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(800, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "alpha"
                )
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator(
                            color = textColor,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(24.dp))
                        Text(
                            text = "Загрузка книги...",
                            color = textColor.copy(alpha = loadingAlpha),
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = font
                        )
                    }
                }
            } else {
                Box(modifier = Modifier.fillMaxSize()) {
                    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                        val density = LocalDensity.current
                        val maxWidthPx = constraints.maxWidth
                        val maxHeightPx = constraints.maxHeight

                        if (!state.isProgressLoaded || maxWidthPx <= 0 || maxHeightPx <= 0) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(
                                    color = textColor,
                                    modifier = Modifier.size(48.dp)
                                )
                            }
                        } else {
                            val textColorHex = String.format("#%06X", (0xFFFFFF and textColor.toArgb()))
                            val bgColorHex = String.format("#%06X", (0xFFFFFF and bgColor.toArgb()))
                            val densityVal = density.density
                            val widthDp = (maxWidthPx / densityVal).toInt().coerceAtLeast(1)
                            val heightDp = (maxHeightPx / densityVal).toInt().coerceAtLeast(1)

                            // Динамически учитываем вырез камеры (cutout) и безопасные отступы сверху, снизу и по бокам
                            // Не меняем отступы при показе/скрытии оверлейных панелей, чтобы текст не перевёрстывался при тапе по центру
                            val cutoutTopDp = cutoutInsets.calculateTopPadding().value.toInt()
                            val topPaddingDpVal = if (cutoutTopDp > 0) cutoutTopDp + 8 else 24

                            val cutoutBottomDp = cutoutInsets.calculateBottomPadding().value.toInt()
                            val bottomPaddingDpVal = cutoutBottomDp + (if (state.isStatusBarEnabled) 26 else 10)

                            val cutoutLeftDp = cutoutInsets.calculateLeftPadding(layoutDirection).value.toInt()
                            val cutoutRightDp = cutoutInsets.calculateRightPadding(layoutDirection).value.toInt()
                            val leftPaddingDpVal = maxOf(state.sideMarginsDp, cutoutLeftDp + 6)
                            val rightPaddingDpVal = maxOf(state.sideMarginsDp, cutoutRightDp + 6)

                            val currentStyleKeySnapshot = "${state.fontFamilyStr}-${state.fontSize}-${mappedFontWeight.weight.toFloat()}-${state.lineSpacing}-$textColorHex-$bgColorHex-${state.isHyphenationEnabled}-$topPaddingDpVal-$bottomPaddingDpVal-$leftPaddingDpVal-$rightPaddingDpVal-${state.textAlignment}-${state.paragraphIndentDp}-${state.letterSpacingEm}-${state.wordSpacingEm}"
                            val bookKey = sha1.ifEmpty { "default" }

                            val preparedHtml by produceState<PreparedReaderHtml?>(
                                initialValue = null,
                                bookKey,
                                mainText
                            ) {
                                if (mainText.isEmpty() && !hasLoadError) {
                                    value = null
                                    return@produceState
                                }
                                val initialOffsetSnapshot = state.savedTextOffset
                                val fontFamilySnapshot = state.fontFamilyStr
                                val fontSizeSnapshot = state.fontSize
                                val fontWeightSnapshot = mappedFontWeight.weight.toFloat()
                                val lineSpacingSnapshot = state.lineSpacing
                                val textColorSnapshot = textColorHex
                                val bgColorSnapshot = bgColorHex
                                val animSnapshot = state.pageAnimation
                                val hyphensSnapshot = state.isHyphenationEnabled
                                val alignSnapshot = state.textAlignment
                                val indentSnapshot = state.paragraphIndentDp
                                val lsSnapshot = state.letterSpacingEm
                                val wsSnapshot = state.wordSpacingEm
                                val topPadSnapshot = topPaddingDpVal
                                val bottomPadSnapshot = bottomPaddingDpVal
                                val leftPadSnapshot = leftPaddingDpVal
                                val rightPadSnapshot = rightPaddingDpVal
                                val builtStyleKey = currentStyleKeySnapshot
                                val html = withContext(Dispatchers.Default) {
                                    ReaderWebViewEngine.prepareHtmlForBook(
                                        context = context,
                                        bookId = bookKey,
                                        mainText = mainText,
                                        fontFamily = fontFamilySnapshot,
                                        fontSize = fontSizeSnapshot,
                                        fontWeight = fontWeightSnapshot,
                                        lineHeight = lineSpacingSnapshot,
                                        textColorHex = textColorSnapshot,
                                        bgColorHex = bgColorSnapshot,
                                        viewportWidth = widthDp,
                                        viewportHeight = heightDp,
                                        pageAnimation = animSnapshot,
                                        topPaddingDp = topPadSnapshot,
                                        bottomPaddingDp = bottomPadSnapshot,
                                        leftPaddingDp = leftPadSnapshot,
                                        rightPaddingDp = rightPadSnapshot,
                                        isHyphenationEnabled = hyphensSnapshot,
                                        initialTargetOffset = initialOffsetSnapshot,
                                        textAlignment = alignSnapshot,
                                        paragraphIndentDp = indentSnapshot,
                                        letterSpacingEm = lsSnapshot,
                                        wordSpacingEm = wsSnapshot
                                    )
                                }
                                value = PreparedReaderHtml(
                                    html = html,
                                    styleKey = builtStyleKey,
                                    animationMode = animSnapshot
                                )
                            }

                            val readyHtml = preparedHtml
                            if (readyHtml == null) {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(
                                        color = textColor,
                                        modifier = Modifier.size(48.dp)
                                    )
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clipToBounds(),
                                    contentAlignment = Alignment.TopStart
                                ) {
                                    ReaderWebViewComponent(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .testTag("reader_webview"),
                                        htmlContent = readyHtml.html,
                                        initialLoadedStyleKey = readyHtml.styleKey,
                                        initialLoadedAnimationMode = readyHtml.animationMode,
                                        fontFamily = state.fontFamilyStr,
                                    fontSize = state.fontSize,
                                    fontWeight = mappedFontWeight.weight.toFloat(),
                                    lineHeight = state.lineSpacing,
                                    textColorHex = textColorHex,
                                    bgColorHex = bgColorHex,
                                    isHyphenationEnabled = state.isHyphenationEnabled,
                                    textAlignment = state.textAlignment,
                                    paragraphIndentDp = state.paragraphIndentDp,
                                    letterSpacingEm = state.letterSpacingEm,
                                    wordSpacingEm = state.wordSpacingEm,
                                    pageAnimation = state.pageAnimation,
                                    topPaddingDp = topPaddingDpVal,
                                    bottomPaddingDp = bottomPaddingDpVal,
                                    leftPaddingDp = leftPaddingDpVal,
                                    rightPaddingDp = rightPaddingDpVal,
                                    themeColor = textColor,
                                    bgColor = Color.Transparent,
                                    currentPage = state.currentWebViewPage,
                                    targetOffset = state.pendingTargetOffset,
                                    noteHighlightsJson = noteHighlightsJson,
                                    onTargetOffsetHandled = {
                                        state.pendingTargetOffset = null
                                        state.isRestoringProgress = false
                                    },
                                    onPositionChanged = { offset, page, total ->
                                        if (!hasLoadError) {
                                            if (page >= 0) {
                                                state.currentWebViewPage = page
                                                (context as? BookReaderActivity)?.currentPageIndex = page
                                            }
                                            if (total > 0) state.totalWebViewPages = total
                                            if (offset >= 0) {
                                                state.savedTextOffset = offset
                                                (context as? BookReaderActivity)?.let { act ->
                                                    act.currentCharOffset = offset
                                                    act.hasCurrentCharOffsetUpdate = true
                                                }
                                                state.isRestoringProgress = false
                                            }
                                            if (offset > 0 || page > 0) {
                                                state.hasProgressToPersist = true
                                            }
                                        }
                                    },
                                    onWordSelected = state::handleWordSelected,
                                    isFootnotePopupEnabled = state.isFootnotePopupEnabled,
                                    isImageZoomEnabled = state.isImageZoomEnabled,
                                    tapZoneScheme = state.tapZoneScheme,
                                    onNoteClicked = state::handleNoteClicked,
                                    onFootnoteClicked = state::handleFootnoteClicked,
                                    onImageClicked = { src, alt ->
                                        if (state.isImageZoomEnabled && src.isNotBlank()) {
                                            state.zoomedImageState = ReaderImageZoomState(src = src, alt = alt)
                                        }
                                    },
                                    onHighlightNoteClicked = { hitNoteId ->
                                        val matched = bookNotes.firstOrNull { it.id == hitNoteId }
                                        if (matched != null) {
                                            NoteActionDialogs.showEditNoteDialog(
                                                context = context,
                                                scope = state.coroutineScope,
                                                note = matched
                                            )
                                        }
                                    },
                                    onNextPage = {
                                        if (SettingsManager.isHapticFeedbackEnabled(context)) state.triggerVibration(false)
                                    },
                                    onPreviousPage = {
                                        if (SettingsManager.isHapticFeedbackEnabled(context)) state.triggerVibration(false)
                                    },
                                    onWebViewCreated = { webView ->
                                        state.webViewRef = webView
                                    },
                                    onWebViewReleased = { webView ->
                                        if (state.webViewRef === webView) {
                                            state.webViewRef = null
                                        }
                                    },
                                    onTopLeftTap = state::toggleDayNightFromCornerTap,
                                    onTopRightTap = {
                                        state.toggleBookmarkAtCurrentOffset(bookmarks = bookmarks, showIndicator = true)
                                    },
                                    onToggleBars = state::toggleBarsFromWebView,
                                    onVerticalScroll = { startX, dragAmount ->
                                        state.handleVerticalScroll(maxWidthPx, startX, dragAmount)
                                    }
                                )
                            }
                        }
                        }
                    }

                    if (state.isAmberEnabled && state.currentWarmth > 0) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0xFFFF8C2B).copy(alpha = (state.currentWarmth / 100f) * 0.30f))
                        )
                    }

                    if (state.isExtraDimEnabled && state.extraDimIntensity > 0) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = (state.extraDimIntensity / 100f) * 0.6f))
                        )
                    }

                    ReaderGestureIndicatorOverlay(
                        gestureIndicatorText = state.gestureIndicatorText,
                        gestureIndicatorIcon = state.gestureIndicatorIcon
                    )
                }
            }

            val isOnLastPage = state.totalWebViewPages > 1 && state.currentWebViewPage >= state.totalWebViewPages - 1
            ReaderNextSeriesCard(
                nextBook = state.nextSeriesBook,
                visible = isOnLastPage && !state.isNextSeriesCardDismissed && !state.isSearchMode,
                isHideBars = state.isHideBars,
                isTtsActive = ttsState.isActive,
                nextSeriesPositionText = state.nextSeriesPositionText,
                onDismiss = { state.isNextSeriesCardDismissed = true },
                onOpenNextBook = state::openNextSeriesBook
            )

            ReaderStatusBarOverlay(
                visible = state.isStatusBarEnabled && !state.isSearchMode && state.isHideBars,
                isNightNow = state.themeType == ThemeType.NIGHT,
                isStatusBarShowTimeLeft = state.isStatusBarShowTimeLeft,
                remainingTimeLabel = remainingTimeLabel,
                currentWebViewPage = state.currentWebViewPage,
                totalWebViewPages = state.totalWebViewPages
            )

            ReaderFootnotePopupOverlay(
                footnotePopup = state.activeFootnotePopup,
                onDismiss = { state.activeFootnotePopup = null }
            )

            ReaderTopBar(
                visible = !state.isHideBars && !state.isSearchMode,
                bookTitle = bookTitle,
                authorAndChapter = authorAndChapter,
                isBookmarked = bookmarks.any { abs(it.charOffset - state.savedTextOffset) < 50 },
                isTtsActive = ttsState.isActive,
                isDistractionFreeMode = state.isDistractionFreeMode,
                onBackClick = onBackClick,
                onSearchClick = state::openSearch,
                onToggleBookmarkClick = {
                    state.toggleBookmarkAtCurrentOffset(bookmarks = bookmarks, showIndicator = false)
                },
                onTocClick = { state.showTocSheet = true },
                onBookmarksListClick = state::openBookmarksSheet,
                onTtsToggleClick = {
                    if (ttsState.isActive) {
                        state.ttsManager.stopAndClose()
                    } else {
                        state.ttsManager.startOrResumeFromOffset(state.savedTextOffset)
                    }
                },
                onDistractionFreeToggleClick = state::toggleDistractionFreeMode,
                onCycleThemeClick = state::cycleQuickThemeFromTopBar,
                onSettingsClick = state::openSettingsSheet
            )

            ReaderBottomBar(
                visible = !state.isHideBars && !state.isSearchMode,
                mainTextLength = mainText.length,
                savedTextOffset = state.savedTextOffset,
                currentWebViewPage = state.currentWebViewPage,
                totalWebViewPages = state.totalWebViewPages,
                chapters = state.chapters,
                currentChapter = currentChapter,
                bookmarks = bookmarks,
                jumpBackPoint = state.jumpBackPoint,
                isStatusBarShowTimeLeft = state.isStatusBarShowTimeLeft,
                remainingTimeLabel = remainingTimeLabel,
                onJumpBackClick = state::jumpBackToPoint,
                onDismissJumpBack = { state.jumpBackPoint = null },
                onLongPressSearch = state::openSearch,
                onOpenJumpToPage = { state.showJumpToPageDialog = true },
                onJumpToOffset = state::jumpToOffset
            )

            ReaderTtsMiniPlayerBar(
                visible = ttsState.isActive && !state.isSearchMode,
                isHideBars = state.isHideBars,
                isStatusBarEnabled = state.isStatusBarEnabled,
                ttsState = ttsState,
                ttsManager = state.ttsManager,
                mainTextLength = mainText.length,
                savedTextOffset = state.savedTextOffset,
                chapters = state.chapters,
                isSleepTimerEnabled = state.isSleepTimerEnabled,
                sleepTimerDuration = state.sleepTimerDuration,
                sleepTimerRemaining = state.sleepTimerRemaining,
                isTtsFadeOutEnabled = state.isTtsFadeOutEnabled,
                onResetSleepTimer = { state.sleepTimerResetNonce++ },
                onShowGestureIndicator = state::showGestureIndicator
            )

            ReaderAutoScrollBar(
                visible = state.isAutoScrollEnabled && !state.isSearchMode && !ttsState.isActive,
                isHideBars = state.isHideBars,
                isStatusBarEnabled = state.isStatusBarEnabled,
                isAutoScrollPaused = state.isAutoScrollPaused,
                autoScrollProgress = state.autoScrollProgress,
                autoScrollSecondsPerPage = state.autoScrollSecondsPerPage,
                onTogglePause = {
                    if (state.isAutoScrollPaused && state.totalWebViewPages > 1 && state.currentWebViewPage >= state.totalWebViewPages - 1) {
                        state.autoScrollProgress = 0f
                    }
                    state.isAutoScrollPaused = !state.isAutoScrollPaused
                },
                onDecreaseSpeed = {
                    val next = (state.autoScrollSecondsPerPage - 2).coerceIn(5, 90)
                    SettingsManager.setAutoScrollSecondsPerPage(context, next)
                },
                onIncreaseSpeed = {
                    val next = (state.autoScrollSecondsPerPage + 2).coerceIn(5, 90)
                    SettingsManager.setAutoScrollSecondsPerPage(context, next)
                },
                onClose = {
                    state.isAutoScrollPaused = false
                    state.autoScrollProgress = 0f
                    SettingsManager.setAutoScrollEnabled(context, false)
                }
            )

            ReaderSearchOverlay(
                visible = state.isSearchMode,
                searchQuery = state.searchQuery,
                searchResults = state.searchResults,
                currentSearchIndex = state.currentSearchIndex,
                isSearching = state.isSearching,
                showSearchResultsList = state.showSearchResultsList,
                mainTextLength = mainText.length,
                chapters = state.chapters,
                onQueryChange = { state.searchQuery = it },
                onClearSearch = state::clearSearch,
                onCloseSearch = state::closeSearch,
                onToggleResultsList = { state.showSearchResultsList = !state.showSearchResultsList },
                onJumpToMatch = { idx -> state.jumpToSearchMatchAt(idx) }
            )
        }

        ReaderTocBottomSheet(
            visible = state.showTocSheet,
            sheetState = sheetState,
            chapters = state.chapters,
            currentChapter = currentChapter,
            onDismiss = { state.showTocSheet = false },
            onChapterSelected = { chapter ->
                state.recordJumpOriginIfSignificant(chapter.startOffset)
                state.pendingTargetOffset = chapter.startOffset
                state.showTocSheet = false
                state.isHideBars = true
            }
        )

        ReaderJumpToPageDialog(
            visible = state.showJumpToPageDialog,
            mainTextLength = mainText.length,
            savedTextOffset = state.savedTextOffset,
            currentWebViewPage = state.currentWebViewPage,
            totalWebViewPages = state.totalWebViewPages,
            chapters = state.chapters,
            onDismiss = { state.showJumpToPageDialog = false },
            onJumpToPage = state::jumpToPage,
            onJumpToOffset = state::jumpToOffset
        )

        ReaderImageZoomOverlayContainer(
            zoomedImageState = state.zoomedImageState,
            onDismiss = { state.zoomedImageState = null }
        )
    }
}