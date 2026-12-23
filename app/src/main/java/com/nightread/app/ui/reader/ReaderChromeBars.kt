package com.nightread.app.ui.reader

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.nightread.app.R
import com.nightread.app.data.BookmarkEntity
import com.nightread.app.data.SettingsManager
import com.nightread.app.ui.LiquidWaveBackgroundView
import com.nightread.app.ui.customlayout.ReaderChapter
import java.util.Locale

@Composable
internal fun BoxScope.ReaderTopBar(
    visible: Boolean,
    bookTitle: String,
    authorAndChapter: String,
    isBookmarked: Boolean,
    isTtsActive: Boolean,
    isDistractionFreeMode: Boolean,
    onBackClick: () -> Unit,
    onSearchClick: () -> Unit,
    onToggleBookmarkClick: () -> Unit,
    onTocClick: () -> Unit,
    onBookmarksListClick: () -> Unit,
    onTtsToggleClick: () -> Unit,
    onDistractionFreeToggleClick: () -> Unit,
    onCycleThemeClick: () -> Unit,
    onSettingsClick: () -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)) + slideInVertically(initialOffsetY = { -it / 2 }),
        exit = fadeOut(tween(150)) + slideOutVertically(targetOffsetY = { -it / 2 }),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .statusBarsPadding()
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        val glassBgColor = ReaderChromeTokens.GlassBgColor
        val glassBorder = ReaderChromeTokens.GlassBorder
        val panelTextColor = ReaderChromeTokens.PanelTextColor
        val accentGold = ReaderChromeTokens.AccentGold

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = glassBgColor,
            border = glassBorder,
            shadowElevation = 12.dp
        ) {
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
                            onClick = onSearchClick,
                            modifier = Modifier
                                .size(31.dp)
                                .testTag("btn_reader_search")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Search,
                                contentDescription = "Поиск по книге",
                                tint = panelTextColor.copy(alpha = 0.88f),
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        IconButton(
                            onClick = onToggleBookmarkClick,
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
                            onClick = onTocClick,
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
                            onClick = onBookmarksListClick,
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
                            onClick = onTtsToggleClick,
                            modifier = Modifier
                                .size(31.dp)
                                .testTag("btn_tts_read_aloud")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Headphones,
                                contentDescription = "Озвучить книгу",
                                tint = if (isTtsActive) accentGold else panelTextColor.copy(alpha = 0.85f),
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        IconButton(
                            onClick = onDistractionFreeToggleClick,
                            modifier = Modifier
                                .size(31.dp)
                                .testTag("btn_distraction_free")
                        ) {
                            Icon(
                                imageVector = if (isDistractionFreeMode) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                                contentDescription = "Полноэкранный режим",
                                tint = if (isDistractionFreeMode) accentGold else panelTextColor.copy(alpha = 0.85f),
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        IconButton(
                            onClick = onCycleThemeClick,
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
                            onClick = onSettingsClick,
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
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BoxScope.ReaderBottomBar(
    visible: Boolean,
    mainTextLength: Int,
    savedTextOffset: Int,
    currentWebViewPage: Int,
    totalWebViewPages: Int,
    chapters: List<ReaderChapter>,
    currentChapter: ReaderChapter?,
    bookmarks: List<BookmarkEntity>,
    jumpBackPoint: ReaderJumpBackPoint?,
    isStatusBarShowTimeLeft: Boolean,
    remainingTimeLabel: String,
    onJumpBackClick: (ReaderJumpBackPoint) -> Unit,
    onDismissJumpBack: () -> Unit,
    onLongPressSearch: () -> Unit,
    onOpenJumpToPage: () -> Unit,
    onJumpToOffset: (targetOffset: Int, scrollToZeroPage: Boolean) -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)) + slideInVertically(initialOffsetY = { it / 2 }),
        exit = fadeOut(tween(150)) + slideOutVertically(targetOffsetY = { it / 2 }),
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        val glassBgColor = ReaderChromeTokens.GlassBgColor
        val glassBorder = ReaderChromeTokens.GlassBorder
        val panelTextColor = ReaderChromeTokens.PanelTextColor
        val accentGold = ReaderChromeTokens.AccentGold

        var isDraggingSlider by remember { mutableStateOf(false) }
        var sliderPageValue by remember { mutableFloatStateOf(0f) }
        var lastScrubChapterIdx by remember { mutableIntStateOf(-1) }

        val totalChars = mainTextLength.coerceAtLeast(1)
        val currentPercent = if (totalWebViewPages > 1) {
            ((currentWebViewPage + 1).toFloat() / totalWebViewPages * 100f).coerceIn(0f, 100f)
        } else {
            (savedTextOffset.toFloat() / totalChars * 100f).coerceIn(0f, 100f)
        }
        val currentSliderVal = if (isDraggingSlider) sliderPageValue else currentPercent
        val draggedOffset = ((sliderPageValue / 100f) * totalChars).toInt().coerceIn(0, totalChars)
        val draggedChapterIdx = remember(isDraggingSlider, draggedOffset, chapters) {
            if (!isDraggingSlider || chapters.isEmpty()) -1
            else chapters.indexOfLast { it.startOffset <= draggedOffset }
        }
        val draggedChapterTitle = remember(draggedChapterIdx, chapters) {
            chapters.getOrNull(draggedChapterIdx)?.title?.trim().orEmpty()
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
                                "Стр. $draggedTargetPage из $totalWebViewPages • ${String.format(Locale.US, "%.1f%%", sliderPageValue)}"
                            } else {
                                String.format(Locale.US, "%.1f%%", sliderPageValue)
                            },
                            color = panelTextColor,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        if (chapters.size > 1 && draggedChapterIdx >= 0) {
                            Text(
                                text = "Глава ${draggedChapterIdx + 1} из ${chapters.size}" +
                                    if (draggedChapterTitle.isNotEmpty()) " • $draggedChapterTitle" else "",
                                color = accentGold,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else if (draggedChapterTitle.isNotEmpty()) {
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
                                    .clickable { onJumpBackClick(backPoint) }
                                    .padding(vertical = 2.dp, horizontal = 4.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            IconButton(
                                onClick = onDismissJumpBack,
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
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                        onLongClick = {
                            if (SettingsManager.isHapticFeedbackEnabled(context)) {
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            }
                            onLongPressSearch()
                        }
                    ),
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
                                onClick = onOpenJumpToPage,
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
                                onClick = onOpenJumpToPage,
                                shape = RoundedCornerShape(8.dp),
                                color = accentGold.copy(alpha = 0.14f),
                                border = BorderStroke(0.5.dp, accentGold.copy(alpha = 0.32f))
                            ) {
                                Text(
                                    text = String.format(Locale.US, "%.1f%%", currentSliderVal),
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
                                        onJumpToOffset(chapters[targetIdx].startOffset, false)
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
                                    if (chapters.size > 1) {
                                        val newOff = ((newValue / 100f) * totalChars).toInt().coerceIn(0, totalChars)
                                        val newChIdx = chapters.indexOfLast { it.startOffset <= newOff }
                                        if (newChIdx != lastScrubChapterIdx && lastScrubChapterIdx != -1) {
                                            if (SettingsManager.isHapticFeedbackEnabled(context)) {
                                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                            }
                                        }
                                        lastScrubChapterIdx = newChIdx
                                    }
                                },
                                onValueChangeFinished = {
                                    val targetOffset = ((sliderPageValue / 100f) * totalChars).toInt().coerceIn(0, totalChars)
                                    onJumpToOffset(targetOffset, sliderPageValue <= 0.1f && totalWebViewPages > 1)
                                    isDraggingSlider = false
                                    lastScrubChapterIdx = -1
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
                                            .border(1.5.dp, ReaderChromeTokens.DarkInkColor, CircleShape)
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
                                                        color = if (x <= activeEndX) ReaderChromeTokens.DarkInkColor.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.35f),
                                                        start = Offset(x, centerY - tickHalf),
                                                        end = Offset(x, centerY + tickHalf),
                                                        strokeWidth = tickW
                                                    )
                                                }
                                            }
                                        }
                                        if (bookmarks.isNotEmpty()) {
                                            val r = 2.6.dp.toPx()
                                            val markerY = centerY - 5.dp.toPx()
                                            bookmarks.forEach { bm ->
                                                val frac = (bm.charOffset.toFloat() / totalChars.toFloat()).coerceIn(0.01f, 0.99f)
                                                val x = size.width * frac
                                                val diamond = Path().apply {
                                                    moveTo(x, markerY - r)
                                                    lineTo(x + r, markerY)
                                                    lineTo(x, markerY + r)
                                                    lineTo(x - r, markerY)
                                                    close()
                                                }
                                                drawPath(path = diamond, color = accentGold)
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
                                            onJumpToOffset(nextCh.startOffset, false)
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
}
