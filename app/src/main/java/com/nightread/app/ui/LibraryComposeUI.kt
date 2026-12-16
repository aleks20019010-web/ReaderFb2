package com.nightread.app.ui

import android.net.Uri
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.nightread.app.data.BookEntity

// =========================================================
// 1. ГЛАВНАЯ ТОЧКА ВХОДА (МАТЕРИАЛ 3 СТЕКЛОМОРФИЗМ)
// =========================================================
@Composable
fun LibraryComposeUI(
    books: List<BookEntity>,
    headerTitle: String = "Библиотека",
    isScanning: Boolean = false,
    scanProgressText: String = "",
    isGridView: Boolean = true,
    isSearchActive: Boolean = false,
    searchQuery: String = "",
    isSelectionMode: Boolean = false,
    selectedSha1s: Set<String> = emptySet(),
    onSearchQueryChanged: (String) -> Unit = {},
    onSearchActiveChanged: (Boolean) -> Unit = {},
    onScanClicked: () -> Unit,
    onSearchClicked: () -> Unit = {},
    onViewModeClicked: () -> Unit = {},
    onManualImportClicked: () -> Unit = {},
    onSortClicked: () -> Unit = {},
    onCancelScanClicked: () -> Unit = {},
    onMenuClicked: () -> Unit,
    onBookClicked: (BookEntity) -> Unit,
    onStartSelectionModeClicked: () -> Unit = {},
    onEnterSelectionMode: (BookEntity) -> Unit = {},
    onToggleSelection: (BookEntity) -> Unit = {},
    onSelectAllClicked: () -> Unit = {},
    onExitSelectionMode: () -> Unit = {},
    onBatchDeleteClicked: () -> Unit = {}
) {
    var visibleBanner by remember { mutableStateOf(false) }

    LaunchedEffect(isScanning, scanProgressText) {
        if (isScanning) {
            visibleBanner = true
        } else if (scanProgressText.isNotEmpty()) {
            visibleBanner = true
            kotlinx.coroutines.delay(3000)
            visibleBanner = false
        }
    }

    val colorScheme = MaterialTheme.colorScheme

    Box(
        modifier = Modifier.fillMaxSize()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            GlassmorphicTopBar(
                title = headerTitle,
                bookCount = books.size,
                isSelectionMode = isSelectionMode,
                selectedCount = selectedSha1s.size,
                onMenuClicked = onMenuClicked,
                onScanClicked = onScanClicked,
                onSearchClicked = onSearchClicked,
                onViewModeClicked = onViewModeClicked,
                onManualImportClicked = onManualImportClicked,
                onSortClicked = onSortClicked,
                onStartSelectionModeClicked = onStartSelectionModeClicked,
                onSelectAllClicked = onSelectAllClicked,
                onExitSelectionMode = onExitSelectionMode,
                onBatchDeleteClicked = onBatchDeleteClicked
            )

            if (isSearchActive) {
                val focusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
                LaunchedEffect(Unit) {
                    focusRequester.requestFocus()
                }

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onSearchQueryChanged,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .focusRequester(focusRequester),
                    placeholder = { Text("Поиск по названию или автору...", color = colorScheme.secondary) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = colorScheme.tertiary) },
                    trailingIcon = {
                        IconButton(onClick = {
                            onSearchQueryChanged("")
                            onSearchActiveChanged(false)
                        }) {
                            Icon(Icons.Default.Close, contentDescription = "Закрыть поиск", tint = colorScheme.tertiary)
                        }
                    },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colorScheme.primary,
                        unfocusedBorderColor = colorScheme.outline,
                        focusedTextColor = colorScheme.onSurface,
                        unfocusedTextColor = colorScheme.onSurface,
                        cursorColor = colorScheme.primary
                    ),
                    shape = RoundedCornerShape(14.dp)
                )
            }

            if (visibleBanner && (isScanning || scanProgressText.isNotEmpty())) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(colorScheme.surface.copy(alpha = 0.85f))
                        .border(1.dp, colorScheme.outline, RoundedCornerShape(14.dp))
                        .padding(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (isScanning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                color = colorScheme.tertiary,
                                strokeWidth = 2.5.dp
                            )
                        }
                        Text(
                            text = scanProgressText.ifEmpty { "Сканирование устройства..." },
                            color = colorScheme.onSurface,
                            fontSize = 13.sp,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.SansSerif,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (isScanning) {
                            androidx.compose.material3.TextButton(
                                onClick = onCancelScanClicked,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Text(
                                    text = "Отмена",
                                    color = Color(0xFFFF5252),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
            if (books.isEmpty()) {
                GlassEmptyState(onScanClicked = onScanClicked)
            } else {
                if (isGridView) {
                    GlassBookGrid(
                        books = books,
                        isScanning = isScanning,
                        isSelectionMode = isSelectionMode,
                        selectedSha1s = selectedSha1s,
                        onBookClicked = onBookClicked,
                        onEnterSelectionMode = onEnterSelectionMode,
                        onToggleSelection = onToggleSelection
                    )
                } else {
                    GlassBookList(
                        books = books,
                        isScanning = isScanning,
                        isSelectionMode = isSelectionMode,
                        selectedSha1s = selectedSha1s,
                        onBookClicked = onBookClicked,
                        onEnterSelectionMode = onEnterSelectionMode,
                        onToggleSelection = onToggleSelection
                    )
                }
            }
        }
    }
}

// =========================================================
// 3. ВЕРХНЯЯ СТЕКЛЯННАЯ ПЛАШКА С СЕРЕБРОМ
// =========================================================
@Composable
private fun GlassmorphicTopBar(
    title: String = "Библиотека",
    bookCount: Int,
    isSelectionMode: Boolean = false,
    selectedCount: Int = 0,
    onMenuClicked: () -> Unit,
    onScanClicked: () -> Unit,
    onSearchClicked: () -> Unit,
    onViewModeClicked: () -> Unit,
    onManualImportClicked: () -> Unit,
    onSortClicked: () -> Unit,
    onStartSelectionModeClicked: () -> Unit = {},
    onSelectAllClicked: () -> Unit = {},
    onExitSelectionMode: () -> Unit = {},
    onBatchDeleteClicked: () -> Unit = {}
) {
    val colorScheme = MaterialTheme.colorScheme

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 12.dp)
            .height(64.dp)
            .shadow(16.dp, RoundedCornerShape(20.dp), spotColor = colorScheme.outlineVariant)
            .clip(RoundedCornerShape(20.dp))
            .background(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        Color(0xFF222B40).copy(alpha = 0.8f),
                        Color(0xFF1A2234).copy(alpha = 0.7f),
                        Color(0xFF25304A).copy(alpha = 0.8f)
                    )
                )
            )
            .drawBehind {
                drawRoundRect(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            colorScheme.tertiary.copy(alpha = 0.7f),
                            colorScheme.outline.copy(alpha = 0.2f),
                            colorScheme.tertiary.copy(alpha = 0.5f)
                        )
                    ),
                    cornerRadius = CornerRadius(20.dp.toPx(), 20.dp.toPx()),
                    size = Size(size.width - 2f, size.height - 2f),
                    topLeft = Offset(1f, 1f),
                    style = Stroke(width = 1.5f)
                )
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF2A3754).copy(alpha = 0.6f))
                        .clickable {
                            if (isSelectionMode) onExitSelectionMode() else onMenuClicked()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isSelectionMode) Icons.Default.Close else Icons.Default.Menu,
                        contentDescription = if (isSelectionMode) "Отменить выбор" else "Menu",
                        tint = colorScheme.tertiary,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Column {
                    Text(
                        text = if (isSelectionMode) "Выбрано: $selectedCount" else title,
                        color = colorScheme.onSurface,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.2.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (isSelectionMode) "из $bookCount книг" else "$bookCount книг",
                        color = colorScheme.secondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            if (isSelectionMode) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GlassActionIcon(
                        imageVector = Icons.Default.DoneAll,
                        description = if (selectedCount >= bookCount && bookCount > 0) "Снять выделение" else "Выбрать все",
                        onClick = onSelectAllClicked
                    )
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(
                                if (selectedCount > 0) Color(0xFFEF4444).copy(alpha = 0.25f)
                                else Color(0xFF222C44).copy(alpha = 0.35f)
                            )
                            .clickable(enabled = selectedCount > 0) { onBatchDeleteClicked() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Удалить выбранные",
                            tint = if (selectedCount > 0) Color(0xFFFF6B6B) else colorScheme.secondary.copy(alpha = 0.4f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (bookCount > 0) {
                        GlassActionIcon(Icons.Default.Checklist, "Выбрать книги") { onStartSelectionModeClicked() }
                    }
                    GlassActionIcon(Icons.Default.Refresh, "Сканировать книги") { onScanClicked() }
                    GlassActionIcon(Icons.Default.Search, "Поиск книг") { onSearchClicked() }
                    GlassActionIcon(Icons.Default.GridView, "Смена вида") { onViewModeClicked() }
                    GlassActionIcon(Icons.Default.FolderOpen, "Ручной импорт") { onManualImportClicked() }
                    GlassActionIcon(Icons.Default.Sort, "Сортировка") { onSortClicked() }
                }
            }
        }
    }
}

