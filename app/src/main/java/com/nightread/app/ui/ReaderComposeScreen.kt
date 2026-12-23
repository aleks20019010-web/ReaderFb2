package com.nightread.app.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import com.nightread.app.R
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.nightread.app.data.BookMediaHelper
import com.nightread.app.data.BookmarkDatabase
import com.nightread.app.data.BookmarkEntity
import com.nightread.app.data.BookmarkRepository
import com.nightread.app.data.NoteColorHelper
import com.nightread.app.data.NoteManager
import com.nightread.app.data.ReaderTtsManager
import com.nightread.app.data.ReadingTimeEstimator
import com.nightread.app.data.SettingsManager
import com.nightread.app.ui.customlayout.ReaderChapter
import com.nightread.app.ui.customlayout.ReaderChapterExtractor
import com.nightread.app.ui.customlayout.ReaderSearchEngine
import com.nightread.app.ui.customlayout.ReaderSearchResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

private val readerPersistenceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

enum class ThemeType(val displayName: String) {
    DAY("День"),
    NIGHT("Ночь"),
    SEPIA("Сепия"),
    SEPIA_CONTRAST("Сепия контраст"),
    HIGH_CONTRAST("Высокая контрастность")
}

private data class ReaderFootnotePopupState(
    val label: String,
    val href: String,
    val body: String
)

private data class ReaderImageZoomState(
    val src: String,
    val alt: String
)

private data class ReaderJumpBackPoint(
    val offset: Int,
    val page: Int,
    val label: String
)

