package com.nightread.app.ui.reader

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.nightread.app.data.BookEntity
import com.nightread.app.data.SettingsManager
import com.nightread.app.ui.CustomToast
import com.nightread.app.ui.customlayout.ReaderChapter
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
internal fun BoxScope.ReaderGestureIndicatorOverlay(
    gestureIndicatorText: String?,
    gestureIndicatorIcon: ImageVector?
) {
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

@Composable
internal fun BoxScope.ReaderNextSeriesCard(
    nextBook: BookEntity?,
    visible: Boolean,
    isHideBars: Boolean,
    isTtsActive: Boolean,
    nextSeriesPositionText: String,
    onDismiss: () -> Unit,
    onOpenNextBook: (BookEntity) -> Unit
) {
    AnimatedVisibility(
        visible = visible && nextBook != null,
        enter = fadeIn() + slideInVertically(initialOffsetY = { it }),
        exit = fadeOut() + slideOutVertically(targetOffsetY = { it }),
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .navigationBarsPadding()
            .padding(
                horizontal = 16.dp,
                vertical = when {
                    !isHideBars && isTtsActive -> 228.dp
                    !isHideBars -> 128.dp
                    isTtsActive -> 132.dp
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
                            onClick = onDismiss,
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
                        onClick = { onOpenNextBook(nb) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00BCD4)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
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
}

@Composable
internal fun BoxScope.ReaderStatusBarOverlay(
    visible: Boolean,
    readingThemeStr: String,
    isStatusBarShowTimeLeft: Boolean,
    remainingTimeLabel: String,
    currentWebViewPage: Int,
    totalWebViewPages: Int
) {
    val context = LocalContext.current
    if (visible) {
        var timeText by remember { mutableStateOf("") }
        var batteryPct by remember { mutableIntStateOf(-1) }
        LaunchedEffect(Unit) {
            val fmt = java.text.SimpleDateFormat("HH:mm", Locale.getDefault())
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
}

@Composable
internal fun ReaderFootnotePopupOverlay(
    footnotePopup: ReaderFootnotePopupState?,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current

    AnimatedVisibility(
        visible = footnotePopup != null,
        enter = fadeIn(tween(160)),
        exit = fadeOut(tween(140)),
        modifier = Modifier.fillMaxSize()
    ) {
        footnotePopup?.let { popup ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.48f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onDismiss() }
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
                                    onClick = onDismiss,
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
}

@Composable
internal fun ReaderJumpToPageDialog(
    visible: Boolean,
    mainTextLength: Int,
    savedTextOffset: Int,
    currentWebViewPage: Int,
    totalWebViewPages: Int,
    chapters: List<ReaderChapter>,
    onDismiss: () -> Unit,
    onJumpToPage: (targetPage: Int, approxOffset: Int) -> Unit,
    onJumpToOffset: (targetOffset: Int, scrollToZeroPage: Boolean) -> Unit
) {
    if (visible) {
        val accentGold = ReaderChromeTokens.AccentGold
        val dialogText = ReaderChromeTokens.PanelTextColor
        val hasMultiPages = totalWebViewPages > 1
        var jumpByPage by remember(visible, hasMultiPages) { mutableStateOf(hasMultiPages) }
        val currentPctInit = if (hasMultiPages) {
            ((currentWebViewPage + 1).toFloat() / totalWebViewPages * 100f).coerceIn(0f, 100f)
        } else {
            (savedTextOffset.toFloat() / mainTextLength.coerceAtLeast(1) * 100f).coerceIn(0f, 100f)
        }
        var inputText by remember(visible, jumpByPage) {
            mutableStateOf(
                if (jumpByPage) (currentWebViewPage + 1).toString()
                else String.format(Locale.US, "%.0f", currentPctInit)
            )
        }
        val parsedNumber = inputText.replace(',', '.').toFloatOrNull()
        val totalCharsSafe = mainTextLength.coerceAtLeast(1)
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
                onJumpToPage(targetPage, approxOffset)
            } else {
                val clampedPct = rawVal.coerceIn(0f, 100f)
                val targetOffset = ((clampedPct / 100f) * totalCharsSafe).toInt().coerceIn(0, totalCharsSafe)
                onJumpToOffset(targetOffset, clampedPct <= 0.1f && hasMultiPages)
            }
            onDismiss()
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.56f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onDismiss() }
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
                            onClick = onDismiss,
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
                                    "Будет открыта стр. $estPage из $totalWebViewPages (${String.format(Locale.US, "%.1f%%", estPct)})"
                                } else {
                                    String.format(Locale.US, "Позиция: %.1f%%", estPct)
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
                            onClick = onDismiss,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White.copy(alpha = 0.10f),
                                contentColor = dialogText
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                        ) {
                            Text("Отмена", fontWeight = FontWeight.Medium)
                        }
                        Button(
                            onClick = { performJumpFromInput() },
                            enabled = parsedNumber != null,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = accentGold,
                                contentColor = ReaderChromeTokens.DarkInkColor
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                        ) {
                            Text("Перейти", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ReaderImageZoomOverlayContainer(
    zoomedImageState: ReaderImageZoomState?,
    onDismiss: () -> Unit
) {
    AnimatedVisibility(
        visible = zoomedImageState != null,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(150)),
        modifier = Modifier.fillMaxSize()
    ) {
        zoomedImageState?.let { imgState ->
            ReaderImageZoomOverlay(
                imageState = imgState,
                onDismiss = onDismiss
            )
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
                        text = "${String.format(Locale.US, "%.1f", scale)}× • Сброс",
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