@Composable
private fun GlassActionIcon(imageVector: ImageVector, description: String, onClick: () -> Unit = {}) {
    val colorScheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(Color(0xFF222C44).copy(alpha = 0.5f))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = imageVector,
            contentDescription = description,
            tint = colorScheme.tertiary.copy(alpha = 0.9f),
            modifier = Modifier.size(16.dp)
        )
    }
}

// =========================================================
// 4. СЕТКА КНИГ (3 КОЛОНКИ С ПУЛЬСИРУЮЩИМИ 3D ОБЛОЖКАМИ)
// =========================================================
@Composable
private fun GlassBookGrid(
    books: List<BookEntity>,
    isScanning: Boolean = false,
    isSelectionMode: Boolean = false,
    selectedSha1s: Set<String> = emptySet(),
    onBookClicked: (BookEntity) -> Unit,
    onEnterSelectionMode: (BookEntity) -> Unit = {},
    onToggleSelection: (BookEntity) -> Unit = {}
) {
    val uniqueBooks = remember(books) { books.distinctBy { it.sha1 } }
    val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    LaunchedEffect(isScanning, uniqueBooks.firstOrNull()?.sha1) {
        if (uniqueBooks.isNotEmpty() && !isSelectionMode) {
            gridState.scrollToItem(0)
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "cover_pulse_transition")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.03f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "cover_pulse_scale"
    )
    val glowAlpha by infiniteTransition.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.55f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "cover_glow_alpha"
    )

    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(3),
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp, top = 4.dp)
    ) {
        items(
            items = uniqueBooks,
            key = { it.sha1 }
        ) { book ->
            val isSelected = selectedSha1s.contains(book.sha1)
            GlassBookCard(
                book = book,
                pulseScale = pulseScale,
                glowAlpha = glowAlpha,
                isSelectionMode = isSelectionMode,
                isSelected = isSelected,
                onClicked = {
                    if (isSelectionMode) onToggleSelection(book) else onBookClicked(book)
                },
                onLongClicked = {
                    if (isSelectionMode) onToggleSelection(book) else onEnterSelectionMode(book)
                }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GlassBookCard(
    book: BookEntity,
    pulseScale: Float = 1.0f,
    glowAlpha: Float = 0.35f,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onClicked: () -> Unit,
    onLongClicked: () -> Unit = {}
) {
    val colorScheme = MaterialTheme.colorScheme
    val coverUri = remember(book.coverPath) {
        if (!book.coverPath.isNullOrBlank()) {
            try {
                val file = java.io.File(book.coverPath)
                if (file.exists() && file.length() > 0L) Uri.fromFile(file) else null
            } catch (e: Exception) {
                null
            }
        } else null
    }

    val glowColor = remember(book.coverGradientStart) {
        try {
            Color(android.graphics.Color.parseColor(book.coverGradientStart))
        } catch (_: Exception) {
            Color(0xFF4A6FA5)
        }
    }

    val fallbackGradient = remember(book.coverGradientStart, book.coverGradientEnd) {
        val start = try {
            Color(android.graphics.Color.parseColor(book.coverGradientStart))
        } catch (_: Exception) {
            Color(0xFF1A233A)
        }
        val end = try {
            Color(android.graphics.Color.parseColor(book.coverGradientEnd))
        } catch (_: Exception) {
            Color(0xFF0D121F)
        }
        Brush.linearGradient(listOf(start, end))
    }

    val progressFraction = remember(book.currentProgressChar, book.currentPageIndex, book.totalCharacters) {
        com.nightread.app.data.BookReadingStatus.progressFraction(book)
    }

    val initialLetter = remember(book.title) {
        book.title.trim().firstOrNull()?.uppercase() ?: "К"
    }

    Box(
        modifier = Modifier
            .height(280.dp)
            .shadow(10.dp, RoundedCornerShape(14.dp), spotColor = colorScheme.outlineVariant)
            .clip(RoundedCornerShape(14.dp))
            .background(
                brush = Brush.verticalGradient(
                    listOf(
                        Color(0xFF1E273D).copy(alpha = 0.80f),
                        Color(0xFF111827).copy(alpha = 0.90f)
                    )
                )
            )
            .combinedClickable(
                onClick = { onClicked() },
                onLongClick = { onLongClicked() }
            )
            .drawBehind {
                if (isSelectionMode && isSelected) {
                    drawRoundRect(
                        color = colorScheme.primary,
                        cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                        size = Size(size.width - 4f, size.height - 4f),
                        topLeft = Offset(2f, 2f),
                        style = Stroke(width = 3.dp.toPx())
                    )
                } else {
                    drawRoundRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                colorScheme.tertiary.copy(alpha = 0.45f),
                                colorScheme.outline.copy(alpha = 0.18f),
                                colorScheme.tertiary.copy(alpha = 0.35f)
                            )
                        ),
                        cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                        size = Size(size.width - 2f, size.height - 2f),
                        topLeft = Offset(1f, 1f),
                        style = Stroke(width = 1.2f)
                    )
                }
            }
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(195.dp)
                    .padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = pulseScale * 1.04f
                            scaleY = pulseScale * 1.04f
                            alpha = glowAlpha
                        }
                        .background(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    glowColor.copy(alpha = 0.65f),
                                    glowColor.copy(alpha = 0.15f),
                                    Color.Transparent
                                )
                            ),
                            shape = RoundedCornerShape(12.dp)
                        )
                )

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = pulseScale
                            scaleY = pulseScale
                        }
                        .shadow(8.dp, RoundedCornerShape(10.dp), spotColor = Color.Black)
                        .clip(RoundedCornerShape(10.dp))
                        .background(brush = fallbackGradient)
                        .border(
                            width = 1.dp,
                            color = Color.White.copy(alpha = 0.22f),
                            shape = RoundedCornerShape(10.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (coverUri != null) {
                        AsyncImage(
                            model = coverUri,
                            contentDescription = book.title,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Text(
                            text = initialLetter,
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(16.dp)
                            .align(Alignment.CenterStart)
                            .background(
                                brush = Brush.horizontalGradient(
                                    colors = listOf(
                                        Color(0x66000000),
                                        Color(0x22FFFFFF),
                                        Color.Transparent
                                    )
                                )
                            )
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(2.5.dp)
                            .align(Alignment.CenterEnd)
                            .background(Color.White.copy(alpha = 0.28f))
                    )

                    if (progressFraction > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .align(Alignment.BottomCenter)
                                .background(Color.Black.copy(alpha = 0.45f))
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(progressFraction)
                                    .background(colorScheme.primary)
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.Top
            ) {
                Text(
                    text = book.title.ifBlank { "Без названия" },
                    color = colorScheme.onSurface,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Start,
                    lineHeight = 14.sp
                )

                Spacer(modifier = Modifier.height(3.dp))

                Text(
                    text = book.author?.takeIf { it.isNotBlank() } ?: "Неизвестный автор",
                    color = colorScheme.secondary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Start
                )

                if (!book.series.isNullOrBlank()) {
                    Text(
                        text = book.series,
                        color = colorScheme.tertiary.copy(alpha = 0.78f),
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Start
                    )
                }
            }
        }

        if (isSelectionMode) {
            if (isSelected) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(colorScheme.primary.copy(alpha = 0.22f))
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(
                        if (isSelected) colorScheme.primary
                        else Color(0xFF0F172A).copy(alpha = 0.7f)
                    )
                    .border(
                        width = 1.5.dp,
                        color = if (isSelected) colorScheme.onPrimary else Color.White.copy(alpha = 0.85f),
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "Выбрано",
                        tint = colorScheme.onPrimary,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
    }
}

// =========================================================
// 5. ПУСТОЙ ЭКРАН В СТИЛЕ СТЕКЛОМОРФИЗМ
// =========================================================
@Composable
private fun GlassEmptyState(onScanClicked: () -> Unit) {
    val colorScheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(90.dp)
                .shadow(16.dp, CircleShape, spotColor = colorScheme.tertiary)
                .clip(CircleShape)
                .background(Color(0xFF1C2740).copy(alpha = 0.8f))
                .drawBehind {
                    drawCircle(
                        brush = Brush.linearGradient(
                            listOf(colorScheme.tertiary, colorScheme.outline)
                        ),
                        style = Stroke(width = 2f)
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.FolderOpen,
                contentDescription = null,
                tint = colorScheme.tertiary,
                modifier = Modifier.size(42.dp)
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        Text(
            text = "Библиотека пуста",
            color = colorScheme.onSurface,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "Начните сканирование устройства или добавьте файлы книг",
            color = colorScheme.secondary,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            lineHeight = 18.sp
        )

        Spacer(modifier = Modifier.height(32.dp))

        Button(
            onClick = onScanClicked,
            colors = ButtonDefaults.buttonColors(
                containerColor = colorScheme.primary
            ),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .height(50.dp)
                .width(220.dp)
                .shadow(8.dp, RoundedCornerShape(14.dp), spotColor = colorScheme.tertiary)
        ) {
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = null,
                tint = colorScheme.onPrimary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = "Сканировать",
                color = colorScheme.onPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun GlassBookList(
    books: List<BookEntity>,
    isScanning: Boolean = false,
    isSelectionMode: Boolean = false,
    selectedSha1s: Set<String> = emptySet(),
    onBookClicked: (BookEntity) -> Unit,
    onEnterSelectionMode: (BookEntity) -> Unit = {},
    onToggleSelection: (BookEntity) -> Unit = {}
) {
    val uniqueBooks = remember(books) { books.distinctBy { it.sha1 } }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(isScanning, uniqueBooks.firstOrNull()?.sha1) {
        if (uniqueBooks.isNotEmpty() && !isSelectionMode) {
            listState.scrollToItem(0)
        }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp, top = 4.dp)
    ) {
        items(
            items = uniqueBooks,
            key = { it.sha1 }
        ) { book ->
            val isSelected = selectedSha1s.contains(book.sha1)
            GlassBookRowItem(
                book = book,
                isSelectionMode = isSelectionMode,
                isSelected = isSelected,
                onClicked = {
                    if (isSelectionMode) onToggleSelection(book) else onBookClicked(book)
                },
                onLongClicked = {
                    if (isSelectionMode) onToggleSelection(book) else onEnterSelectionMode(book)
                }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GlassBookRowItem(
    book: BookEntity,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onClicked: () -> Unit,
    onLongClicked: () -> Unit = {}
) {
    val colorScheme = MaterialTheme.colorScheme
    val coverUri = remember(book.coverPath) {
        if (!book.coverPath.isNullOrBlank()) {
            try {
                val file = java.io.File(book.coverPath)
                if (file.exists() && file.length() > 0L) Uri.fromFile(file) else null
            } catch (e: Exception) {
                null
            }
        } else null
    }

    val progress = com.nightread.app.data.BookReadingStatus.progressFraction(book)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(88.dp)
            .shadow(8.dp, RoundedCornerShape(14.dp), spotColor = colorScheme.outlineVariant)
            .clip(RoundedCornerShape(14.dp))
            .background(
                brush = Brush.horizontalGradient(
                    listOf(
                        if (isSelectionMode && isSelected) colorScheme.primary.copy(alpha = 0.25f) else Color(0xFF202A42).copy(alpha = 0.8f),
                        if (isSelectionMode && isSelected) colorScheme.primary.copy(alpha = 0.14f) else Color(0xFF131A2B).copy(alpha = 0.9f)
                    )
                )
            )
            .combinedClickable(
                onClick = { onClicked() },
                onLongClick = { onLongClicked() }
            )
            .border(
                width = if (isSelectionMode && isSelected) 2.dp else 1.dp,
                color = if (isSelectionMode && isSelected) colorScheme.primary else colorScheme.outline.copy(alpha = 0.3f),
                shape = RoundedCornerShape(14.dp)
            )
            .padding(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(52.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF2E3B55))
            ) {
                if (coverUri != null) {
                    coil.compose.AsyncImage(
                        model = coverUri,
                        contentDescription = book.title,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Book,
                            contentDescription = null,
                            tint = colorScheme.tertiary.copy(alpha = 0.6f),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = book.title.ifEmpty { "Без названия" },
                    color = colorScheme.onSurface,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = book.author?.ifEmpty { "Неизвестный автор" } ?: "Неизвестный автор",
                    color = colorScheme.secondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = colorScheme.primary,
                    trackColor = colorScheme.surfaceVariant
                )
            }

            if (isSelectionMode) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(
                            if (isSelected) colorScheme.primary
                            else Color(0xFF0F172A).copy(alpha = 0.7f)
                        )
                        .border(
                            width = 1.5.dp,
                            color = if (isSelected) colorScheme.onPrimary else Color.White.copy(alpha = 0.85f),
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Выбрано",
                            tint = colorScheme.onPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }
    }
}