@Composable
fun Volumetric3DIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconRes: Int? = null,
    vectorIcon: ImageVector? = null,
    contentDescription: String? = null,
    buttonSize: Dp = 38.dp,
    iconSize: Dp = 22.dp,
    bgGradient: List<Color>? = null,
    badgeColor: Color = Color(0x26FFFFFF),
    borderColor: Color = Color(0x4DFFFFFF),
    tint: Color = Color.Unspecified
) {
    val finalTint = if (tint == Color.Unspecified) Color.White else tint

    Surface(
        onClick = onClick,
        modifier = modifier
            .size(buttonSize)
            .graphicsLayer {
                clip = true
            },
        shape = CircleShape,
        color = badgeColor,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = 4.dp
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (bgGradient != null) {
                        Modifier.background(Brush.verticalGradient(bgGradient))
                    } else {
                        Modifier.background(
                            Brush.verticalGradient(
                                listOf(
                                    Color(0x38FFFFFF),
                                    Color(0x12FFFFFF)
                                )
                            )
                        )
                    }
                )
        ) {
            if (vectorIcon != null) {
                Icon(
                    imageVector = vectorIcon,
                    contentDescription = contentDescription,
                    tint = finalTint,
                    modifier = Modifier.size(iconSize)
                )
            } else if (iconRes != null) {
                Icon(
                    painter = painterResource(id = iconRes),
                    contentDescription = contentDescription,
                    tint = finalTint,
                    modifier = Modifier.size(iconSize)
                )
            }
        }
    }
}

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
    val view = LocalView.current
    val window = (context as? Activity)?.window
    val layoutDirection = LocalLayoutDirection.current
    val clipboardManager = LocalClipboardManager.current

    var settingsVersion by remember { mutableStateOf(0) }
    var ttsSettingsVersion by remember { mutableStateOf(0) }
    var autoScrollSettingsVersion by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        SettingsManager.settingsChanged.collect {
            settingsVersion++
        }
    }
    LaunchedEffect(Unit) {
        SettingsManager.ttsSettingsChanged.collect {
            ttsSettingsVersion++
        }
    }
    LaunchedEffect(Unit) {
        SettingsManager.autoScrollSettingsChanged.collect {
            autoScrollSettingsVersion++
        }
    }

    val fontSize = remember(settingsVersion, context) { SettingsManager.getFontSize(context) }
    val lineSpacing = remember(settingsVersion, context) { SettingsManager.getLineSpacing(context) }
    val letterSpacingEm = remember(settingsVersion, context) { SettingsManager.getLetterSpacing(context) }
    val wordSpacingEm = remember(settingsVersion, context) { SettingsManager.getWordSpacing(context) }
    val fontFamilyStr = remember(settingsVersion, context) { SettingsManager.getFontFamily(context) }
    val fontWeightInt = remember(settingsVersion, context) { SettingsManager.getFontWeightAsInt(context) }
    val readingThemeStr = remember(settingsVersion, context) { SettingsManager.getReadingTheme(context) }
    val isAutoThemeEnabled = remember(settingsVersion, context) { SettingsManager.isReaderAutoThemeEnabled(context) }
    var isAmberEnabled by remember { mutableStateOf(SettingsManager.isAmberFilterEnabled(context)) }
    val isExtraDimEnabled = remember(settingsVersion, context) { SettingsManager.isExtraDimEnabled(context) }
    val extraDimIntensity = remember(settingsVersion, context) { SettingsManager.getExtraDimIntensity(context) }
    val isSilentModeEnabled = remember(settingsVersion, context) { SettingsManager.isSilentModeEnabled(context) }
    val isStatusBarEnabled = remember(settingsVersion, context) { SettingsManager.isStatusBarEnabled(context) }
    val isStatusBarShowTimeLeft = remember(settingsVersion, context) { SettingsManager.isStatusBarShowTimeLeftEnabled(context) }
    val isFootnotePopupEnabled = remember(settingsVersion, context) { SettingsManager.isFootnotePopupEnabled(context) }
    val isImageZoomEnabled = remember(settingsVersion, context) { SettingsManager.isImageZoomEnabled(context) }
    val tapZoneScheme = remember(settingsVersion, context) { SettingsManager.getTapZoneScheme(context) }
    var readingCharsPerMinute by remember { mutableIntStateOf(SettingsManager.getReadingCharsPerMinute(context)) }
    LaunchedEffect(settingsVersion) {
        readingCharsPerMinute = SettingsManager.getReadingCharsPerMinute(context)
        isAmberEnabled = SettingsManager.isAmberFilterEnabled(context)
    }
    var activeFootnotePopup by remember { mutableStateOf<ReaderFootnotePopupState?>(null) }
    var zoomedImageState by remember { mutableStateOf<ReaderImageZoomState?>(null) }
    val isHyphenationEnabled = remember(settingsVersion, context) { SettingsManager.isHyphenationEnabled(context) }
    val textAlignment = remember(settingsVersion, context) { SettingsManager.getTextAlignment(context) }
    val sideMarginsDp = remember(settingsVersion, context) { SettingsManager.getSideMarginsDp(context) }
    val paragraphIndentDp = remember(settingsVersion, context) { SettingsManager.getParagraphIndent(context) }
    val isSleepTimerEnabled = remember(settingsVersion, context) { SettingsManager.isSleepTimerEnabled(context) }
    val sleepTimerDuration = remember(settingsVersion, context) { SettingsManager.getSleepTimerDuration(context) }
    val isShakeToExtendEnabled = remember(settingsVersion, context) { SettingsManager.isShakeToExtendEnabled(context) }
    val pageAnimation = remember(settingsVersion, context) { SettingsManager.getPageAnimation(context) }
    val isDistractionFreeSaved = remember(settingsVersion, context) { SettingsManager.isDistractionFreeEnabled(context) }
    val isTtsHighlightEnabled = remember(ttsSettingsVersion, context) { SettingsManager.isTtsHighlightEnabled(context) }
    val ttsHighlightColor = remember(ttsSettingsVersion, context) { SettingsManager.getTtsHighlightColor(context) }
    val isTtsFadeOutEnabled = remember(ttsSettingsVersion, context) { SettingsManager.isTtsSleepFadeOutEnabled(context) }
    val isAutoScrollEnabled = remember(autoScrollSettingsVersion, context) { SettingsManager.isAutoScrollEnabled(context) }
    val autoScrollSecondsPerPage = remember(autoScrollSettingsVersion, context) { SettingsManager.getAutoScrollSecondsPerPage(context) }
    var isAutoScrollPaused by remember { mutableStateOf(false) }
    var autoScrollProgress by remember { mutableFloatStateOf(0f) }
    var sleepTimerRemaining by remember { mutableLongStateOf(0L) }

    LaunchedEffect(isAutoScrollEnabled) {
        if (isAutoScrollEnabled) {
            isAutoScrollPaused = false
            autoScrollProgress = 0f
        } else {
            autoScrollProgress = 0f
        }
    }

    var isDistractionFreeMode by remember { mutableStateOf(isDistractionFreeSaved) }
    var isHideBars by remember { mutableStateOf(isDistractionFreeSaved) }
    var lastInteractionTime by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(isDistractionFreeSaved) {
        if (isDistractionFreeMode != isDistractionFreeSaved) {
            isDistractionFreeMode = isDistractionFreeSaved
            if (isDistractionFreeSaved) {
                isHideBars = true
            }
        }
    }

    val bookmarkDb = remember(context) { BookmarkDatabase.getDatabase(context) }
    val bookmarkRepo = remember(bookmarkDb) { BookmarkRepository(bookmarkDb.bookmarkDao()) }
    val bookmarks by bookmarkRepo.getBookmarksForBook(sha1).collectAsState(initial = emptyList())

    val searchEngine = remember(mainText) { ReaderSearchEngine(mainText) }
    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<ReaderSearchResult>>(emptyList()) }
    var currentSearchIndex by remember { mutableIntStateOf(-1) }
    var isSearchMode by remember { mutableStateOf(false) }
    var isSearching by remember { mutableStateOf(false) }
    var showSearchResultsList by remember { mutableStateOf(true) }
    var searchOriginPoint by remember { mutableStateOf<ReaderJumpBackPoint?>(null) }

    var pendingTargetOffset by remember { mutableStateOf<Int?>(null) }
    var savedTextOffset by remember { mutableIntStateOf(0) }
    var showTocSheet by remember { mutableStateOf(false) }
    var jumpBackPoint by remember(sha1) { mutableStateOf<ReaderJumpBackPoint?>(null) }
    var showJumpToPageDialog by remember { mutableStateOf(false) }

    var gestureIndicatorText by remember { mutableStateOf<String?>(null) }
    var gestureIndicatorIcon by remember { mutableStateOf<ImageVector?>(null) }
    var showGestureIndicatorTime by remember { mutableLongStateOf(0L) }

    LaunchedEffect(showGestureIndicatorTime) {
        if (showGestureIndicatorTime > 0L) {
            delay(1500L)
            gestureIndicatorText = null
        }
    }

    val ttsManager = remember(context) {
        ReaderTtsManager(
            context = context,
            onOffsetChanged = { newOffset ->
                if (newOffset >= 0) {
                    savedTextOffset = newOffset
                    (context as? BookReaderActivity)?.currentCharOffset = newOffset
                }
            },
            onChapterEndStopped = {
                gestureIndicatorText = "Озвучка остановлена в конце главы"
                gestureIndicatorIcon = Icons.Filled.Headphones
                showGestureIndicatorTime = System.currentTimeMillis()
            }
        )
    }
    val ttsState by ttsManager.state.collectAsState()

    val noteManager = remember(context) { NoteManager(context) }
    val bookNotes by noteManager.getNotesForBook(sha1.ifEmpty { "default_book" }).collectAsState(initial = emptyList())
    val noteHighlightsJson = remember(bookNotes) {
        val arr = org.json.JSONArray()
        bookNotes.forEach { note ->
            val q = note.selectedText.trim()
            if (q.length >= 2) {
                val c = NoteColorHelper.normalizeColor(note.color)
                val r = android.graphics.Color.red(c)
                val g = android.graphics.Color.green(c)
                val b = android.graphics.Color.blue(c)
                arr.put(
                    org.json.JSONObject().apply {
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

    LaunchedEffect(mainText) {
        ttsManager.prepareBook(mainText)
    }

    LaunchedEffect(sha1, bookTitle, authorAndChapter) {
        ttsManager.setBookMetadata(sha1 = sha1, title = bookTitle, author = authorAndChapter)
    }

    LaunchedEffect(ttsSettingsVersion, ttsManager) {
        ttsManager.syncSettingsFromPrefs()
    }

    DisposableEffect(ttsManager) {
        onDispose {
            ttsManager.release()
        }
    }

    val fragmentActivity = context as? androidx.fragment.app.FragmentActivity
    LaunchedEffect(fragmentActivity) {
        if (fragmentActivity is BookReaderActivity) {
            fragmentActivity.navigationEvents.collect { offset ->
                pendingTargetOffset = offset
            }
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val coroutineScope = rememberCoroutineScope()

    val initialBrightness = remember(context) {
        val b = SettingsManager.getBrightness(context)
        if (b < 0) {
            (context as? Activity)?.let { BrightnessHelper.getBrightness(it) } ?: 0.5f
        } else b
    }
    var currentBrightness by remember { mutableFloatStateOf(initialBrightness) }

    val initialWarmth = remember(context) {
        SettingsManager.getAmberFilterIntensity(context)
    }
    var currentWarmth by remember { mutableIntStateOf(initialWarmth) }
    LaunchedEffect(settingsVersion) {
        currentWarmth = SettingsManager.getAmberFilterIntensity(context)
    }

    LaunchedEffect(currentBrightness) {
        (context as? Activity)?.let {
            BrightnessHelper.setBrightness(it, currentBrightness)
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val alpha by infiniteTransition.animateFloat(
        initialValue = 0.3f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "alpha"
    )

    val themeType = if (isAutoThemeEnabled) {
        if (com.nightread.app.data.ThemeHelper.isNightTime()) ThemeType.NIGHT else ThemeType.DAY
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

    val isFullScreenCleanMode = isHideBars || isDistractionFreeMode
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

    val (bgColor, textColor) = when (themeType) {
        ThemeType.DAY -> Color(0xFFFBF9F1) to Color(0xFF1C1C1C)
        ThemeType.NIGHT -> Color.Black to Color(0xFFE5E5E5)
        ThemeType.SEPIA -> Color(0xFFF4ECD8) to Color(0xFF3A3026)
        ThemeType.SEPIA_CONTRAST -> Color(0xFFE5D5B5) to Color(0xFF140E08)
        ThemeType.HIGH_CONTRAST -> Color(0xFFFFFFFF) to Color.Black
    }

    val font = when (fontFamilyStr) {
        "Default" -> FontFamily.Default
        "Merriweather", "Serif", "Georgia", "Times New Roman", "Lora", "EB Garamond", "Literata" -> FontFamily.Serif
        "Roboto", "SansSerif", "OpenDyslexic" -> FontFamily.SansSerif
        "Monospace" -> FontFamily.Monospace
        else -> FontFamily.Default
    }

    val mappedFontWeight = FontWeight(fontWeightInt.coerceIn(100, 900))

    var chapters by remember { mutableStateOf<List<ReaderChapter>>(emptyList()) }
    var isRestoringProgress by remember { mutableStateOf(true) }
    var isProgressLoaded by remember(sha1) { mutableStateOf(sha1.isEmpty()) }
    var currentWebViewPage by remember { mutableIntStateOf(0) }
    var totalWebViewPages by remember { mutableIntStateOf(1) }
    var nextSeriesBook by remember(sha1) { mutableStateOf<com.nightread.app.data.BookEntity?>(null) }
    var nextSeriesPositionText by remember(sha1) { mutableStateOf("") }
    var isNextSeriesCardDismissed by remember(sha1) { mutableStateOf(false) }

    LaunchedEffect(sha1) {
        if (sha1.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                try {
                    val dao = com.nightread.app.data.AppDatabase.getDatabase(context).bookDao()
                    val currentBook = dao.getBookBySha1(sha1)
                    val seriesName = currentBook?.series?.trim()
                    if (!seriesName.isNullOrEmpty()) {
                        val seriesBooks = dao.getBooksBySeriesSync(seriesName)
                        val idx = seriesBooks.indexOfFirst { it.sha1 == sha1 }
                        if (idx != -1 && idx + 1 < seriesBooks.size) {
                            nextSeriesBook = seriesBooks[idx + 1]
                            nextSeriesPositionText = "${idx + 2} из ${seriesBooks.size}"
                        } else {
                            nextSeriesBook = null
                            nextSeriesPositionText = ""
                        }
                    } else {
                        nextSeriesBook = null
                        nextSeriesPositionText = ""
                    }
                } catch (_: Exception) {
                    nextSeriesBook = null
                }
            }
        }
    }

    LaunchedEffect(settingsVersion) {
        if (settingsVersion > 0 && savedTextOffset > 0) {
            pendingTargetOffset = savedTextOffset
            isRestoringProgress = true
        }
    }

    var webViewRef by remember { mutableStateOf<android.webkit.WebView?>(null) }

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
        if (diffOffset > 800 || diffPage >= 3) {
            jumpBackPoint = ReaderJumpBackPoint(
                offset = savedTextOffset,
                page = currentWebViewPage,
                label = makeJumpBackLabel(savedTextOffset, currentWebViewPage)
            )
        }
    }

    fun jumpToSearchMatchAt(index: Int, results: List<ReaderSearchResult>) {
        val item = results.getOrNull(index) ?: return
        currentSearchIndex = index
        val wv = webViewRef
        val snippet = listOf(item.contextBefore, item.matchedText, item.contextAfter)
            .joinToString("")
            .trim()
        if (wv != null) {
            val qJson = org.json.JSONObject.quote(item.matchedText)
            val sJson = org.json.JSONObject.quote(snippet)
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

    LaunchedEffect(isSearchMode, searchQuery, mainText) {
        if (!isSearchMode) {
            isSearching = false
            webViewRef?.evaluateJavascript("window.clearSearchHighlight && window.clearSearchHighlight();", null)
            return@LaunchedEffect
        }
        val trimmed = searchQuery.trim()
        if (trimmed.isEmpty()) {
            searchResults = emptyList()
            currentSearchIndex = -1
            isSearching = false
            webViewRef?.evaluateJavascript("window.clearSearchHighlight && window.clearSearchHighlight();", null)
            return@LaunchedEffect
        }
        isSearching = true
        delay(180L)
        val results = searchEngine.search(trimmed)
        searchResults = results
        isSearching = false
        if (results.isNotEmpty()) {
            val currentOffset = savedTextOffset
            var nearestIndex = 0
            for (i in results.indices) {
                if (results[i].sourceStartOffset >= currentOffset) {
                    nearestIndex = i
                    break
                }
            }
            jumpToSearchMatchAt(nearestIndex, results)
        } else {
            currentSearchIndex = -1
            webViewRef?.evaluateJavascript("window.clearSearchHighlight && window.clearSearchHighlight();", null)
        }
    }

    val triggerReaderVibration: (Boolean) -> Unit = remember(context) {
        { isWakeUp ->
            try {
                val vibrator = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                    val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? android.os.VibratorManager
                    vm?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    context.getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator
                }
                if (vibrator != null && vibrator.hasVibrator()) {
                    if (isWakeUp) {
                        val timings = longArrayOf(0L, 400L, 150L, 400L, 150L, 500L)
                        val amplitudes = intArrayOf(0, 255, 0, 255, 0, 255)
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                            val attrs = android.os.VibrationAttributes.Builder()
                                .setUsage(android.os.VibrationAttributes.USAGE_ALARM)
                                .build()
                            vibrator.vibrate(android.os.VibrationEffect.createWaveform(timings, amplitudes, -1), attrs)
                        } else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                            val attrs = android.media.AudioAttributes.Builder()
                                .setUsage(android.media.AudioAttributes.USAGE_ALARM)
                                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build()
                            @Suppress("DEPRECATION")
                            vibrator.vibrate(android.os.VibrationEffect.createWaveform(timings, amplitudes, -1), attrs)
                        } else {
                            @Suppress("DEPRECATION")
                            vibrator.vibrate(timings, -1)
                        }
                    } else {
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                            val attrs = android.os.VibrationAttributes.Builder()
                                .setUsage(android.os.VibrationAttributes.USAGE_ALARM)
                                .build()
                            vibrator.vibrate(android.os.VibrationEffect.createOneShot(35L, 255), attrs)
                        } else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                            val attrs = android.media.AudioAttributes.Builder()
                                .setUsage(android.media.AudioAttributes.USAGE_ALARM)
                                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build()
                            @Suppress("DEPRECATION")
                            vibrator.vibrate(android.os.VibrationEffect.createOneShot(35L, 255), attrs)
                        } else {
                            @Suppress("DEPRECATION")
                            vibrator.vibrate(35L)
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    LaunchedEffect(isSilentModeEnabled, webViewRef) {
        try {
            view.isSoundEffectsEnabled = !isSilentModeEnabled
            webViewRef?.isSoundEffectsEnabled = !isSilentModeEnabled
        } catch (_: Exception) {
        }
    }

    LaunchedEffect(webViewRef, isProgressLoaded, ttsHighlightColor, readingThemeStr) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (!isProgressLoaded) return@LaunchedEffect
        val isDarkNow = SettingsManager.isNightTheme(readingThemeStr.lowercase())
        val (bgRgba, outlineRgba) = com.nightread.app.ui.customlayout.ReaderWebViewPaginator
            .resolveTtsHighlightColors(ttsHighlightColor, isDarkNow)
        val escapedBg = org.json.JSONObject.quote(bgRgba)
        val escapedOutline = org.json.JSONObject.quote(outlineRgba)
        wv.evaluateJavascript(
            "window.setTtsHighlightStyle && window.setTtsHighlightStyle($escapedBg, $escapedOutline);",
            null
        )
    }

    LaunchedEffect(
        webViewRef,
        isProgressLoaded,
        isTtsHighlightEnabled,
        ttsState.isActive,
        ttsState.currentSegmentIndex,
        ttsState.currentCharOffset,
        ttsState.currentSnippet
    ) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (!isProgressLoaded) return@LaunchedEffect
        if (ttsState.isActive && isTtsHighlightEnabled && ttsState.currentSnippet.isNotBlank()) {
            val escapedSnippet = org.json.JSONObject.quote(ttsState.currentSnippet)
            val targetOffset = ttsState.currentCharOffset
            wv.evaluateJavascript(
                "window.highlightTtsSegment ? window.highlightTtsSegment($escapedSnippet, $targetOffset) : false;"
            ) { result ->
                if (result == "false" || result == "null") {
                    pendingTargetOffset = targetOffset
                }
            }
        } else {
            wv.evaluateJavascript("window.clearTtsHighlight && window.clearTtsHighlight();", null)
        }
    }

    DisposableEffect(webViewRef) {
        onDispose {
            webViewRef?.evaluateJavascript("window.clearTtsHighlight && window.clearTtsHighlight();", null)
        }
    }

    LaunchedEffect(ttsState.isPlaying) {
        if (ttsState.isPlaying && isAutoScrollEnabled && !isAutoScrollPaused) {
            isAutoScrollPaused = true
        }
    }

    LaunchedEffect(
        isAutoScrollEnabled,
        isAutoScrollPaused,
        autoScrollSecondsPerPage,
        currentWebViewPage,
        totalWebViewPages,
        ttsState.isPlaying,
        ttsState.isActive,
        isSearchMode,
        isProgressLoaded
    ) {
        val shouldRun = isAutoScrollEnabled &&
            !isAutoScrollPaused &&
            !ttsState.isPlaying &&
            !ttsState.isActive &&
            !isSearchMode &&
            isProgressLoaded &&
            totalWebViewPages > 1

        if (!shouldRun) {
            if (isAutoScrollEnabled && totalWebViewPages > 1 && currentWebViewPage >= totalWebViewPages - 1) {
                autoScrollProgress = 1f
            } else if (!isAutoScrollEnabled) {
                autoScrollProgress = 0f
            }
            return@LaunchedEffect
        }

        if (currentWebViewPage >= totalWebViewPages - 1) {
            isAutoScrollPaused = true
            autoScrollProgress = 1f
            return@LaunchedEffect
        }

        autoScrollProgress = 0f
        val durationMs = (autoScrollSecondsPerPage.coerceIn(5, 90) * 1000L)
        val tickMs = 50L
        var elapsedMs = 0L
        while (elapsedMs < durationMs) {
            delay(tickMs)
            elapsedMs += tickMs
            autoScrollProgress = (elapsedMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        }
        autoScrollProgress = 0f
        webViewRef?.evaluateJavascript("if (window.nextPage) { window.nextPage(); }", null)
    }

    LaunchedEffect(isSilentModeEnabled, isAutoScrollEnabled, isAutoScrollPaused, currentWebViewPage, ttsState.isPlaying) {
        val act = context as? Activity
        val keepAwake = isSilentModeEnabled || (isAutoScrollEnabled && !isAutoScrollPaused)
        if (!keepAwake) {
            try {
                act?.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } catch (_: Exception) {}
            return@LaunchedEffect
        }
        try {
            act?.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } catch (_: Exception) {}
        if (!isSilentModeEnabled || ttsState.isPlaying) {
            return@LaunchedEffect
        }
        delay(2 * 60 * 1000L)
        triggerReaderVibration(true)
        while (true) {
            delay(60 * 1000L)
            triggerReaderVibration(true)
        }
    }

    LaunchedEffect(isSleepTimerEnabled, sleepTimerDuration) {
        if (isSleepTimerEnabled) {
            sleepTimerRemaining = sleepTimerDuration * 60 * 1000L
            while (sleepTimerRemaining > 0 && isSleepTimerEnabled) {
                delay(1000L)
                sleepTimerRemaining -= 1000L
            }
            if (isSleepTimerEnabled && sleepTimerRemaining <= 0) {
                ttsManager.setSleepFadeVolume(1.0f)
                ttsManager.stopAndClose()
                onBackClick()
            }
        } else {
            sleepTimerRemaining = 0L
            ttsManager.setSleepFadeVolume(1.0f)
        }
    }

    LaunchedEffect(isSleepTimerEnabled, isTtsFadeOutEnabled, sleepTimerRemaining, sleepTimerDuration, ttsState.isPlaying) {
        if (!isSleepTimerEnabled || !isTtsFadeOutEnabled || !ttsState.isPlaying || sleepTimerRemaining <= 0L) {
            ttsManager.setSleepFadeVolume(1.0f)
            return@LaunchedEffect
        }
        val totalMs = (sleepTimerDuration.coerceAtLeast(1) * 60_000L)
        val fadeWindowMs = minOf(60_000L, (totalMs * 0.25f).toLong().coerceAtLeast(10_000L))
        if (sleepTimerRemaining <= fadeWindowMs) {
            val scale = (sleepTimerRemaining.toFloat() / fadeWindowMs.toFloat()).coerceIn(0.08f, 1.0f)
            ttsManager.setSleepFadeVolume(scale)
        } else {
            ttsManager.setSleepFadeVolume(1.0f)
        }
    }

    DisposableEffect(isSleepTimerEnabled, isShakeToExtendEnabled) {
        if (!isSleepTimerEnabled || !isShakeToExtendEnabled) {
            onDispose { }
        } else {
            val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? android.hardware.SensorManager
            val accelerometer = sensorManager?.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER)
            var lastShakeAt = 0L
            val shakeListener = object : android.hardware.SensorEventListener {
                override fun onSensorChanged(event: android.hardware.SensorEvent?) {
                    if (event == null || sleepTimerRemaining <= 0L) return
                    val gx = event.values[0] / android.hardware.SensorManager.GRAVITY_EARTH
                    val gy = event.values[1] / android.hardware.SensorManager.GRAVITY_EARTH
                    val gz = event.values[2] / android.hardware.SensorManager.GRAVITY_EARTH
                    val gForce = kotlin.math.sqrt(gx * gx + gy * gy + gz * gz)
                    val now = System.currentTimeMillis()
                    if (gForce > 2.35f && now - lastShakeAt > 3000L) {
                        lastShakeAt = now
                        sleepTimerRemaining += 10 * 60 * 1000L
                        triggerReaderVibration(false)
                        gestureIndicatorText = "Таймер продлён: +10 мин"
                        gestureIndicatorIcon = Icons.Filled.Timer
                        showGestureIndicatorTime = now
                    }
                }

                override fun onAccuracyChanged(sensor: android.hardware.Sensor?, accuracy: Int) {}
            }
            if (accelerometer != null) {
                sensorManager.registerListener(shakeListener, accelerometer, android.hardware.SensorManager.SENSOR_DELAY_UI)
            }
            onDispose {
                sensorManager?.unregisterListener(shakeListener)
            }
        }
    }

    val currentChapter = remember(savedTextOffset, chapters) {
        chapters.find { it.startOffset <= savedTextOffset && it.endOffset > savedTextOffset }
    }

    LaunchedEffect(chapters) {
        ttsManager.setChapterBoundaries(chapters.map { it.endOffset })
    }

    val remainingTimeEstimate = remember(mainText.length, savedTextOffset, currentChapter, readingCharsPerMinute) {
        if (mainText.isEmpty()) null
        else ReadingTimeEstimator.estimate(
            totalChars = mainText.length,
            currentOffset = savedTextOffset,
            chapterEndOffset = currentChapter?.endOffset,
            charsPerMinute = readingCharsPerMinute
        )
    }

    val remainingTimeLabel = remember(remainingTimeEstimate, chapters.size) {
        remainingTimeEstimate?.let {
            ReadingTimeEstimator.formatStatusBarLabel(it, hasMultipleChapters = chapters.size > 1)
        }.orEmpty()
    }

    var lastPacePage by remember(sha1) { mutableIntStateOf(-1) }
    var lastPaceTimestamp by remember(sha1) { mutableLongStateOf(0L) }
    LaunchedEffect(currentWebViewPage, isRestoringProgress, isProgressLoaded, ttsState.isPlaying) {
        if (!isProgressLoaded || isRestoringProgress || ttsState.isPlaying) {
            lastPacePage = currentWebViewPage
            lastPaceTimestamp = System.currentTimeMillis()
            return@LaunchedEffect
        }
        val now = System.currentTimeMillis()
        if (lastPacePage >= 0 && currentWebViewPage == lastPacePage + 1 && lastPaceTimestamp > 0L) {
            val elapsed = now - lastPaceTimestamp
            ReadingTimeEstimator.recordPageRead(
                context = context,
                elapsedMs = elapsed,
                totalChars = mainText.length,
                totalPages = totalWebViewPages
            )
            readingCharsPerMinute = SettingsManager.getReadingCharsPerMinute(context)
        }
        lastPacePage = currentWebViewPage
        lastPaceTimestamp = now
    }

    val database = remember { com.nightread.app.data.DatabaseProvider.getInstance(context) }
    val progressRepository = remember { com.nightread.app.data.RoomReadingProgressRepository(database.bookDao()) }

    LaunchedEffect(sha1, initialOffsetExtra) {
        if (initialOffsetExtra >= 0) {
            savedTextOffset = initialOffsetExtra
            pendingTargetOffset = initialOffsetExtra
            isRestoringProgress = initialOffsetExtra > 0
            isProgressLoaded = true
        } else if (sha1.isNotEmpty()) {
            val bookEntity = database.bookDao().getBookBySha1(sha1)
            val progress = progressRepository.getProgress(sha1)
            val readerPrefs = context.getSharedPreferences("reader_prefs", Context.MODE_PRIVATE)
            val spOffset = readerPrefs.getInt("book_char_offset_$sha1", 0)
            val spPage = readerPrefs.getInt("book_page_$sha1", 0)
            val spTimestamp = readerPrefs.getLong("book_last_timestamp_$sha1", 0L)
            val safeRecord = com.nightread.app.data.SafeProgressManager.getInstance(context).loadProgressRecord(sha1)

            val roomOffset = progress?.sourceOffset ?: 0
            val roomPage = bookEntity?.currentPageIndex ?: 0
            val roomTimestamp = progress?.updatedAt ?: 0L

            class ProgressCandidate(val offset: Int, val page: Int, val timestamp: Long)
            val candidates = listOf(
                ProgressCandidate(roomOffset, roomPage, roomTimestamp),
                ProgressCandidate(spOffset, spPage, spTimestamp),
                ProgressCandidate(safeRecord.textOffset, safeRecord.pageIndex, safeRecord.timestamp)
            )
            val nonZeroTimed = candidates.filter { it.timestamp > 0L && (it.offset > 0 || it.page > 0) }
            val best = if (nonZeroTimed.isNotEmpty()) {
                nonZeroTimed.maxByOrNull { it.timestamp }!!
            } else {
                candidates.maxByOrNull { it.offset }!!
            }

            val restoredOffset = best.offset
            savedTextOffset = restoredOffset
            currentWebViewPage = if (best.offset > 0 || best.page > 0 || best.timestamp > 0L) {
                best.page.coerceAtLeast(0)
            } else {
                0
            }
            if (safeRecord.totalPages > 0) {
                totalWebViewPages = safeRecord.totalPages
            }

            if (restoredOffset > 0) {
                pendingTargetOffset = restoredOffset
            } else {
                isRestoringProgress = false
            }
            isProgressLoaded = true
            android.util.Log.d("ReadingProgress", "RESTORE bookId=$sha1 offset=$restoredOffset page=$currentWebViewPage/$totalWebViewPages ts=${best.timestamp}")
        }
    }

    LaunchedEffect(savedTextOffset, sha1, currentWebViewPage, totalWebViewPages, hasLoadError) {
        if (!isRestoringProgress && !hasLoadError && sha1.isNotEmpty() && savedTextOffset >= 0) {
            delay(400)

            val totalChars = if (mainText.isNotEmpty()) {
                mainText.length
            } else {
                database.bookDao().getBookBySha1(sha1)?.totalCharacters ?: 0
            }
            val effectiveOffset = com.nightread.app.data.BookReadingStatus.computeEffectiveCharOffset(
                rawOffset = savedTextOffset,
                pageIndex = currentWebViewPage,
                totalPages = totalWebViewPages,
                totalChars = totalChars
            )
            // Не помечаем неначатую книгу как «Читаю», если пользователь только открыл 1-ю страницу и не перелистывал
            if (effectiveOffset <= 0 && currentWebViewPage <= 0) {
                return@LaunchedEffect
            }

            val now = System.currentTimeMillis()
            android.util.Log.d("ReadingProgress", "SAVE (debounce) bookId=$sha1 offset=$effectiveOffset (raw=$savedTextOffset) page=$currentWebViewPage/$totalWebViewPages totalChars=$totalChars")
            database.bookDao().updateProgressAndPage(
                sha1 = sha1,
                charOffset = effectiveOffset,
                pageIndex = currentWebViewPage,
                totalChars = totalChars,
                timestamp = now
            )
            com.nightread.app.data.SafeProgressManager.getInstance(context).saveProgressWithTimestamp(
                bookId = sha1,
                pageIndex = currentWebViewPage,
                totalPages = totalWebViewPages,
                textOffset = effectiveOffset,
                timestamp = now
            )
            context.getSharedPreferences("reader_prefs", Context.MODE_PRIVATE).edit()
                .putInt("book_page_$sha1", currentWebViewPage)
                .putInt("book_total_pages_$sha1", totalWebViewPages)
                .putInt("book_char_offset_$sha1", effectiveOffset)
                .putLong("book_last_timestamp_$sha1", now)
                .apply()
            com.nightread.app.data.SafeProgressManager.getInstance(context).saveLastOpenedBookId(sha1)
            SettingsManager.setLastReadBookSha1(context, sha1)
            com.nightread.app.data.SyncSettingsManager.recordLastReadBook(context, sha1)
        }
    }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val latestSavedOffset by rememberUpdatedState(savedTextOffset)
    val latestWebViewPage by rememberUpdatedState(currentWebViewPage)
    val latestTotalPages by rememberUpdatedState(totalWebViewPages)
    val latestMainTextLength by rememberUpdatedState(mainText.length)
    val latestHasLoadError by rememberUpdatedState(hasLoadError)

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
            if (sha1.isNotEmpty() && rawOffsetToSave >= 0) {
                val quickEffectiveOffset = com.nightread.app.data.BookReadingStatus.computeEffectiveCharOffset(
                    rawOffset = rawOffsetToSave,
                    pageIndex = pageToSave,
                    totalPages = totalToSave,
                    totalChars = textLengthSnapshot
                )
                if (quickEffectiveOffset <= 0 && pageToSave <= 0) {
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
                            val effectiveOffset = com.nightread.app.data.BookReadingStatus.computeEffectiveCharOffset(
                                rawOffset = rawOffsetToSave,
                                pageIndex = pageToSave,
                                totalPages = totalToSave,
                                totalChars = totalChars
                            )
                            if (effectiveOffset <= 0 && pageToSave <= 0) return@runCatching

                            database.bookDao().updateProgressAndPage(
                                sha1 = sha1,
                                charOffset = effectiveOffset,
                                pageIndex = pageToSave,
                                totalChars = totalChars,
                                timestamp = now
                            )
                            com.nightread.app.data.SafeProgressManager.getInstance(appContext).saveProgressWithTimestamp(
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
                                com.nightread.app.data.SafeProgressManager.getInstance(appContext).saveLastOpenedBookIdSync(sha1)
                                SettingsManager.setLastReadBookSha1(appContext, sha1)
                                com.nightread.app.data.SyncSettingsManager.recordLastReadBook(appContext, sha1)
                                com.nightread.app.util.LauncherShortcutHelper.refresh(appContext)
                            }
                            com.nightread.app.service.ProgressSyncWorker.scheduleProgressSync(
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

        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE || event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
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
    DisposableEffect(webViewRef) {
        activity?.onNextPage = {
            webViewRef?.evaluateJavascript("window.nextPage();", null)
            if (SettingsManager.isHapticFeedbackEnabled(context)) triggerReaderVibration(false)
        }
        activity?.onPrevPage = {
            webViewRef?.evaluateJavascript("window.prevPage();", null)
            if (SettingsManager.isHapticFeedbackEnabled(context)) triggerReaderVibration(false)
        }
        onDispose {
            activity?.onNextPage = null
            activity?.onPrevPage = null
        }
    }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    val cutoutInsets = WindowInsets.displayCutout.asPaddingValues()
    val safeDrawingInsets = WindowInsets.safeDrawing.asPaddingValues()

    Scaffold(
        containerColor = bgColor,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        modifier = Modifier
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) {
                    when (event.nativeKeyEvent.keyCode) {
                        android.view.KeyEvent.KEYCODE_VOLUME_DOWN -> {
                            webViewRef?.evaluateJavascript("window.nextPage();", null)
                            if (SettingsManager.isHapticFeedbackEnabled(context)) triggerReaderVibration(false)
                            true
                        }
                        android.view.KeyEvent.KEYCODE_VOLUME_UP -> {
                            webViewRef?.evaluateJavascript("window.prevPage();", null)
                            if (SettingsManager.isHapticFeedbackEnabled(context)) triggerReaderVibration(false)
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
                            color = textColor.copy(alpha = alpha),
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

                        LaunchedEffect(mainText, sha1, hasLoadError) {
                            if (mainText.isNotEmpty() && !hasLoadError) {
                                val cachedChapters = com.nightread.app.data.ReaderDocumentCache.getChapters(sha1)
                                if (cachedChapters != null) {
                                    chapters = cachedChapters
                                } else {
                                    val parsed = ReaderChapterExtractor.parseChapters(mainText)
                                    if (sha1.isNotEmpty()) {
                                        com.nightread.app.data.ReaderDocumentCache.putChapters(sha1, parsed)
                                    }
                                    chapters = parsed
                                }
                            } else {
                                chapters = emptyList()
                            }
                        }

                        if (!isProgressLoaded || maxWidthPx <= 0 || maxHeightPx <= 0) {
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
                            val cutoutTopDp = cutoutInsets.calculateTopPadding().value.toInt()
                            val safeTopDp = safeDrawingInsets.calculateTopPadding().value.toInt()
                            val effectiveTopInset = maxOf(cutoutTopDp, if (!isFullScreenCleanMode) safeTopDp else 0)
                            val topPaddingDpVal = if (effectiveTopInset > 0) effectiveTopInset + 8 else 24

                            val cutoutBottomDp = cutoutInsets.calculateBottomPadding().value.toInt()
                            val safeBottomDp = safeDrawingInsets.calculateBottomPadding().value.toInt()
                            val effectiveBottomInset = maxOf(cutoutBottomDp, if (!isFullScreenCleanMode) safeBottomDp else 0)
                            val bottomPaddingDpVal = effectiveBottomInset + (if (isStatusBarEnabled) 26 else 10)

                            val cutoutLeftDp = cutoutInsets.calculateLeftPadding(layoutDirection).value.toInt()
                            val cutoutRightDp = cutoutInsets.calculateRightPadding(layoutDirection).value.toInt()
                            val leftPaddingDpVal = maxOf(sideMarginsDp, cutoutLeftDp + 6)
                            val rightPaddingDpVal = maxOf(sideMarginsDp, cutoutRightDp + 6)

                            val currentTargetOffsetForHtml = savedTextOffset

                            val htmlContent = remember(
                                mainText,
                                widthDp,
                                heightDp,
                                topPaddingDpVal,
                                leftPaddingDpVal,
                                rightPaddingDpVal,
                                bottomPaddingDpVal,
                                fontFamilyStr,
                                fontSize,
                                mappedFontWeight.weight,
                                lineSpacing,
                                textColorHex,
                                bgColorHex,
                                pageAnimation,
                                isHyphenationEnabled,
                                textAlignment,
                                paragraphIndentDp,
                                letterSpacingEm,
                                wordSpacingEm
                            ) {
                                com.nightread.app.ui.customlayout.ReaderWebViewEngine.prepareHtmlForBook(
                                    context = context,
                                    bookId = sha1.ifEmpty { "default" },
                                    mainText = mainText,
                                    fontFamily = fontFamilyStr,
                                    fontSize = fontSize,
                                    fontWeight = mappedFontWeight.weight.toFloat(),
                                    lineHeight = lineSpacing,
                                    textColorHex = textColorHex,
                                    bgColorHex = bgColorHex,
                                    viewportWidth = widthDp,
                                    viewportHeight = heightDp,
                                    pageAnimation = pageAnimation,
                                    topPaddingDp = topPaddingDpVal,
                                    bottomPaddingDp = bottomPaddingDpVal,
                                    leftPaddingDp = leftPaddingDpVal,
                                    rightPaddingDp = rightPaddingDpVal,
                                    isHyphenationEnabled = isHyphenationEnabled,
                                    initialTargetOffset = currentTargetOffsetForHtml,
                                    textAlignment = textAlignment,
                                    paragraphIndentDp = paragraphIndentDp,
                                    letterSpacingEm = letterSpacingEm,
                                    wordSpacingEm = wordSpacingEm
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clipToBounds(),
                                contentAlignment = Alignment.TopStart
                            ) {
                                com.nightread.app.ui.customlayout.ReaderWebViewComponent(
                                    modifier = Modifier.fillMaxSize().testTag("reader_webview"),
                                    htmlContent = htmlContent,
                                    fontFamily = fontFamilyStr,
                                    fontSize = fontSize,
                                    fontWeight = mappedFontWeight.weight.toFloat(),
                                    lineHeight = lineSpacing,
                                    textColorHex = textColorHex,
                                    bgColorHex = bgColorHex,
                                    isHyphenationEnabled = isHyphenationEnabled,
                                    textAlignment = textAlignment,
                                    paragraphIndentDp = paragraphIndentDp,
                                    letterSpacingEm = letterSpacingEm,
                                    wordSpacingEm = wordSpacingEm,
                                    pageAnimation = pageAnimation,
                                    topPaddingDp = topPaddingDpVal,
                                    bottomPaddingDp = bottomPaddingDpVal,
                                    leftPaddingDp = leftPaddingDpVal,
                                    rightPaddingDp = rightPaddingDpVal,
                                    themeColor = textColor,
                                    bgColor = Color.Transparent,
                                    currentPage = currentWebViewPage,
                                    targetOffset = pendingTargetOffset,
                                    noteHighlightsJson = noteHighlightsJson,
                                    onTargetOffsetHandled = {
                                        pendingTargetOffset = null
                                        isRestoringProgress = false
                                    },
                                    onPositionChanged = { offset, page, total ->
                                        if (!hasLoadError) {
                                            if (page >= 0) currentWebViewPage = page
                                            if (total > 0) totalWebViewPages = total
                                            if (offset >= 0) {
                                                savedTextOffset = offset
                                                (context as? BookReaderActivity)?.currentCharOffset = offset
                                                isRestoringProgress = false
                                            }
                                        }
                                    },
                                    onWordSelected = { selectedText ->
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
                                    },
                                    isFootnotePopupEnabled = isFootnotePopupEnabled,
                                    isImageZoomEnabled = isImageZoomEnabled,
                                    tapZoneScheme = tapZoneScheme,
                                    onNoteClicked = { noteId ->
                                        if (isFootnotePopupEnabled) {
                                            val cleanId = noteId.trim().removePrefix("#").replace("'", "\\'")
                                            val wv = webViewRef
                                            if (wv != null && cleanId.isNotEmpty()) {
                                                val js = "(function(){ var el = document.getElementById('$cleanId') || document.querySelector('[name=\"$cleanId\"]'); return el ? (el.innerText || el.textContent || '') : ''; })()"
                                                wv.evaluateJavascript(js) { raw ->
                                                    val decoded = raw?.let {
                                                        try { org.json.JSONTokener(it).nextValue()?.toString() } catch (_: Exception) { null }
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
                                        }
                                    },
                                    onFootnoteClicked = { href, label ->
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
                                                        try { org.json.JSONTokener(it).nextValue()?.toString() } catch (_: Exception) { null }
                                                    }?.trim()
                                                    finishLookup(decoded)
                                                }
                                            } else {
                                                finishLookup(null)
                                            }
                                        }
                                    },
                                    onImageClicked = { src, alt ->
                                        if (isImageZoomEnabled && src.isNotBlank()) {
                                            zoomedImageState = ReaderImageZoomState(src = src, alt = alt)
                                        }
                                    },
                                    onHighlightNoteClicked = { hitNoteId ->
                                        val matched = bookNotes.firstOrNull { it.id == hitNoteId }
                                        if (matched != null) {
                                            NoteActionDialogs.showEditNoteDialog(
                                                context = context,
                                                scope = coroutineScope,
                                                note = matched
                                            )
                                        }
                                    },
                                    onNextPage = { if (SettingsManager.isHapticFeedbackEnabled(context)) triggerReaderVibration(false) },
                                    onPreviousPage = { if (SettingsManager.isHapticFeedbackEnabled(context)) triggerReaderVibration(false) },
                                    onWebViewCreated = { webView ->
                                        webViewRef = webView
                                    },
                                    onTopLeftTap = {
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
                                            settingsVersion++
                                            val labelName = when (savedDayTheme.lowercase()) {
                                                "light", "day" -> "День"
                                                "sepia_contrast", "sepia-contrast" -> "Сепия контраст"
                                                "sepia" -> "Сепия"
                                                else -> savedDayTheme
                                            }
                                            gestureIndicatorText = "Тема: $labelName"
                                        } else {
                                            prefs.edit().putString("user_preferred_day_theme", currentTheme).apply()
                                            SettingsManager.setReadingTheme(context, "amoled")
                                            settingsVersion++
                                            gestureIndicatorText = "Тема: Ночь"
                                        }
                                        gestureIndicatorIcon = Icons.Filled.WbSunny
                                        showGestureIndicatorTime = System.currentTimeMillis()
                                    },
                                    onTopRightTap = {
                                        val offsetNow = savedTextOffset
                                        val existing = bookmarks.any { kotlin.math.abs(it.charOffset - offsetNow) < 50 }
                                        coroutineScope.launch {
                                            if (existing) {
                                                val target = bookmarks.firstOrNull { kotlin.math.abs(it.charOffset - offsetNow) < 50 }
                                                if (target != null) {
                                                    bookmarkRepo.deleteBookmarkAtOffset(sha1, target.charOffset)
                                                }
                                            } else {
                                                bookmarkRepo.insertBookmark(
                                                    BookmarkEntity(
                                                        bookSha1 = sha1,
                                                        bookTitle = bookTitle,
                                                        charOffset = offsetNow,
                                                        pageIndex = currentWebViewPage,
                                                        snippet = "Стр. ${currentWebViewPage + 1}",
                                                        timestamp = System.currentTimeMillis()
                                                    )
                                                )
                                            }
                                        }
                                        if (SettingsManager.isHapticFeedbackEnabled(context)) triggerReaderVibration(false)
                                        gestureIndicatorText = if (existing) "Закладка удалена" else "Закладка добавлена"
                                        gestureIndicatorIcon = if (existing) Icons.Filled.BookmarkBorder else Icons.Filled.Bookmark
                                        showGestureIndicatorTime = System.currentTimeMillis()
                                    },
                                    onToggleBars = {
                                        val nextHidden = !(isHideBars || isDistractionFreeMode)
                                        isHideBars = nextHidden
                                        isDistractionFreeMode = nextHidden
                                        SettingsManager.setDistractionFreeEnabled(context, nextHidden)
                                        lastInteractionTime = System.currentTimeMillis()
                                    },
                                    onVerticalScroll = { startX, dragAmount ->
                                        if (abs(dragAmount) > 1.5f) {
                                            lastInteractionTime = System.currentTimeMillis()
                                            val screenWidth = maxWidthPx
                                            val act = context as? Activity
                                            if (startX < screenWidth / 2f) {
                                                currentBrightness = (currentBrightness - dragAmount / 600f).coerceIn(0.02f, 1f)
                                                if (act != null) {
                                                    BrightnessHelper.setBrightness(act, currentBrightness)
                                                }
                                                SettingsManager.setBrightness(context, currentBrightness)
                                                gestureIndicatorText = "Яркость: ${(currentBrightness * 100).toInt()}%"
                                                gestureIndicatorIcon = Icons.Filled.WbSunny
                                                showGestureIndicatorTime = System.currentTimeMillis()
                                            } else {
                                                currentWarmth = (currentWarmth - dragAmount / 5f).toInt().coerceIn(0, 100)
                                                val warmOn = currentWarmth > 0
                                                isAmberEnabled = warmOn
                                                SettingsManager.setAmberFilterIntensity(context, currentWarmth)
                                                SettingsManager.setAmberFilterEnabled(context, warmOn)
                                                gestureIndicatorText = "Теплота: $currentWarmth%"
                                                gestureIndicatorIcon = Icons.Filled.Thermostat
                                                showGestureIndicatorTime = System.currentTimeMillis()
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }

                    if (isAmberEnabled && currentWarmth > 0) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0xFFFF8C2B).copy(alpha = (currentWarmth / 100f) * 0.30f))
                        )
                    }

                    if (isExtraDimEnabled && extraDimIntensity > 0) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = (extraDimIntensity / 100f) * 0.6f))
                        )
                    }

                    AnimatedVisibility(
                        visible = gestureIndicatorText != null,
                        enter = fadeIn(animationSpec = tween(150)),
                        exit = fadeOut(animationSpec = tween(150)),
                        modifier = Modifier.align(Alignment.Center)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = Color(0xF2141B2D),
                            contentColor = Color(0xFFF3F4F6),
                            border = BorderStroke(1.dp, Color(0x55E5C07B)),
                            shadowElevation = 10.dp
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                gestureIndicatorIcon?.let { icon ->
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        tint = Color(0xFFE5C07B),
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                }
                                Text(
                                    text = gestureIndicatorText ?: "",
                                    color = Color.White,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }

            // Next book in series card on the last page
            val nextBook = nextSeriesBook
            val isOnLastPage = totalWebViewPages > 1 && currentWebViewPage >= totalWebViewPages - 1
            AnimatedVisibility(
                visible = nextBook != null && isOnLastPage && !isNextSeriesCardDismissed && !isSearchMode,
                enter = fadeIn() + slideInVertically(initialOffsetY = { it }),
                exit = fadeOut() + slideOutVertically(targetOffsetY = { it }),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(
                        horizontal = 16.dp,
                        vertical = when {
                            !isHideBars && ttsState.isActive -> 228.dp
                            !isHideBars -> 128.dp
                            ttsState.isActive -> 132.dp
                            else -> 20.dp
                        }
                    )
            ) {
                nextBook?.let { nb ->
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = Color(0xFF192236).copy(alpha = 0.95f),
                        border = BorderStroke(1.dp, Color(0xFF00BCD4).copy(alpha = 0.45f)),
                        shadowElevation = 12.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Следующая в серии" + if (nextSeriesPositionText.isNotEmpty()) " ($nextSeriesPositionText)" else "",
                                    color = Color(0xFF00BCD4),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                IconButton(
                                    onClick = { isNextSeriesCardDismissed = true },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = "Закрыть",
                                        tint = Color(0xFF94A3B8),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            Text(
                                text = nb.title.ifBlank { "Без названия" },
                                color = Color(0xFFF1F5F9),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!nb.series.isNullOrBlank()) {
                                Text(
                                    text = nb.series,
                                    color = Color(0xFF94A3B8),
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Button(
                                onClick = {
                                    (context as? BookReaderActivity)?.suppressLastBookRecord = true
                                    com.nightread.app.data.SafeProgressManager.getInstance(context).saveLastOpenedBookIdSync(nb.sha1)
                                    SettingsManager.setLastReadBookSha1(context, nb.sha1)
                                    com.nightread.app.data.SyncSettingsManager.recordLastReadBook(context, nb.sha1)
                                    val openNext = Intent(context, BookReaderActivity::class.java).apply {
                                        putExtra("BOOK_SHA1", nb.sha1)
                                    }
                                    context.startActivity(openNext)
                                    (context as? Activity)?.finish()
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00BCD4)),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth().height(46.dp)
                            ) {
                                Text(
                                    text = "Читать дальше →",
                                    color = Color(0xFF0A101F),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            // BottomStatusBarOverlay
            if (isStatusBarEnabled && !isSearchMode && isHideBars) {
                var timeText by remember { mutableStateOf("") }
                var batteryPct by remember { mutableIntStateOf(-1) }
                LaunchedEffect(Unit) {
                    val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                    val bm = context.getSystemService(Context.BATTERY_SERVICE) as? android.os.BatteryManager
                    while (true) {
                        timeText = fmt.format(java.util.Date())
                        batteryPct = bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
                        delay(30_000L)
                    }
                }
                val isNightNow = SettingsManager.isNightTheme(readingThemeStr.lowercase())
                val statusColor = if (isNightNow) Color(0xFFA8A49B).copy(alpha = 0.6f) else Color(0xFF3E3529).copy(alpha = 0.65f)
                val pct = if (totalWebViewPages > 1) ((currentWebViewPage + 1) * 100 / totalWebViewPages).coerceIn(0, 100) else 0
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 24.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (batteryPct in 0..100) "$timeText  •  $batteryPct%" else timeText,
                        color = statusColor,
                        fontSize = 11.sp,
                        maxLines = 1
                    )
                    if (isStatusBarShowTimeLeft && remainingTimeLabel.isNotEmpty()) {
                        Text(
                            text = remainingTimeLabel,
                            color = statusColor,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp)
                        )
                    }
                    Text(
                        text = if (totalWebViewPages > 1) "${currentWebViewPage + 1} / $totalWebViewPages  ($pct%)" else "$pct%",
                        color = statusColor,
                        fontSize = 11.sp,
                        maxLines = 1
                    )
                }
            }

            // Popup Footnote Scrim + Card
            AnimatedVisibility(
                visible = activeFootnotePopup != null,
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(140)),
                modifier = Modifier.fillMaxSize()
            ) {
                activeFootnotePopup?.let { popup ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.48f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { activeFootnotePopup = null }
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 28.dp),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = Color(0xFF141B2D).copy(alpha = 0.94f),
                            border = BorderStroke(1.dp, Color(0xFFE5C07B).copy(alpha = 0.45f)),
                            shadowElevation = 16.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {}
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .background(Color(0xFFE5C07B), CircleShape)
                                        )
                                        Text(
                                            text = if (popup.label.isNotBlank()) "Сноска ${popup.label}" else "Примечание",
                                            color = Color(0xFFE5C07B),
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        IconButton(
                                            onClick = {
                                                clipboardManager.setText(AnnotatedString(popup.body))
                                                CustomToast.show(context, "Текст сноски скопирован")
                                            },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.ContentCopy,
                                                contentDescription = "Копировать",
                                                tint = Color(0xFFE5C07B),
                                                modifier = Modifier.size(17.dp)
                                            )
                                        }
                                        IconButton(
                                            onClick = { activeFootnotePopup = null },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Close,
                                                contentDescription = "Закрыть",
                                                tint = Color(0xFF9BA1AE),
                                                modifier = Modifier.size(19.dp)
                                            )
                                        }
                                    }
                                }
                                HorizontalDivider(color = Color(0x33B0BEC5))
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 260.dp)
                                        .verticalScroll(rememberScrollState())
                                ) {
                                    Text(
                                        text = popup.body,
                                        color = Color(0xFFF4F5F7),
                                        fontSize = 15.sp,
                                        lineHeight = 22.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }

            val glassBgColor = Color(0xFF141B2D).copy(alpha = 0.90f)
            val glassBorder = BorderStroke(0.9.dp, Color(0x47B0BEC5))
            val panelTextColor = Color(0xFFF4F5F7)
            val accentGold = Color(0xFFE5C07B)

            // Top Panel
            AnimatedVisibility(
                visible = !isHideBars && !isSearchMode,
                enter = fadeIn(tween(180)) + slideInVertically(initialOffsetY = { -it / 2 }),
                exit = fadeOut(tween(150)) + slideOutVertically(targetOffsetY = { -it / 2 }),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    color = glassBgColor,
                    border = glassBorder,
                    shadowElevation = 12.dp
                ) {
                    val currentOffset = savedTextOffset
                    val isBookmarked = bookmarks.any { kotlin.math.abs(it.charOffset - currentOffset) < 50 }

                    Box(modifier = Modifier.fillMaxWidth()) {
                        AndroidView(
                            factory = { ctx -> LiquidWaveBackgroundView(ctx).apply { setAlpha(0.24f) } },
                            modifier = Modifier.matchParentSize()
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = onBackClick,
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.ArrowBack,
                                    contentDescription = "Назад",
                                    tint = panelTextColor,
                                    modifier = Modifier.size(22.dp)
                                )
                            }

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 6.dp)
                            ) {
                                Text(
                                    text = bookTitle,
                                    color = panelTextColor,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = authorAndChapter,
                                    color = panelTextColor.copy(alpha = 0.6f),
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(0.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = {
                                        searchOriginPoint = ReaderJumpBackPoint(
                                            offset = savedTextOffset,
                                            page = currentWebViewPage,
                                            label = makeJumpBackLabel(savedTextOffset, currentWebViewPage)
                                        )
                                        isSearchMode = true
                                    },
                                    modifier = Modifier.size(31.dp).testTag("btn_reader_search")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Search,
                                        contentDescription = "Поиск по книге",
                                        tint = panelTextColor.copy(alpha = 0.88f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        coroutineScope.launch {
                                            if (isBookmarked) {
                                                val target = bookmarks.firstOrNull { kotlin.math.abs(it.charOffset - currentOffset) < 50 }
                                                if (target != null) bookmarkRepo.deleteBookmarkAtOffset(sha1, target.charOffset)
                                            } else {
                                                bookmarkRepo.insertBookmark(
                                                    BookmarkEntity(
                                                        bookSha1 = sha1,
                                                        bookTitle = bookTitle,
                                                        charOffset = currentOffset,
                                                        pageIndex = currentWebViewPage,
                                                        snippet = "Стр. ${currentWebViewPage + 1}",
                                                        timestamp = System.currentTimeMillis()
                                                    )
                                                )
                                            }
                                        }
                                    },
                                    modifier = Modifier.size(31.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isBookmarked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                                        contentDescription = "Закладка",
                                        tint = if (isBookmarked) accentGold else panelTextColor.copy(alpha = 0.85f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                IconButton(
                                    onClick = { showTocSheet = true },
                                    modifier = Modifier.size(31.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.List,
                                        contentDescription = "Оглавление",
                                        tint = panelTextColor.copy(alpha = 0.85f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        fragmentActivity?.supportFragmentManager?.let { fm ->
                                            BookmarksListBottomSheet.newInstance(sha1).show(fm, "BookmarksList")
                                        }
                                    },
                                    modifier = Modifier.size(31.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Bookmarks,
                                        contentDescription = "Закладки и заметки",
                                        tint = panelTextColor.copy(alpha = 0.85f),
                                        modifier = Modifier.size(17.dp)
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        if (ttsState.isActive) {
                                            ttsManager.stopAndClose()
                                        } else {
                                            ttsManager.startOrResumeFromOffset(savedTextOffset)
                                        }
                                    },
                                    modifier = Modifier.size(31.dp).testTag("btn_tts_read_aloud")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Headphones,
                                        contentDescription = "Озвучить книгу",
                                        tint = if (ttsState.isActive) accentGold else panelTextColor.copy(alpha = 0.85f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        val newMode = !(isHideBars || isDistractionFreeMode)
                                        isDistractionFreeMode = newMode
                                        isHideBars = newMode
                                        SettingsManager.setDistractionFreeEnabled(context, newMode)
                                    },
                                    modifier = Modifier.size(31.dp).testTag("btn_distraction_free")
                                ) {
                                    Icon(
                                        imageVector = if (isDistractionFreeMode) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                                        contentDescription = "Полноэкранный режим",
                                        tint = if (isDistractionFreeMode) accentGold else panelTextColor.copy(alpha = 0.85f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        val themes = listOf("light", "sepia", "dark", "amoled")
                                        val currentIdx = themes.indexOf(readingThemeStr).coerceAtLeast(0)
                                        val nextTheme = themes[(currentIdx + 1) % themes.size]
                                        SettingsManager.setReadingTheme(context, nextTheme)
                                    },
                                    modifier = Modifier.size(31.dp)
                                ) {
                                    Icon(
                                        painter = painterResource(id = R.drawable.ic_theme),
                                        contentDescription = "Быстрое переключение темы",
                                        tint = accentGold,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        fragmentActivity?.supportFragmentManager?.let { fm ->
                                            SettingsBottomSheet().show(fm, "SettingsBottomSheet")
                                        }
                                    },
                                    modifier = Modifier.size(31.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Settings,
                                        contentDescription = "Настройки",
                                        tint = panelTextColor.copy(alpha = 0.85f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Bottom Panel
            AnimatedVisibility(
                visible = !isHideBars && !isSearchMode,
                enter = fadeIn(tween(180)) + slideInVertically(initialOffsetY = { it / 2 }),
                exit = fadeOut(tween(150)) + slideOutVertically(targetOffsetY = { it / 2 }),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                var isDraggingSlider by remember { mutableStateOf(false) }
                var sliderPageValue by remember { mutableFloatStateOf(0f) }

                val totalChars = mainText.length.coerceAtLeast(1)
                val currentPercent = if (totalWebViewPages > 1) {
                    ((currentWebViewPage + 1).toFloat() / totalWebViewPages * 100f).coerceIn(0f, 100f)
                } else {
                    (savedTextOffset.toFloat() / totalChars * 100f).coerceIn(0f, 100f)
                }
                val currentSliderVal = if (isDraggingSlider) sliderPageValue else currentPercent
                val draggedOffset = ((sliderPageValue / 100f) * totalChars).toInt().coerceIn(0, totalChars)
                val draggedChapterTitle = remember(isDraggingSlider, draggedOffset, chapters) {
                    if (!isDraggingSlider) ""
                    else chapters
                        .lastOrNull { it.startOffset <= draggedOffset }
                        ?.title
                        ?.trim()
                        .orEmpty()
                }

                val draggedTargetPage = remember(sliderPageValue, totalWebViewPages) {
                    if (totalWebViewPages > 1) {
                        ((sliderPageValue / 100f) * totalWebViewPages).toInt().coerceIn(1, totalWebViewPages)
                    } else 1
                }
                val currentChapterIdx = remember(currentChapter, chapters) {
                    if (currentChapter == null) -1 else chapters.indexOf(currentChapter)
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    AnimatedVisibility(
                        visible = isDraggingSlider,
                        enter = fadeIn(tween(120)),
                        exit = fadeOut(tween(120))
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = glassBgColor,
                            border = BorderStroke(0.8.dp, accentGold.copy(alpha = 0.45f)),
                            shadowElevation = 8.dp,
                            modifier = Modifier.padding(bottom = 8.dp, start = 12.dp, end = 12.dp)
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                            ) {
                                Text(
                                    text = if (totalWebViewPages > 1) {
                                        "Стр. $draggedTargetPage из $totalWebViewPages • ${String.format(java.util.Locale.US, "%.1f%%", sliderPageValue)}"
                                    } else {
                                        String.format(java.util.Locale.US, "%.1f%%", sliderPageValue)
                                    },
                                    color = panelTextColor,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                                if (draggedChapterTitle.isNotEmpty()) {
                                    Text(
                                        text = draggedChapterTitle,
                                        color = accentGold,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = !isDraggingSlider && jumpBackPoint != null,
                        enter = fadeIn(tween(140)),
                        exit = fadeOut(tween(140))
                    ) {
                        jumpBackPoint?.let { backPoint ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = glassBgColor,
                                border = BorderStroke(0.8.dp, accentGold.copy(alpha = 0.55f)),
                                shadowElevation = 8.dp,
                                modifier = Modifier.padding(bottom = 8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)
                                ) {
                                    Text(
                                        text = "↩ Вернуться к ${backPoint.label}",
                                        color = accentGold,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier
                                            .clickable {
                                                val targetOff = backPoint.offset
                                                jumpBackPoint = null
                                                if (targetOff <= 0 && totalWebViewPages > 1) {
                                                    webViewRef?.evaluateJavascript("window.scrollToPage && window.scrollToPage(0);", null)
                                                } else {
                                                    pendingTargetOffset = targetOff
                                                }
                                            }
                                            .padding(vertical = 2.dp, horizontal = 4.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    IconButton(
                                        onClick = { jumpBackPoint = null },
                                        modifier = Modifier.size(22.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Close,
                                            contentDescription = "Скрыть",
                                            tint = panelTextColor.copy(alpha = 0.65f),
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(24.dp),
                        color = glassBgColor,
                        border = glassBorder,
                        shadowElevation = 12.dp
                    ) {
                        Box(modifier = Modifier.fillMaxWidth()) {
                            AndroidView(
                                factory = { ctx -> LiquidWaveBackgroundView(ctx).apply { setAlpha(0.24f) } },
                                modifier = Modifier.matchParentSize()
                            )
                            Column(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        onClick = { showJumpToPageDialog = true },
                                        shape = RoundedCornerShape(8.dp),
                                        color = panelTextColor.copy(alpha = 0.08f),
                                        border = BorderStroke(0.5.dp, panelTextColor.copy(alpha = 0.14f))
                                    ) {
                                        Text(
                                            text = if (totalWebViewPages > 1) "Стр. ${currentWebViewPage + 1} из $totalWebViewPages" else "Переход",
                                            color = panelTextColor.copy(alpha = 0.94f),
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                    if (isStatusBarShowTimeLeft && remainingTimeLabel.isNotEmpty()) {
                                        Text(
                                            text = remainingTimeLabel,
                                            color = accentGold.copy(alpha = 0.88f),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            textAlign = TextAlign.Center,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .weight(1f, fill = false)
                                                .padding(horizontal = 6.dp)
                                        )
                                    }
                                    Surface(
                                        onClick = { showJumpToPageDialog = true },
                                        shape = RoundedCornerShape(8.dp),
                                        color = accentGold.copy(alpha = 0.14f),
                                        border = BorderStroke(0.5.dp, accentGold.copy(alpha = 0.32f))
                                    ) {
                                        Text(
                                            text = String.format(java.util.Locale.US, "%.1f%%", currentSliderVal),
                                            color = accentGold,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    if (chapters.size > 1) {
                                        val canGoPrevChapter = currentChapterIdx > 0 ||
                                            (currentChapterIdx == 0 && savedTextOffset > chapters[0].startOffset + 400)
                                        IconButton(
                                            onClick = {
                                                val targetIdx = if (currentChapterIdx > 0 && savedTextOffset <= chapters[currentChapterIdx].startOffset + 400) {
                                                    currentChapterIdx - 1
                                                } else if (currentChapterIdx >= 0) {
                                                    currentChapterIdx
                                                } else {
                                                    chapters.indexOfLast { it.startOffset < savedTextOffset }.coerceAtLeast(0)
                                                }
                                                val targetOff = chapters[targetIdx].startOffset
                                                recordJumpOriginIfSignificant(targetOff)
                                                pendingTargetOffset = targetOff
                                            },
                                            enabled = canGoPrevChapter,
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.ChevronLeft,
                                                contentDescription = "Предыдущая глава",
                                                tint = if (canGoPrevChapter) accentGold else panelTextColor.copy(alpha = 0.28f),
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                    Slider(
                                        value = currentSliderVal.coerceIn(0f, 100f),
                                        onValueChange = { newValue ->
                                            isDraggingSlider = true
                                            sliderPageValue = newValue
                                        },
                                        onValueChangeFinished = {
                                            val targetOffset = ((sliderPageValue / 100f) * totalChars).toInt().coerceIn(0, totalChars)
                                            recordJumpOriginIfSignificant(targetOffset)
                                            if (sliderPageValue <= 0.1f && totalWebViewPages > 1) {
                                                webViewRef?.evaluateJavascript("window.scrollToPage && window.scrollToPage(0);", null)
                                            } else {
                                                pendingTargetOffset = targetOffset
                                            }
                                            isDraggingSlider = false
                                        },
                                        valueRange = 0f..100f,
                                        colors = SliderDefaults.colors(
                                            thumbColor = accentGold,
                                            activeTrackColor = accentGold,
                                            inactiveTrackColor = Color.White.copy(alpha = 0.16f)
                                        ),
                                        thumb = {
                                            Box(
                                                modifier = Modifier
                                                    .size(13.dp)
                                                    .background(accentGold, CircleShape)
                                                    .border(1.5.dp, Color(0xFF12141A), CircleShape)
                                            )
                                        },
                                        track = { sliderState ->
                                            val fraction = ((sliderState.value - sliderState.valueRange.start) /
                                                (sliderState.valueRange.endInclusive - sliderState.valueRange.start).coerceAtLeast(0.001f))
                                                .coerceIn(0f, 1f)
                                            val chapterMarks = chapters
                                            Canvas(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(12.dp)
                                            ) {
                                                val centerY = size.height / 2f
                                                val trackH = 3.dp.toPx()
                                                val activeEndX = size.width * fraction

                                                drawLine(
                                                    color = Color.White.copy(alpha = 0.16f),
                                                    start = Offset(0f, centerY),
                                                    end = Offset(size.width, centerY),
                                                    strokeWidth = trackH,
                                                    cap = StrokeCap.Round
                                                )
                                                if (activeEndX > 0f) {
                                                    drawLine(
                                                        color = accentGold,
                                                        start = Offset(0f, centerY),
                                                        end = Offset(activeEndX, centerY),
                                                        strokeWidth = trackH,
                                                        cap = StrokeCap.Round
                                                    )
                                                }
                                                if (chapterMarks.size > 1) {
                                                    val tickW = 1.dp.toPx()
                                                    val tickHalf = 3.5.dp.toPx()
                                                    chapterMarks.forEach { ch ->
                                                        val frac = (ch.startOffset.toFloat() / totalChars.toFloat()).coerceIn(0f, 1f)
                                                        if (frac > 0.01f && frac < 0.99f) {
                                                            val x = size.width * frac
                                                            drawLine(
                                                                color = if (x <= activeEndX) Color(0xFF12141A).copy(alpha = 0.55f) else Color.White.copy(alpha = 0.35f),
                                                                start = Offset(x, centerY - tickHalf),
                                                                end = Offset(x, centerY + tickHalf),
                                                                strokeWidth = tickW
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(24.dp)
                                    )
                                    if (chapters.size > 1) {
                                        val nextChapterTarget = chapters.firstOrNull { it.startOffset > savedTextOffset + 50 }
                                        val canGoNextChapter = nextChapterTarget != null
                                        IconButton(
                                            onClick = {
                                                nextChapterTarget?.let { nextCh ->
                                                    recordJumpOriginIfSignificant(nextCh.startOffset)
                                                    pendingTargetOffset = nextCh.startOffset
                                                }
                                            },
                                            enabled = canGoNextChapter,
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.ChevronRight,
                                                contentDescription = "Следующая глава",
                                                tint = if (canGoNextChapter) accentGold else panelTextColor.copy(alpha = 0.28f),
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // TTS Mini Player Bar
            AnimatedVisibility(
                visible = ttsState.isActive && !isSearchMode,
                enter = fadeIn(tween(180)) + slideInVertically(initialOffsetY = { it / 2 }),
                exit = fadeOut(tween(150)) + slideOutVertically(targetOffsetY = { it / 2 }),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(
                        start = 16.dp,
                        end = 16.dp,
                        bottom = when {
                            !isHideBars -> 114.dp
                            isStatusBarEnabled -> 26.dp
                            else -> 14.dp
                        }
                    )
            ) {
                val totalSegs = ttsState.totalSegments.coerceAtLeast(1)
                val segProgress = ((ttsState.currentSegmentIndex + 1).toFloat() / totalSegs.toFloat()).coerceIn(0f, 1f)
                val speedLabel = ReaderTtsManager.formatSpeedLabel(ttsState.speechRate)
                val timerSeconds = (sleepTimerRemaining / 1000L).coerceAtLeast(0L)
                val timerLabel = String.format(java.util.Locale.US, "%02d:%02d", timerSeconds / 60L, timerSeconds % 60L)

                Surface(
                    modifier = Modifier.fillMaxWidth().testTag("tts_mini_player"),
                    shape = RoundedCornerShape(22.dp),
                    color = glassBgColor,
                    border = BorderStroke(0.8.dp, accentGold.copy(alpha = 0.35f)),
                    shadowElevation = 12.dp
                ) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        AndroidView(
                            factory = { ctx -> LiquidWaveBackgroundView(ctx).apply { setAlpha(0.20f) } },
                            modifier = Modifier.matchParentSize()
                        )
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Canvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.5.dp)
                            ) {
                                drawLine(
                                    color = Color.White.copy(alpha = 0.14f),
                                    start = Offset(0f, size.height / 2f),
                                    end = Offset(size.width, size.height / 2f),
                                    strokeWidth = size.height
                                )
                                drawLine(
                                    color = accentGold,
                                    start = Offset(0f, size.height / 2f),
                                    end = Offset(size.width * segProgress, size.height / 2f),
                                    strokeWidth = size.height
                                )
                            }

                            Column(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Headphones,
                                        contentDescription = null,
                                        tint = accentGold,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = when {
                                            ttsState.errorMessage != null -> ttsState.errorMessage ?: ""
                                            ttsState.isInitializing -> "Подготовка озвучки..."
                                            ttsState.currentSnippet.isNotBlank() -> ttsState.currentSnippet
                                            else -> "Готово к чтению вслух"
                                        },
                                        color = if (ttsState.errorMessage != null) Color(0xFFFF8A80) else panelTextColor.copy(alpha = 0.92f),
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )

                                    if (isSleepTimerEnabled && sleepTimerRemaining > 0L) {
                                        val isFading = isTtsFadeOutEnabled && ttsState.sleepFadeVolume < 0.99f
                                        val fadePct = (ttsState.sleepFadeVolume * 100f).toInt().coerceIn(8, 100)
                                        Surface(
                                            onClick = {
                                                fragmentActivity?.supportFragmentManager?.let { fm ->
                                                    SettingsBottomSheet().show(fm, "SettingsBottomSheet")
                                                }
                                            },
                                            shape = RoundedCornerShape(10.dp),
                                            color = accentGold.copy(alpha = 0.16f),
                                            border = BorderStroke(0.6.dp, accentGold.copy(alpha = 0.45f))
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.Timer,
                                                    contentDescription = "Таймер сна",
                                                    tint = accentGold,
                                                    modifier = Modifier.size(12.dp)
                                                )
                                                Text(
                                                    text = if (isFading) "$timerLabel · $fadePct%" else timerLabel,
                                                    color = accentGold,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                        }
                                    }

                                    IconButton(
                                        onClick = { ttsManager.stopAndClose() },
                                        modifier = Modifier.size(26.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Close,
                                            contentDescription = "Закрыть плеер",
                                            tint = panelTextColor.copy(alpha = 0.65f),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Surface(
                                            onClick = { ttsManager.cycleSpeed() },
                                            shape = RoundedCornerShape(10.dp),
                                            color = Color.White.copy(alpha = 0.10f),
                                            border = BorderStroke(0.6.dp, Color.White.copy(alpha = 0.16f))
                                        ) {
                                            Text(
                                                text = speedLabel,
                                                color = panelTextColor,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                            )
                                        }
                                        Surface(
                                            onClick = {
                                                val enabled = ttsManager.toggleStopAtChapterEnd()
                                                gestureIndicatorText = if (enabled) "Стоп в конце главы: вкл." else "Стоп в конце главы: выкл."
                                                gestureIndicatorIcon = Icons.Filled.Timer
                                                showGestureIndicatorTime = System.currentTimeMillis()
                                            },
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (ttsState.stopAtChapterEnd) accentGold.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f),
                                            border = BorderStroke(
                                                0.6.dp,
                                                if (ttsState.stopAtChapterEnd) accentGold.copy(alpha = 0.6f) else Color.White.copy(alpha = 0.14f)
                                            )
                                        ) {
                                            Text(
                                                text = if (ttsState.stopAtChapterEnd) "До главы" else "Глава",
                                                color = if (ttsState.stopAtChapterEnd) accentGold else panelTextColor.copy(alpha = 0.72f),
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Medium,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.weight(1f))

                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        IconButton(
                                            onClick = { ttsManager.previousSentence() },
                                            modifier = Modifier.size(34.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.SkipPrevious,
                                                contentDescription = "Предыдущая фраза",
                                                tint = panelTextColor,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }

                                        Surface(
                                            onClick = { ttsManager.togglePlayPause(savedTextOffset) },
                                            shape = CircleShape,
                                            color = accentGold,
                                            modifier = Modifier.size(38.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                                if (ttsState.isInitializing) {
                                                    CircularProgressIndicator(
                                                        color = Color(0xFF12141A),
                                                        strokeWidth = 2.dp,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                } else {
                                                    Icon(
                                                        imageVector = if (ttsState.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                                        contentDescription = if (ttsState.isPlaying) "Пауза" else "Воспроизвести",
                                                        tint = Color(0xFF12141A),
                                                        modifier = Modifier.size(22.dp)
                                                    )
                                                }
                                            }
                                        }

                                        IconButton(
                                            onClick = { ttsManager.nextSentence() },
                                            modifier = Modifier.size(34.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.SkipNext,
                                                contentDescription = "Следующая фраза",
                                                tint = panelTextColor,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.weight(1f))

                                    Text(
                                        text = "${ttsState.currentSegmentIndex + 1}/$totalSegs",
                                        color = panelTextColor.copy(alpha = 0.6f),
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Smooth Auto-Scroll Mini Control Bar
            AnimatedVisibility(
                visible = isAutoScrollEnabled && !isSearchMode && !ttsState.isActive,
                enter = fadeIn(tween(180)) + slideInVertically(initialOffsetY = { it / 2 }),
                exit = fadeOut(tween(150)) + slideOutVertically(targetOffsetY = { it / 2 }),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(
                        start = 16.dp,
                        end = 16.dp,
                        bottom = when {
                            !isHideBars -> 114.dp
                            isStatusBarEnabled -> 26.dp
                            else -> 14.dp
                        }
                    )
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth().testTag("auto_scroll_bar"),
                    shape = RoundedCornerShape(20.dp),
                    color = glassBgColor,
                    border = BorderStroke(0.8.dp, accentGold.copy(alpha = 0.35f)),
                    shadowElevation = 10.dp
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.5.dp)
                        ) {
                            drawLine(
                                color = Color.White.copy(alpha = 0.14f),
                                start = Offset(0f, size.height / 2f),
                                end = Offset(size.width, size.height / 2f),
                                strokeWidth = size.height
                            )
                            drawLine(
                                color = accentGold,
                                start = Offset(0f, size.height / 2f),
                                end = Offset(size.width * autoScrollProgress, size.height / 2f),
                                strokeWidth = size.height
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                onClick = {
                                    if (isAutoScrollPaused && totalWebViewPages > 1 && currentWebViewPage >= totalWebViewPages - 1) {
                                        autoScrollProgress = 0f
                                    }
                                    isAutoScrollPaused = !isAutoScrollPaused
                                },
                                shape = CircleShape,
                                color = accentGold,
                                modifier = Modifier.size(34.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                    Icon(
                                        imageVector = if (isAutoScrollPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                                        contentDescription = if (isAutoScrollPaused) "Продолжить автолистание" else "Пауза автолистания",
                                        tint = Color(0xFF12141A),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }

                            Text(
                                text = "Автолистание • ${autoScrollSecondsPerPage} с/стр.",
                                color = panelTextColor.copy(alpha = 0.92f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )

                            Surface(
                                onClick = {
                                    val next = (autoScrollSecondsPerPage - 2).coerceIn(5, 90)
                                    SettingsManager.setAutoScrollSecondsPerPage(context, next)
                                },
                                shape = CircleShape,
                                color = Color.White.copy(alpha = 0.10f),
                                border = BorderStroke(0.6.dp, Color.White.copy(alpha = 0.16f)),
                                modifier = Modifier.size(30.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = "−",
                                        color = panelTextColor,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            Surface(
                                onClick = {
                                    val next = (autoScrollSecondsPerPage + 2).coerceIn(5, 90)
                                    SettingsManager.setAutoScrollSecondsPerPage(context, next)
                                },
                                shape = CircleShape,
                                color = Color.White.copy(alpha = 0.10f),
                                border = BorderStroke(0.6.dp, Color.White.copy(alpha = 0.16f)),
                                modifier = Modifier.size(30.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = "+",
                                        color = panelTextColor,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            IconButton(
                                onClick = {
                                    isAutoScrollPaused = false
                                    autoScrollProgress = 0f
                                    SettingsManager.setAutoScrollEnabled(context, false)
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Выключить автолистание",
                                    tint = panelTextColor.copy(alpha = 0.65f),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Search UI Overlay
            AnimatedVisibility(
                visible = isSearchMode,
                enter = fadeIn() + slideInVertically(initialOffsetY = { -it }),
                exit = fadeOut() + slideOutVertically(targetOffsetY = { -it }),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                val searchFocusRequester = remember { FocusRequester() }
                val searchListState = rememberLazyListState()
                val totalCharsSafe = mainText.length.coerceAtLeast(1)

                LaunchedEffect(Unit) {
                    delay(120L)
                    runCatching { searchFocusRequester.requestFocus() }
                }

                LaunchedEffect(currentSearchIndex, showSearchResultsList) {
                    if (showSearchResultsList && currentSearchIndex in searchResults.indices) {
                        runCatching { searchListState.animateScrollToItem(currentSearchIndex) }
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = glassBgColor,
                    border = BorderStroke(0.8.dp, accentGold.copy(alpha = 0.35f)),
                    shadowElevation = 12.dp
                ) {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 2.dp, bottom = 2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Search,
                                contentDescription = null,
                                tint = accentGold,
                                modifier = Modifier.size(19.dp)
                            )
                            TextField(
                                value = searchQuery,
                                onValueChange = { query ->
                                    searchQuery = query
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .focusRequester(searchFocusRequester),
                                placeholder = { Text("Поиск по книге...", color = panelTextColor.copy(alpha = 0.5f)) },
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = Color.Transparent,
                                    unfocusedContainerColor = Color.Transparent,
                                    focusedTextColor = panelTextColor,
                                    unfocusedTextColor = panelTextColor,
                                    cursorColor = accentGold,
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent
                                ),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(
                                    onSearch = {
                                        if (searchResults.isNotEmpty()) {
                                            val nextIdx = if (currentSearchIndex < searchResults.lastIndex) currentSearchIndex + 1 else 0
                                            jumpToSearchMatchAt(nextIdx, searchResults)
                                        }
                                    }
                                ),
                                singleLine = true,
                                trailingIcon = if (searchQuery.isNotEmpty()) {
                                    {
                                        IconButton(
                                            onClick = {
                                                searchQuery = ""
                                                searchResults = emptyList()
                                                currentSearchIndex = -1
                                                webViewRef?.evaluateJavascript("window.clearSearchHighlight && window.clearSearchHighlight();", null)
                                            },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Close,
                                                contentDescription = "Очистить",
                                                tint = panelTextColor.copy(alpha = 0.65f),
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                } else null
                            )

                            Volumetric3DIconButton(
                                onClick = {
                                    val origin = searchOriginPoint
                                    if (origin != null && (abs(origin.offset - savedTextOffset) > 800 || abs(origin.page - currentWebViewPage) >= 3)) {
                                        jumpBackPoint = origin
                                    }
                                    searchOriginPoint = null
                                    isSearchMode = false
                                    searchQuery = ""
                                    searchResults = emptyList()
                                    currentSearchIndex = -1
                                    webViewRef?.evaluateJavascript("window.clearSearchHighlight && window.clearSearchHighlight();", null)
                                    isHideBars = false
                                },
                                vectorIcon = Icons.Filled.Close,
                                contentDescription = "Закрыть поиск",
                                tint = Color.White,
                                buttonSize = 34.dp,
                                iconSize = 18.dp
                            )
                        }

                        if (isSearching) {
                            HorizontalDivider(color = panelTextColor.copy(alpha = 0.12f))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = accentGold,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "Поиск совпадений...",
                                    color = panelTextColor.copy(alpha = 0.72f),
                                    fontSize = 12.sp
                                )
                            }
                        } else if (searchQuery.trim().length >= 2 && searchResults.isEmpty()) {
                            HorizontalDivider(color = panelTextColor.copy(alpha = 0.12f))
                            Text(
                                text = "Ничего не найдено по запросу «${searchQuery.trim()}»",
                                color = panelTextColor.copy(alpha = 0.65f),
                                fontSize = 12.5.sp,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                            )
                        } else if (searchResults.isNotEmpty()) {
                            HorizontalDivider(color = panelTextColor.copy(alpha = 0.12f))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "${(currentSearchIndex + 1).coerceAtLeast(1)} из ${searchResults.size}",
                                        color = panelTextColor,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Surface(
                                        onClick = { showSearchResultsList = !showSearchResultsList },
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (showSearchResultsList) accentGold.copy(alpha = 0.18f) else panelTextColor.copy(alpha = 0.08f),
                                        border = BorderStroke(0.6.dp, if (showSearchResultsList) accentGold.copy(alpha = 0.5f) else panelTextColor.copy(alpha = 0.14f))
                                    ) {
                                        Text(
                                            text = if (showSearchResultsList) "Скрыть список" else "Список (${searchResults.size})",
                                            color = if (showSearchResultsList) accentGold else panelTextColor.copy(alpha = 0.85f),
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Volumetric3DIconButton(
                                        onClick = {
                                            if (searchResults.isNotEmpty()) {
                                                val prevIdx = if (currentSearchIndex > 0) currentSearchIndex - 1 else searchResults.lastIndex
                                                jumpToSearchMatchAt(prevIdx, searchResults)
                                            }
                                        },
                                        vectorIcon = Icons.Filled.KeyboardArrowUp,
                                        contentDescription = "Предыдущий",
                                        tint = Color.White,
                                        buttonSize = 32.dp,
                                        iconSize = 18.dp
                                    )
                                    Volumetric3DIconButton(
                                        onClick = {
                                            if (searchResults.isNotEmpty()) {
                                                val nextIdx = if (currentSearchIndex < searchResults.lastIndex) currentSearchIndex + 1 else 0
                                                jumpToSearchMatchAt(nextIdx, searchResults)
                                            }
                                        },
                                        vectorIcon = Icons.Filled.KeyboardArrowDown,
                                        contentDescription = "Следующий",
                                        tint = Color.White,
                                        buttonSize = 32.dp,
                                        iconSize = 18.dp
                                    )
                                }
                            }

                            AnimatedVisibility(visible = showSearchResultsList) {
                                LazyColumn(
                                    state = searchListState,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 220.dp)
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    contentPadding = PaddingValues(bottom = 6.dp)
                                ) {
                                    itemsIndexed(searchResults) { idx, item ->
                                        val isActive = idx == currentSearchIndex
                                        val pct = ((item.sourceStartOffset.toFloat() / totalCharsSafe.toFloat()) * 100f).coerceIn(0f, 100f)
                                        val chTitle = remember(item.sourceStartOffset, chapters) {
                                            chapters.lastOrNull { it.startOffset <= item.sourceStartOffset }?.title?.trim().orEmpty()
                                        }
                                        Surface(
                                            onClick = {
                                                jumpToSearchMatchAt(idx, searchResults)
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            color = if (isActive) accentGold.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.04f),
                                            border = BorderStroke(
                                                width = if (isActive) 1.dp else 0.5.dp,
                                                color = if (isActive) accentGold.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.10f)
                                            ),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                                verticalArrangement = Arrangement.spacedBy(3.dp)
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        text = if (chTitle.isNotEmpty()) "${idx + 1}. $chTitle" else "Совпадение ${idx + 1}",
                                                        color = if (isActive) accentGold else panelTextColor.copy(alpha = 0.65f),
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                                                    )
                                                    Text(
                                                        text = String.format(java.util.Locale.US, "%.1f%%", pct),
                                                        color = panelTextColor.copy(alpha = 0.6f),
                                                        fontSize = 11.sp
                                                    )
                                                }
                                                Text(
                                                    text = buildAnnotatedString {
                                                        if (item.contextBefore.isNotEmpty()) {
                                                            append("…")
                                                            append(item.contextBefore)
                                                            append(" ")
                                                        }
                                                        withStyle(
                                                            SpanStyle(
                                                                color = accentGold,
                                                                fontWeight = FontWeight.Bold,
                                                                background = accentGold.copy(alpha = 0.18f)
                                                            )
                                                        ) {
                                                            append(item.matchedText)
                                                        }
                                                        if (item.contextAfter.isNotEmpty()) {
                                                            append(" ")
                                                            append(item.contextAfter)
                                                            append("…")
                                                        }
                                                    },
                                                    color = panelTextColor.copy(alpha = 0.90f),
                                                    fontSize = 12.5.sp,
                                                    lineHeight = 17.sp,
                                                    maxLines = 3,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // --- Table of Contents Bottom Sheet ---
        if (showTocSheet && chapters.isNotEmpty()) {
            ModalBottomSheet(
                onDismissRequest = { showTocSheet = false },
                sheetState = sheetState,
                containerColor = Color(0xF0141B2D),
                contentColor = Color(0xFFF4F5F7),
                tonalElevation = 8.dp,
                dragHandle = { BottomSheetDefaults.DragHandle(color = Color(0xFFE5C07B).copy(alpha = 0.5f)) }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(0.8f)
                        .padding(bottom = 16.dp)
                ) {
                    Text(
                        text = "Оглавление",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.padding(16.dp),
                        color = Color(0xFFF4F5F7)
                    )

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 32.dp)
                    ) {
                        items(chapters) { chapter ->
                            val isCurrent = chapter == currentChapter
                            ListItem(
                                headlineContent = {
                                    Text(
                                        text = chapter.title,
                                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                        color = if (isCurrent) Color(0xFFE5C07B) else Color(0xFFF4F5F7)
                                    )
                                },
                                supportingContent = {
                                    Text(
                                        text = "Глава ${chapter.chapterIndex + 1}",
                                        fontSize = 12.sp,
                                        color = Color(0xFF9BA1AE)
                                    )
                                },
                                modifier = Modifier.clickable {
                                    recordJumpOriginIfSignificant(chapter.startOffset)
                                    pendingTargetOffset = chapter.startOffset
                                    showTocSheet = false
                                    isHideBars = true
                                },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                            )
                            HorizontalDivider(color = Color(0x33B0BEC5))
                        }
                    }
                }
            }
        }

        // --- Direct Jump to Page / Percent Dialog ---
        if (showJumpToPageDialog) {
            val accentGold = Color(0xFFE5C07B)
            val dialogText = Color(0xFFF4F5F7)
            val hasMultiPages = totalWebViewPages > 1
            var jumpByPage by remember(showJumpToPageDialog, hasMultiPages) { mutableStateOf(hasMultiPages) }
            val currentPctInit = if (hasMultiPages) {
                ((currentWebViewPage + 1).toFloat() / totalWebViewPages * 100f).coerceIn(0f, 100f)
            } else {
                (savedTextOffset.toFloat() / mainText.length.coerceAtLeast(1) * 100f).coerceIn(0f, 100f)
            }
            var inputText by remember(showJumpToPageDialog, jumpByPage) {
                mutableStateOf(
                    if (jumpByPage) (currentWebViewPage + 1).toString()
                    else String.format(java.util.Locale.US, "%.0f", currentPctInit)
                )
            }
            val parsedNumber = inputText.replace(',', '.').toFloatOrNull()
            val totalCharsSafe = mainText.length.coerceAtLeast(1)
            val previewFraction = when {
                parsedNumber == null -> null
                jumpByPage && hasMultiPages -> {
                    val p = parsedNumber.toInt().coerceIn(1, totalWebViewPages)
                    (p.toFloat() / totalWebViewPages.toFloat()).coerceIn(0f, 1f)
                }
                else -> (parsedNumber / 100f).coerceIn(0f, 1f)
            }
            val previewChapter = remember(previewFraction, chapters) {
                if (previewFraction == null) ""
                else {
                    val off = (previewFraction * totalCharsSafe).toInt().coerceIn(0, totalCharsSafe)
                    chapters.lastOrNull { it.startOffset <= off }?.title?.trim().orEmpty()
                }
            }

            fun performJumpFromInput() {
                val rawVal = inputText.replace(',', '.').toFloatOrNull() ?: return
                if (jumpByPage && hasMultiPages) {
                    val targetPage = (rawVal.toInt().coerceIn(1, totalWebViewPages)) - 1
                    val approxOffset = ((targetPage.toFloat() / totalWebViewPages.toFloat()) * totalCharsSafe).toInt()
                    recordJumpOriginIfSignificant(approxOffset, targetPageHint = targetPage)
                    webViewRef?.evaluateJavascript("window.scrollToPage && window.scrollToPage($targetPage);", null)
                } else {
                    val clampedPct = rawVal.coerceIn(0f, 100f)
                    val targetOffset = ((clampedPct / 100f) * totalCharsSafe).toInt().coerceIn(0, totalCharsSafe)
                    recordJumpOriginIfSignificant(targetOffset)
                    if (clampedPct <= 0.1f && hasMultiPages) {
                        webViewRef?.evaluateJavascript("window.scrollToPage && window.scrollToPage(0);", null)
                    } else {
                        pendingTargetOffset = targetOffset
                    }
                }
                showJumpToPageDialog = false
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.56f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { showJumpToPageDialog = false }
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = Color(0xFF141B2D).copy(alpha = 0.94f),
                    border = BorderStroke(1.dp, accentGold.copy(alpha = 0.45f)),
                    shadowElevation = 20.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {}
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Быстрый переход",
                                color = dialogText,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                            IconButton(
                                onClick = { showJumpToPageDialog = false },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Закрыть",
                                    tint = dialogText.copy(alpha = 0.6f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        if (hasMultiPages) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf(true to "По странице", false to "По проценту").forEach { (isPageMode, label) ->
                                    val selected = jumpByPage == isPageMode
                                    Surface(
                                        onClick = { jumpByPage = isPageMode },
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (selected) accentGold.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.06f),
                                        border = BorderStroke(
                                            1.dp,
                                            if (selected) accentGold else Color.White.copy(alpha = 0.14f)
                                        ),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(
                                            text = label,
                                            color = if (selected) accentGold else dialogText.copy(alpha = 0.78f),
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.padding(vertical = 9.dp)
                                        )
                                    }
                                }
                            }
                        }

                        OutlinedTextField(
                            value = inputText,
                            onValueChange = { raw ->
                                inputText = raw.filter { it.isDigit() || (!jumpByPage && (it == '.' || it == ',')) }
                            },
                            label = {
                                Text(
                                    text = if (jumpByPage && hasMultiPages) "Страница (1–$totalWebViewPages)" else "Процент чтения (0–100%)",
                                    color = dialogText.copy(alpha = 0.7f)
                                )
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = if (jumpByPage) KeyboardType.Number else KeyboardType.Decimal,
                                imeAction = ImeAction.Go
                            ),
                            keyboardActions = KeyboardActions(
                                onGo = { performJumpFromInput() }
                            ),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = dialogText,
                                unfocusedTextColor = dialogText,
                                focusedBorderColor = accentGold,
                                unfocusedBorderColor = Color.White.copy(alpha = 0.24f),
                                cursorColor = accentGold
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )

                        if (previewFraction != null) {
                            val estPage = if (hasMultiPages) {
                                if (jumpByPage) parsedNumber!!.toInt().coerceIn(1, totalWebViewPages)
                                else (previewFraction * totalWebViewPages).toInt().coerceIn(1, totalWebViewPages)
                            } else 1
                            val estPct = previewFraction * 100f
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = if (hasMultiPages) {
                                        "Будет открыта стр. $estPage из $totalWebViewPages (${String.format(java.util.Locale.US, "%.1f%%", estPct)})"
                                    } else {
                                        String.format(java.util.Locale.US, "Позиция: %.1f%%", estPct)
                                    },
                                    color = dialogText.copy(alpha = 0.75f),
                                    fontSize = 12.sp
                                )
                                if (previewChapter.isNotEmpty()) {
                                    Text(
                                        text = previewChapter,
                                        color = accentGold,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                "0%" to 0f,
                                "25%" to 25f,
                                "50%" to 50f,
                                "75%" to 75f,
                                "100%" to 100f
                            ).forEach { (label, pctVal) ->
                                Surface(
                                    onClick = {
                                        inputText = if (jumpByPage && hasMultiPages) {
                                            when (pctVal) {
                                                0f -> "1"
                                                100f -> totalWebViewPages.toString()
                                                else -> ((pctVal / 100f) * totalWebViewPages).toInt().coerceIn(1, totalWebViewPages).toString()
                                            }
                                        } else {
                                            pctVal.toInt().toString()
                                        }
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    color = Color.White.copy(alpha = 0.08f),
                                    border = BorderStroke(0.6.dp, Color.White.copy(alpha = 0.14f)),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        text = label,
                                        color = dialogText.copy(alpha = 0.9f),
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(vertical = 6.dp)
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = { showJumpToPageDialog = false },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color.White.copy(alpha = 0.10f),
                                    contentColor = dialogText
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f).height(44.dp)
                            ) {
                                Text("Отмена", fontWeight = FontWeight.Medium)
                            }
                            Button(
                                onClick = { performJumpFromInput() },
                                enabled = parsedNumber != null,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = accentGold,
                                    contentColor = Color(0xFF12141A)
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f).height(44.dp)
                            ) {
                                Text("Перейти", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        // --- Full-screen Image Zoom Overlay ---
        AnimatedVisibility(
            visible = zoomedImageState != null,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(150)),
            modifier = Modifier.fillMaxSize()
        ) {
            zoomedImageState?.let { imgState ->
                ReaderImageZoomOverlay(
                    imageState = imgState,
                    onDismiss = { zoomedImageState = null }
                )
            }
        }
    }
}

@Composable
private fun ReaderImageZoomOverlay(
    imageState: ReaderImageZoomState,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var scale by remember(imageState.src) { mutableFloatStateOf(1f) }
    var offset by remember(imageState.src) { mutableStateOf(Offset.Zero) }

    val dataUriBitmap = remember(imageState.src) {
        if (imageState.src.startsWith("data:image/", ignoreCase = true)) {
            val comma = imageState.src.indexOf(',')
            if (comma != -1 && comma + 1 < imageState.src.length) {
                try {
                    val b64 = imageState.src.substring(comma + 1)
                    val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sampleSize = 1
                    val maxEdge = maxOf(bounds.outWidth, bounds.outHeight)
                    while (maxEdge / sampleSize > 2048) {
                        sampleSize *= 2
                    }
                    val decodeOpts = android.graphics.BitmapFactory.Options().apply {
                        inSampleSize = sampleSize
                    }
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)?.asImageBitmap()
                } catch (e: Throwable) {
                    android.util.Log.w("ReaderComposeScreen", "Failed decoding inline illustration", e)
                    null
                }
            } else null
        } else null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.94f))
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(imageState.src) {
                    detectTapGestures(
                        onDoubleTap = {
                            if (scale > 1.1f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                scale = 2.5f
                            }
                        },
                        onTap = {
                            if (scale <= 1.05f) {
                                onDismiss()
                            }
                        }
                    )
                }
                .pointerInput(imageState.src) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextScale = (scale * zoom).coerceIn(1f, 5f)
                        scale = nextScale
                        offset = if (nextScale <= 1.02f) Offset.Zero else offset + pan
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            val zoomModifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 72.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                }

            if (dataUriBitmap != null) {
                Image(
                    bitmap = dataUriBitmap,
                    contentDescription = imageState.alt.ifBlank { "Иллюстрация" },
                    contentScale = ContentScale.Fit,
                    modifier = zoomModifier
                )
            } else {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(imageState.src)
                        .crossfade(true)
                        .build(),
                    contentDescription = imageState.alt.ifBlank { "Иллюстрация" },
                    contentScale = ContentScale.Fit,
                    modifier = zoomModifier
                )
            }
        }

        // Top controls: zoom reset pill + close button
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (scale > 1.05f) {
                Surface(
                    onClick = {
                        scale = 1f
                        offset = Offset.Zero
                    },
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xFF141B2D).copy(alpha = 0.86f),
                    border = BorderStroke(1.dp, Color(0xFFE5C07B).copy(alpha = 0.55f))
                ) {
                    Text(
                        text = "${String.format(java.util.Locale.US, "%.1f", scale)}× • Сброс",
                        color = Color(0xFFE5C07B),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                    )
                }
            } else {
                Spacer(modifier = Modifier.width(1.dp))
            }

            Surface(
                onClick = onDismiss,
                shape = CircleShape,
                color = Color(0xFF141B2D).copy(alpha = 0.86f),
                border = BorderStroke(1.dp, Color(0xFFE5C07B).copy(alpha = 0.45f)),
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Закрыть",
                        tint = Color(0xFFF4F5F7),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Bottom alt caption or subtle gesture hint
        val bottomText = imageState.alt.ifBlank { "Двойное касание или сведение пальцев для масштаба" }
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Color(0xFF141B2D).copy(alpha = 0.84f),
            border = BorderStroke(0.8.dp, Color(0x47B0BEC5)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 18.dp)
        ) {
            Text(
                text = bottomText,
                color = Color(0xFFF4F5F7).copy(alpha = if (imageState.alt.isNotBlank()) 0.94f else 0.72f),
                fontSize = 12.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
            )
        }
    }
}