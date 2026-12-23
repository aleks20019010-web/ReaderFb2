package com.nightread.app.ui.reader

import android.app.Activity
import android.content.Context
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
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.nightread.app.R
import com.nightread.app.data.ReaderTtsManager
import com.nightread.app.data.ReaderTtsState
import com.nightread.app.data.SettingsManager
import com.nightread.app.data.TtsVoiceOption
import com.nightread.app.ui.GlassDialogHelper
import com.nightread.app.ui.LiquidWaveBackgroundView
import com.nightread.app.ui.customlayout.ReaderChapter
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BoxScope.ReaderTtsMiniPlayerBar(
    visible: Boolean,
    isHideBars: Boolean,
    isStatusBarEnabled: Boolean,
    ttsState: ReaderTtsState,
    ttsManager: ReaderTtsManager,
    mainTextLength: Int,
    savedTextOffset: Int,
    chapters: List<ReaderChapter>,
    isSleepTimerEnabled: Boolean,
    sleepTimerDuration: Int,
    sleepTimerRemaining: Long,
    isTtsFadeOutEnabled: Boolean,
    onResetSleepTimer: () -> Unit,
    onShowGestureIndicator: (String, ImageVector) -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val activityCtx: Context = (context as? androidx.fragment.app.FragmentActivity) ?: context

    AnimatedVisibility(
        visible = visible,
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
        val glassBgColor = ReaderChromeTokens.GlassBgColor
        val panelTextColor = ReaderChromeTokens.PanelTextColor
        val accentGold = ReaderChromeTokens.AccentGold

        val totalSegs = ttsState.totalSegments.coerceAtLeast(1)
        val segProgress = ((ttsState.currentSegmentIndex + 1).toFloat() / totalSegs.toFloat()).coerceIn(0f, 1f)
        val speedLabel = ReaderTtsManager.formatSpeedLabel(ttsState.speechRate)
        val timerSeconds = (sleepTimerRemaining / 1000L).coerceAtLeast(0L)
        val timerLabel = String.format(Locale.US, "%02d:%02d", timerSeconds / 60L, timerSeconds % 60L)
        val remainingMins = remember(ttsState.currentCharOffset, ttsState.speechRate, mainTextLength) {
            ttsManager.estimateRemainingMinutes(mainTextLength)
        }

        fun openQuickVoicePicker() {
            ReaderTtsManager.loadAvailableVoices(activityCtx) { voices: List<TtsVoiceOption> ->
                if (activityCtx is Activity && (activityCtx.isFinishing || activityCtx.isDestroyed)) return@loadAvailableVoices
                val activeName = ttsState.voiceName
                val names = listOf("") + voices.map { it.name }
                val labels = listOf(
                    if (activeName.isBlank()) "✓ По умолчанию (язык книги)" else "По умолчанию (язык книги)"
                ) + voices.map { opt ->
                    if (opt.name == activeName) "✓ ${opt.label}" else opt.label
                }
                GlassDialogHelper.showItemsDialog(
                    context = activityCtx,
                    title = "Голос озвучки",
                    items = labels,
                    iconRes = R.drawable.ic_headphones,
                    onSelected = { idx ->
                        val chosenName = names.getOrNull(idx).orEmpty()
                        ttsManager.setVoiceName(chosenName)
                        val displayLabel = if (chosenName.isBlank()) {
                            "По умолчанию"
                        } else {
                            voices.firstOrNull { it.name == chosenName }?.label?.substringAfter("•")?.trim() ?: "Выбран"
                        }
                        onShowGestureIndicator("Голос: $displayLabel", Icons.Filled.Headphones)
                    }
                )
            }
        }

        fun openQuickSleepTimerPicker() {
            val durations = listOf(0, 10, 15, 30, 45, 60)
            val labels = durations.map { mins ->
                when {
                    mins == 0 -> if (!isSleepTimerEnabled) "✓ Выключен" else "Выключить таймер"
                    isSleepTimerEnabled && sleepTimerDuration == mins -> "✓ $mins минут"
                    else -> "$mins минут"
                }
            }
            GlassDialogHelper.showItemsDialog(
                context = activityCtx,
                title = "Таймер сна озвучки",
                items = labels,
                iconRes = R.drawable.ic_headphones,
                onSelected = { idx ->
                    val mins = durations.getOrNull(idx) ?: 0
                    if (mins <= 0) {
                        SettingsManager.setSleepTimerEnabled(activityCtx, false)
                        onShowGestureIndicator("Таймер сна выключен", Icons.Filled.Timer)
                    } else {
                        SettingsManager.setSleepTimerDuration(activityCtx, mins)
                        SettingsManager.setSleepTimerEnabled(activityCtx, true)
                        onResetSleepTimer()
                        onShowGestureIndicator("Таймер сна: $mins мин", Icons.Filled.Timer)
                    }
                }
            )
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("tts_mini_player"),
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
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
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

                            IconButton(
                                onClick = { openQuickVoicePicker() },
                                modifier = Modifier.size(26.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.RecordVoiceOver,
                                    contentDescription = "Выбрать голос",
                                    tint = if (ttsState.voiceName.isNotBlank()) accentGold else panelTextColor.copy(alpha = 0.68f),
                                    modifier = Modifier.size(16.dp)
                                )
                            }

                            if (isSleepTimerEnabled && sleepTimerRemaining > 0L) {
                                val isFading = isTtsFadeOutEnabled && ttsState.sleepFadeVolume < 0.99f
                                val fadePct = (ttsState.sleepFadeVolume * 100f).toInt().coerceIn(8, 100)
                                Surface(
                                    onClick = { openQuickSleepTimerPicker() },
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
                            } else {
                                IconButton(
                                    onClick = { openQuickSleepTimerPicker() },
                                    modifier = Modifier.size(26.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Timer,
                                        contentDescription = "Таймер сна",
                                        tint = panelTextColor.copy(alpha = 0.62f),
                                        modifier = Modifier.size(16.dp)
                                    )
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
                                    shape = RoundedCornerShape(10.dp),
                                    color = Color.White.copy(alpha = 0.10f),
                                    border = BorderStroke(0.6.dp, Color.White.copy(alpha = 0.16f)),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .combinedClickable(
                                            onClick = { ttsManager.cycleSpeed() },
                                            onLongClick = {
                                                if (SettingsManager.isHapticFeedbackEnabled(context)) {
                                                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                                }
                                                ttsManager.setSpeechRate(1.0f)
                                                onShowGestureIndicator("Скорость: 1×", Icons.Filled.Headphones)
                                            }
                                        )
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
                                        onShowGestureIndicator(
                                            if (enabled) "Стоп в конце главы: вкл." else "Стоп в конце главы: выкл.",
                                            Icons.Filled.Timer
                                        )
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
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .combinedClickable(
                                            onClick = { ttsManager.previousSentence() },
                                            onLongClick = {
                                                if (SettingsManager.isHapticFeedbackEnabled(context)) {
                                                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                                }
                                                val byChapter = ttsManager.previousChapterOrBlock(chapters.map { it.startOffset })
                                                onShowGestureIndicator(
                                                    if (byChapter) "Предыдущая глава" else "-10 фраз",
                                                    Icons.Filled.SkipPrevious
                                                )
                                            }
                                        )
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
                                                color = ReaderChromeTokens.DarkInkColor,
                                                strokeWidth = 2.dp,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        } else {
                                            Icon(
                                                imageVector = if (ttsState.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                                contentDescription = if (ttsState.isPlaying) "Пауза" else "Воспроизвести",
                                                tint = ReaderChromeTokens.DarkInkColor,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }
                                    }
                                }

                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .combinedClickable(
                                            onClick = { ttsManager.nextSentence() },
                                            onLongClick = {
                                                if (SettingsManager.isHapticFeedbackEnabled(context)) {
                                                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                                }
                                                val byChapter = ttsManager.nextChapterOrBlock(chapters.map { it.startOffset })
                                                onShowGestureIndicator(
                                                    if (byChapter) "Следующая глава" else "+10 фраз",
                                                    Icons.Filled.SkipNext
                                                )
                                            }
                                        )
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
                                text = if (remainingMins > 0) {
                                    "${ttsState.currentSegmentIndex + 1}/$totalSegs · ~${remainingMins}м"
                                } else {
                                    "${ttsState.currentSegmentIndex + 1}/$totalSegs"
                                },
                                color = panelTextColor.copy(alpha = 0.62f),
                                fontSize = 10.5.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BoxScope.ReaderAutoScrollBar(
    visible: Boolean,
    isHideBars: Boolean,
    isStatusBarEnabled: Boolean,
    isAutoScrollPaused: Boolean,
    autoScrollProgress: Float,
    autoScrollSecondsPerPage: Int,
    onTogglePause: () -> Unit,
    onDecreaseSpeed: () -> Unit,
    onIncreaseSpeed: () -> Unit,
    onClose: () -> Unit
) {
    AnimatedVisibility(
        visible = visible,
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
        val glassBgColor = ReaderChromeTokens.GlassBgColor
        val panelTextColor = ReaderChromeTokens.PanelTextColor
        val accentGold = ReaderChromeTokens.AccentGold

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("auto_scroll_bar"),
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
                        onClick = onTogglePause,
                        shape = CircleShape,
                        color = accentGold,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                            Icon(
                                imageVector = if (isAutoScrollPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                                contentDescription = if (isAutoScrollPaused) "Продолжить автолистание" else "Пауза автолистания",
                                tint = ReaderChromeTokens.DarkInkColor,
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
                        onClick = onDecreaseSpeed,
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
                        onClick = onIncreaseSpeed,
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
                        onClick = onClose,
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
}
