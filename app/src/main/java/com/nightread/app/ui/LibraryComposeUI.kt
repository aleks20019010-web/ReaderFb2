package com.nightread.app.ui

import android.net.Uri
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
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.nightread.app.R
import com.nightread.app.data.BookEntity
import com.nightread.app.data.BookReadingStatus
import com.nightread.app.data.CoverUriCache
import com.nightread.app.data.LibraryDisplayItem

@Composable
private fun rememberVerifiedCoverUri(coverPath: String?): Uri? {
    val cachedInitial = remember(coverPath) { CoverUriCache.peekValidUri(coverPath) }
    val uriState = produceState<Uri?>(initialValue = cachedInitial, key1 = coverPath) {
        if (coverPath.isNullOrBlank()) {
            value = null
            return@produceState
        }
        if (CoverUriCache.hasFreshResult(coverPath)) {
            value = CoverUriCache.peekValidUri(coverPath)
            return@produceState
        }
        val resolved = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            CoverUriCache.resolveOnIo(coverPath)
        }
        value = resolved
    }
    return uriState.value
}

// =========================================================
// 1. ГЛАВНАЯ ТОЧКА ВХОДА (МАТЕРИАЛ 3 СТЕКЛОМОРФИЗМ)
// =========================================================
@Composable
fun LibraryComposeUI(
    books: List<BookEntity>,
    headerTitle: String = "Библиотека",
    sortOption: String = "",
    isScanning: Boolean = false,
    scanProgressText: String = "",
    isGridView: Boolean = true,
    isSearchActive: Boolean = false,
    searchQuery: String = "",
    isSelectionMode: Boolean = false,
    selectedSha1s: Set<String> = emptySet(),
    displayItems: List<LibraryDisplayItem> = books.map { LibraryDisplayItem.SingleBook(it) },
    isSeriesGroupingEnabled: Boolean = false,
    onToggleSeriesGrouping: () -> Unit = {},
    shelfFilters: List<Pair<String, String>> = emptyList(),
    selectedShelfFilter: String = "__all__",
    onShelfFilterSelected: (String) -> Unit = {},
    allSelectedFavorite: Boolean = false,
    allSelectedWantToRead: Boolean = false,
    onBatchShelvesClicked: () -> Unit = {},
    onBatchStatusClicked: () -> Unit = {},
    onBatchFavoriteClicked: () -> Unit = {},
    onBatchWantToReadClicked: () -> Unit = {},
    onSearchQueryChanged: (String) -> Unit = {},
    onSearchActiveChanged: (Boolean) -> Unit = {},
    onGlobalSearchClicked: () -> Unit = {},
    onScanClicked: () -> Unit,
    onSearchClicked: () -> Unit = {},
    onViewModeClicked: () -> Unit = {},
    onManualImportClicked: () -> Unit = {},
    onSortClicked: () -> Unit = {},
    onCancelScanClicked: () -> Unit = {},
    onMenuClicked: () -> Unit,
    onBookClicked: (BookEntity) -> Unit,
    onSeriesClicked: (LibraryDisplayItem.SeriesGroup) -> Unit = {},
    onStartSelectionModeClicked: () -> Unit = {},
    onEnterSelectionMode: (BookEntity) -> Unit = {},
    onToggleSelection: (BookEntity) -> Unit = {},
    onEnterSeriesSelectionMode: (LibraryDisplayItem.SeriesGroup) -> Unit = {},
    onToggleSeriesSelection: (LibraryDisplayItem.SeriesGroup) -> Unit = {},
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
                isSeriesGroupingEnabled = isSeriesGroupingEnabled,
                isGridView = isGridView,
                onToggleSeriesGrouping = onToggleSeriesGrouping,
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
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = Color(0xFFE5C07B)) },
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(colorScheme.surface.copy(alpha = 0.85f))
                            .border(1.dp, Color(0x55E5C07B), RoundedCornerShape(999.dp))
                            .clickable { onGlobalSearchClicked() }
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = Color(0xFFE5C07B),
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Поиск по всем книгам, заметкам и закладкам",
                            color = colorScheme.onSurface,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            if (visibleBanner && (isScanning || scanProgressText.isNotEmpty())) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(colorScheme.surface.copy(alpha = 0.85f))
                        .border(1.dp, Color(0xFFE5C07B).copy(alpha = 0.45f), RoundedCornerShape(14.dp))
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
                                color = Color(0xFFE5C07B),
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
            if (isSelectionMode) {
                SelectionBatchActionsBar(
                    selectedCount = selectedSha1s.size,
                    allSelectedFavorite = allSelectedFavorite,
                    allSelectedWantToRead = allSelectedWantToRead,
                    onBatchShelvesClicked = onBatchShelvesClicked,
                    onBatchStatusClicked = onBatchStatusClicked,
                    onBatchFavoriteClicked = onBatchFavoriteClicked,
                    onBatchWantToReadClicked = onBatchWantToReadClicked,
                    onBatchDeleteClicked = onBatchDeleteClicked
                )
            } else if (shelfFilters.size > 1) {
                ShelfFilterBar(
                    filters = shelfFilters,
                    selectedKey = selectedShelfFilter,
                    onFilterSelected = onShelfFilterSelected
                )
            }

            if (displayItems.isEmpty()) {
                val isShelfFiltered = shelfFilters.size > 1 && selectedShelfFilter != "__all__"
                GlassEmptyState(
                    isShelfFiltered = isShelfFiltered,
                    onResetShelfFilter = { onShelfFilterSelected("__all__") },
                    onScanClicked = onScanClicked
                )
            } else {
                val scrollResetKey = "$sortOption|$selectedShelfFilter|$isSeriesGroupingEnabled"
                if (isGridView) {
                    GlassBookGrid(
                        displayItems = displayItems,
                        scrollResetKey = scrollResetKey,
                        isSelectionMode = isSelectionMode,
                        selectedSha1s = selectedSha1s,
                        onBookClicked = onBookClicked,
                        onSeriesClicked = onSeriesClicked,
                        onEnterSelectionMode = onEnterSelectionMode,
                        onToggleSelection = onToggleSelection,
                        onEnterSeriesSelectionMode = onEnterSeriesSelectionMode,
                        onToggleSeriesSelection = onToggleSeriesSelection
                    )
                } else {
                    GlassBookList(
                        displayItems = displayItems,
                        scrollResetKey = scrollResetKey,
                        isSelectionMode = isSelectionMode,
                        selectedSha1s = selectedSha1s,
                        onBookClicked = onBookClicked,
                        onSeriesClicked = onSeriesClicked,
                        onEnterSelectionMode = onEnterSelectionMode,
                        onToggleSelection = onToggleSelection,
                        onEnterSeriesSelectionMode = onEnterSeriesSelectionMode,
                        onToggleSeriesSelection = onToggleSeriesSelection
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
    isSeriesGroupingEnabled: Boolean = false,
    isGridView: Boolean = true,
    onToggleSeriesGrouping: () -> Unit = {},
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
    val goldAccent = Color(0xFFE5C07B)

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
                            goldAccent.copy(alpha = 0.72f),
                            colorScheme.outline.copy(alpha = 0.25f),
                            colorScheme.tertiary.copy(alpha = 0.45f)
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
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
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
                        tint = goldAccent,
                        modifier = Modifier.size(19.dp)
                    )
                }

                Spacer(modifier = Modifier.width(6.dp))

                Column {
                    Text(
                        text = if (isSelectionMode) "Выбрано: $selectedCount" else title,
                        color = colorScheme.onSurface,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.1.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (isSelectionMode) "из $bookCount книг" else "$bookCount книг",
                        color = goldAccent.copy(alpha = 0.85f),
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
                        isActive = selectedCount >= bookCount && bookCount > 0,
                        onClick = onSelectAllClicked
                    )
                    Box(
                        modifier = Modifier
                            .size(30.dp)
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
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    if (bookCount > 0) {
                        GlassActionIcon(
                            imageVector = Icons.Default.Checklist,
                            description = "Выбрать книги",
                            onClick = onStartSelectionModeClicked
                        )
                    }
                    GlassActionIcon(
                        imageVector = Icons.Default.CollectionsBookmark,
                        description = stringResource(R.string.library_group_series_toggle),
                        isActive = isSeriesGroupingEnabled,
                        activeTint = goldAccent,
                        onClick = onToggleSeriesGrouping
                    )
                    GlassActionIcon(Icons.Default.Refresh, "Сканировать книги") { onScanClicked() }
                    GlassActionIcon(
                        imageVector = Icons.Default.Search,
                        description = "Поиск книг",
                        idleTint = goldAccent.copy(alpha = 0.92f),
                        onClick = onSearchClicked
                    )
                    GlassActionIcon(
                        imageVector = if (isGridView) Icons.Default.ViewAgenda else Icons.Default.GridView,
                        description = "Смена вида",
                        onClick = onViewModeClicked
                    )
                    GlassActionIcon(Icons.Default.FolderOpen, "Ручной импорт") { onManualImportClicked() }
                    GlassActionIcon(Icons.Default.Sort, "Сортировка") { onSortClicked() }
                }
            }
        }
    }
}

@Composable
private fun GlassActionIcon(
    imageVector: ImageVector,
    description: String,
    isActive: Boolean = false,
    activeTint: Color = Color(0xFFE5C07B),
    idleTint: Color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.9f),
    onClick: () -> Unit = {}
) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(
                if (isActive) activeTint.copy(alpha = 0.22f)
                else Color(0xFF222C44).copy(alpha = 0.5f)
            )
            .then(
                if (isActive) {
                    Modifier.border(1.dp, activeTint.copy(alpha = 0.75f), CircleShape)
                } else {
                    Modifier
                }
            )
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = imageVector,
            contentDescription = description,
            tint = if (isActive) activeTint else idleTint,
            modifier = Modifier.size(15.dp)
        )
    }
}

@Composable
internal fun SelectionBatchActionsBar(
    selectedCount: Int,
    allSelectedFavorite: Boolean,
    allSelectedWantToRead: Boolean,
    onBatchShelvesClicked: () -> Unit,
    onBatchStatusClicked: () -> Unit,
    onBatchFavoriteClicked: () -> Unit,
    onBatchWantToReadClicked: () -> Unit,
    onBatchDeleteClicked: () -> Unit
) {
    val enabled = selectedCount > 0
    val goldAccent = Color(0xFFE5C07B)
    val dangerAccent = Color(0xFFFF6B6B)

    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 14.dp)
    ) {
        item {
            BatchActionPill(
                icon = Icons.Default.Bookmarks,
                label = stringResource(R.string.batch_action_shelves),
                enabled = enabled,
                tint = goldAccent,
                isHighlighted = false,
                onClick = onBatchShelvesClicked
            )
        }
        item {
            BatchActionPill(
                icon = Icons.Default.TaskAlt,
                label = stringResource(R.string.batch_action_status),
                enabled = enabled,
                tint = goldAccent,
                isHighlighted = false,
                onClick = onBatchStatusClicked
            )
        }
        item {
            BatchActionPill(
                icon = if (allSelectedFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                label = stringResource(R.string.shelf_favorite),
                enabled = enabled,
                tint = goldAccent,
                isHighlighted = enabled && allSelectedFavorite,
                onClick = onBatchFavoriteClicked
            )
        }
        item {
            BatchActionPill(
                icon = if (allSelectedWantToRead) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                label = stringResource(R.string.shelf_want_to_read),
                enabled = enabled,
                tint = goldAccent,
                isHighlighted = enabled && allSelectedWantToRead,
                onClick = onBatchWantToReadClicked
            )
        }
        item {
            BatchActionPill(
                icon = Icons.Default.Delete,
                label = stringResource(R.string.batch_action_delete),
                enabled = enabled,
                tint = dangerAccent,
                isHighlighted = false,
                onClick = onBatchDeleteClicked
            )
        }
    }
}

@Composable
private fun BatchActionPill(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    tint: Color,
    isHighlighted: Boolean,
    onClick: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val contentAlpha = if (enabled) 1f else 0.42f
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(
                when {
                    !enabled -> Color(0xFF1A2234).copy(alpha = 0.45f)
                    isHighlighted -> tint.copy(alpha = 0.22f)
                    else -> Color(0xFF1A2234).copy(alpha = 0.84f)
                }
            )
            .border(
                width = 1.dp,
                color = when {
                    !enabled -> colorScheme.outline.copy(alpha = 0.18f)
                    isHighlighted -> tint.copy(alpha = 0.88f)
                    else -> tint.copy(alpha = 0.36f)
                },
                shape = RoundedCornerShape(16.dp)
            )
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint.copy(alpha = contentAlpha),
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = label,
            color = (if (isHighlighted || tint == Color(0xFFFF6B6B)) tint else colorScheme.onSurface).copy(alpha = contentAlpha),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

// =========================================================
// 4. СЕТКА КНИГ (3 КОЛОНКИ С ПУЛЬСИРУЮЩИМИ 3D ОБЛОЖКАМИ)
// =========================================================
@Composable
private fun GlassBookGrid(
    displayItems: List<LibraryDisplayItem>,
    scrollResetKey: String = "",
    isSelectionMode: Boolean = false,
    selectedSha1s: Set<String> = emptySet(),
    onBookClicked: (BookEntity) -> Unit,
    onSeriesClicked: (LibraryDisplayItem.SeriesGroup) -> Unit = {},
    onEnterSelectionMode: (BookEntity) -> Unit = {},
    onToggleSelection: (BookEntity) -> Unit = {},
    onEnterSeriesSelectionMode: (LibraryDisplayItem.SeriesGroup) -> Unit = {},
    onToggleSeriesSelection: (LibraryDisplayItem.SeriesGroup) -> Unit = {}
) {
    val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    var lastResetKey by remember { mutableStateOf(scrollResetKey) }
    LaunchedEffect(scrollResetKey) {
        if (scrollResetKey != lastResetKey) {
            lastResetKey = scrollResetKey
            if (displayItems.isNotEmpty() && !isSelectionMode) {
                gridState.scrollToItem(0)
            }
        }
    }

    val pulsePhaseState = rememberCoverPulsePhase()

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
            items = displayItems,
            key = { it.stableKey }
        ) { item ->
            when (item) {
                is LibraryDisplayItem.SingleBook -> {
                    val book = item.book
                    val isSelected = selectedSha1s.contains(book.sha1)
                    GlassBookCard(
                        book = book,
                        pulsePhaseProvider = { pulsePhaseState.value },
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
                is LibraryDisplayItem.SeriesGroup -> {
                    GlassSeriesCard(
                        group = item,
                        pulsePhaseProvider = { pulsePhaseState.value },
                        isSelectionMode = isSelectionMode,
                        selectedSha1s = selectedSha1s,
                        onClicked = {
                            if (isSelectionMode) onToggleSeriesSelection(item) else onSeriesClicked(item)
                        },
                        onLongClicked = {
                            if (isSelectionMode) onToggleSeriesSelection(item) else onEnterSeriesSelectionMode(item)
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun GlassBookCard(
    book: BookEntity,
    pulseScale: Float = 1.0f,
    glowAlpha: Float = 0.35f,
    glintProgress: Float = -1f,
    pulsePhaseProvider: (() -> Float)? = null,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onClicked: () -> Unit,
    onLongClicked: () -> Unit = {}
) {
    val colorScheme = MaterialTheme.colorScheme
    val coverUri = rememberVerifiedCoverUri(book.coverPath)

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

    val goldAccent = Color(0xFFE5C07B)
    val progressFraction = remember(book.currentProgressChar, book.currentPageIndex, book.totalCharacters) {
        BookReadingStatus.progressFraction(book)
    }
    val isFinished = remember(book.currentProgressChar, book.currentPageIndex, book.totalCharacters) {
        BookReadingStatus.isFinished(book)
    }
    val isReading = remember(book.currentProgressChar, book.currentPageIndex, book.totalCharacters) {
        BookReadingStatus.isReading(book)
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
                when {
                    isSelectionMode && isSelected -> {
                        drawRoundRect(
                            color = colorScheme.primary,
                            cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                            size = Size(size.width - 4f, size.height - 4f),
                            topLeft = Offset(2f, 2f),
                            style = Stroke(width = 3.dp.toPx())
                        )
                    }
                    isReading -> {
                        drawRoundRect(
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    goldAccent.copy(alpha = 0.70f),
                                    colorScheme.outline.copy(alpha = 0.20f),
                                    goldAccent.copy(alpha = 0.45f)
                                )
                            ),
                            cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                            size = Size(size.width - 2f, size.height - 2f),
                            topLeft = Offset(1f, 1f),
                            style = Stroke(width = 1.6f)
                        )
                    }
                    isFinished -> {
                        drawRoundRect(
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    goldAccent.copy(alpha = 0.42f),
                                    colorScheme.outline.copy(alpha = 0.16f),
                                    goldAccent.copy(alpha = 0.28f)
                                )
                            ),
                            cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                            size = Size(size.width - 2f, size.height - 2f),
                            topLeft = Offset(1f, 1f),
                            style = Stroke(width = 1.3f)
                        )
                    }
                    else -> {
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
                            val phase = pulsePhaseProvider?.invoke()
                            val currentScale = if (phase != null) CoverPulseEffect.pulseScale(phase) else pulseScale
                            val currentAlpha = if (phase != null) CoverPulseEffect.glowAlpha(phase) else glowAlpha
                            scaleX = currentScale * 1.04f
                            scaleY = currentScale * 1.04f
                            alpha = currentAlpha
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
                            val phase = pulsePhaseProvider?.invoke()
                            val currentScale = if (phase != null) CoverPulseEffect.pulseScale(phase) else pulseScale
                            scaleX = currentScale
                            scaleY = currentScale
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
                            color = goldAccent.copy(alpha = 0.92f),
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
                            .background(
                                if (isReading || isFinished) goldAccent.copy(alpha = 0.28f)
                                else Color.White.copy(alpha = 0.28f)
                            )
                    )

                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .drawBehind {
                                val phase = pulsePhaseProvider?.invoke()
                                val progress = if (phase != null) {
                                    CoverPulseEffect.glintProgress(phase)
                                } else {
                                    glintProgress
                                }
                                drawCoverPeakGlint(
                                    progress = progress,
                                    tint = if (isReading) Color(0xFFFFE7B3) else Color(0xFFFFF6E3)
                                )
                            }
                    )

                    if (book.isFavorite) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(5.dp)
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(Color(0xBF0F172A))
                                .border(0.8.dp, goldAccent.copy(alpha = 0.6f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Star,
                                contentDescription = null,
                                tint = goldAccent,
                                modifier = Modifier.size(11.dp)
                            )
                        }
                    }

                    if (isFinished && !isSelectionMode) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(5.dp)
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(goldAccent),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                tint = Color(0xFF12141A),
                                modifier = Modifier.size(11.dp)
                            )
                        }
                    }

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
                        color = goldAccent.copy(alpha = 0.85f),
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GlassSeriesCard(
    group: LibraryDisplayItem.SeriesGroup,
    pulseScale: Float = 1.0f,
    glowAlpha: Float = 0.35f,
    glintProgress: Float = -1f,
    pulsePhaseProvider: (() -> Float)? = null,
    isSelectionMode: Boolean = false,
    selectedSha1s: Set<String> = emptySet(),
    onClicked: () -> Unit,
    onLongClicked: () -> Unit = {}
) {
    val colorScheme = MaterialTheme.colorScheme
    val goldAccent = Color(0xFFE5C07B)
    val leadBook = group.leadBook
    val coverUri = rememberVerifiedCoverUri(leadBook.coverPath)
    val secondaryCoverUri = rememberVerifiedCoverUri(group.stackCoverPaths.getOrNull(1))

    val glowColor = remember(leadBook.coverGradientStart) {
        try {
            Color(android.graphics.Color.parseColor(leadBook.coverGradientStart))
        } catch (_: Exception) {
            Color(0xFF4A6FA5)
        }
    }

    val fallbackGradient = remember(leadBook.coverGradientStart, leadBook.coverGradientEnd) {
        val start = try {
            Color(android.graphics.Color.parseColor(leadBook.coverGradientStart))
        } catch (_: Exception) {
            Color(0xFF1A233A)
        }
        val end = try {
            Color(android.graphics.Color.parseColor(leadBook.coverGradientEnd))
        } catch (_: Exception) {
            Color(0xFF0D121F)
        }
        Brush.linearGradient(listOf(start, end))
    }

    val seriesProgress = remember(group.books) {
        if (group.books.isEmpty()) 0f
        else group.books.map { BookReadingStatus.progressFraction(it) }.average().toFloat().coerceIn(0f, 1f)
    }

    val selectedCount = remember(group.books, selectedSha1s) {
        group.books.count { it.sha1 in selectedSha1s }
    }
    val allSelected = selectedCount == group.books.size && group.books.isNotEmpty()
    val partialSelected = selectedCount in 1 until group.books.size

    Box(
        modifier = Modifier
            .height(280.dp)
            .shadow(10.dp, RoundedCornerShape(14.dp), spotColor = colorScheme.outlineVariant)
            .clip(RoundedCornerShape(14.dp))
            .background(
                brush = Brush.verticalGradient(
                    listOf(
                        Color(0xFF212B44).copy(alpha = 0.86f),
                        Color(0xFF12192A).copy(alpha = 0.94f)
                    )
                )
            )
            .combinedClickable(
                onClick = onClicked,
                onLongClick = onLongClicked
            )
            .drawBehind {
                if (isSelectionMode && (allSelected || partialSelected)) {
                    drawRoundRect(
                        color = if (allSelected) colorScheme.primary else goldAccent,
                        cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                        size = Size(size.width - 4f, size.height - 4f),
                        topLeft = Offset(2f, 2f),
                        style = Stroke(width = 3.dp.toPx())
                    )
                } else {
                    drawRoundRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                goldAccent.copy(alpha = 0.55f),
                                colorScheme.outline.copy(alpha = 0.22f),
                                goldAccent.copy(alpha = 0.35f)
                            )
                        ),
                        cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                        size = Size(size.width - 2f, size.height - 2f),
                        topLeft = Offset(1f, 1f),
                        style = Stroke(width = 1.4f)
                    )
                }
            }
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(195.dp)
                    .padding(start = 10.dp, end = 12.dp, top = 12.dp, bottom = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val phase = pulsePhaseProvider?.invoke()
                            val currentScale = if (phase != null) CoverPulseEffect.pulseScale(phase) else pulseScale
                            val currentAlpha = if (phase != null) CoverPulseEffect.glowAlpha(phase) else glowAlpha
                            scaleX = currentScale * 1.03f
                            scaleY = currentScale * 1.03f
                            alpha = currentAlpha
                        }
                        .background(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    glowColor.copy(alpha = 0.6f),
                                    glowColor.copy(alpha = 0.12f),
                                    Color.Transparent
                                )
                            ),
                            shape = RoundedCornerShape(12.dp)
                        )
                )

                // Back stacked card 2
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 7.dp, bottom = 7.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF28344E).copy(alpha = 0.85f))
                        .border(1.dp, goldAccent.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                )

                // Back stacked card 1
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 3.dp, end = 3.dp, top = 3.dp, bottom = 3.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF1E283F))
                        .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(10.dp))
                ) {
                    if (secondaryCoverUri != null) {
                        AsyncImage(
                            model = secondaryCoverUri,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                            alpha = 0.55f
                        )
                    }
                }

                // Front lead cover
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 6.dp, end = 6.dp)
                        .graphicsLayer {
                            val phase = pulsePhaseProvider?.invoke()
                            val currentScale = if (phase != null) CoverPulseEffect.pulseScale(phase) else pulseScale
                            scaleX = currentScale
                            scaleY = currentScale
                        }
                        .shadow(8.dp, RoundedCornerShape(10.dp), spotColor = Color.Black)
                        .clip(RoundedCornerShape(10.dp))
                        .background(brush = fallbackGradient)
                        .border(1.dp, goldAccent.copy(alpha = 0.55f), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    if (coverUri != null) {
                        AsyncImage(
                            model = coverUri,
                            contentDescription = group.seriesName,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Text(
                            text = group.seriesName.trim().firstOrNull()?.uppercase() ?: "С",
                            color = goldAccent.copy(alpha = 0.9f),
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .drawBehind {
                                val phase = pulsePhaseProvider?.invoke()
                                val progress = if (phase != null) {
                                    CoverPulseEffect.glintProgress(phase)
                                } else {
                                    glintProgress
                                }
                                drawCoverPeakGlint(progress, tint = Color(0xFFFFF6E3))
                            }
                    )

                    if (seriesProgress > 0f) {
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
                                    .fillMaxWidth(seriesProgress)
                                    .background(goldAccent)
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
                    text = group.seriesName,
                    color = colorScheme.onSurface,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 14.sp
                )
                Spacer(modifier = Modifier.height(2.dp))
                if (!group.commonAuthor.isNullOrBlank()) {
                    Text(
                        text = group.commonAuthor,
                        color = colorScheme.secondary,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = stringResource(
                        R.string.library_series_card_subtitle,
                        group.finishedCount,
                        group.books.size
                    ),
                    color = goldAccent.copy(alpha = 0.92f),
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (isSelectionMode) {
            if (allSelected || partialSelected) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(
                            (if (allSelected) colorScheme.primary else goldAccent).copy(alpha = 0.20f)
                        )
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            allSelected -> colorScheme.primary
                            partialSelected -> goldAccent
                            else -> Color(0xFF0F172A).copy(alpha = 0.72f)
                        }
                    )
                    .border(
                        width = 1.5.dp,
                        color = if (allSelected || partialSelected) colorScheme.onPrimary else Color.White.copy(alpha = 0.85f),
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                when {
                    allSelected -> Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "Выбрано",
                        tint = colorScheme.onPrimary,
                        modifier = Modifier.size(15.dp)
                    )
                    partialSelected -> Icon(
                        imageVector = Icons.Default.Remove,
                        contentDescription = "Частично выбрано",
                        tint = Color(0xFF0F172A),
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ShelfFilterBar(
    filters: List<Pair<String, String>>,
    selectedKey: String,
    onFilterSelected: (String) -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val goldAccent = Color(0xFFE5C07B)
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 14.dp)
    ) {
        items(
            items = filters,
            key = { it.first }
        ) { (key, label) ->
            val isSelected = key == selectedKey
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        if (isSelected) goldAccent.copy(alpha = 0.20f)
                        else Color(0xFF1A2234).copy(alpha = 0.72f)
                    )
                    .border(
                        width = 1.dp,
                        color = if (isSelected) goldAccent.copy(alpha = 0.85f)
                        else colorScheme.outline.copy(alpha = 0.30f),
                        shape = RoundedCornerShape(16.dp)
                    )
                    .clickable { onFilterSelected(key) }
                    .padding(horizontal = 13.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    color = if (isSelected) goldAccent else colorScheme.onSurface.copy(alpha = 0.82f),
                    fontSize = 12.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// =========================================================
// 5. ПУСТОЙ ЭКРАН В СТИЛЕ СТЕКЛОМОРФИЗМ
// =========================================================
@Composable
private fun GlassEmptyState(
    isShelfFiltered: Boolean = false,
    onResetShelfFilter: () -> Unit = {},
    onScanClicked: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val goldAccent = Color(0xFFE5C07B)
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
                .shadow(16.dp, CircleShape, spotColor = goldAccent)
                .clip(CircleShape)
                .background(Color(0xFF1C2740).copy(alpha = 0.8f))
                .drawBehind {
                    drawCircle(
                        brush = Brush.linearGradient(
                            listOf(goldAccent, colorScheme.outline)
                        ),
                        style = Stroke(width = 2f)
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isShelfFiltered) Icons.Default.FilterList else Icons.Default.FolderOpen,
                contentDescription = null,
                tint = goldAccent,
                modifier = Modifier.size(42.dp)
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        Text(
            text = if (isShelfFiltered) {
                androidx.compose.ui.res.stringResource(com.nightread.app.R.string.shelf_empty_title)
            } else {
                "Библиотека пуста"
            },
            color = colorScheme.onSurface,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = if (isShelfFiltered) {
                androidx.compose.ui.res.stringResource(com.nightread.app.R.string.shelf_empty_subtitle)
            } else {
                "Начните сканирование устройства или добавьте файлы книг"
            },
            color = colorScheme.secondary,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            lineHeight = 18.sp
        )

        Spacer(modifier = Modifier.height(32.dp))

        Button(
            onClick = if (isShelfFiltered) onResetShelfFilter else onScanClicked,
            colors = ButtonDefaults.buttonColors(
                containerColor = colorScheme.primary
            ),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .height(50.dp)
                .width(220.dp)
                .shadow(8.dp, RoundedCornerShape(14.dp), spotColor = goldAccent)
        ) {
            Icon(
                imageVector = if (isShelfFiltered) Icons.Default.DoneAll else Icons.Default.Refresh,
                contentDescription = null,
                tint = colorScheme.onPrimary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = if (isShelfFiltered) {
                    androidx.compose.ui.res.stringResource(com.nightread.app.R.string.shelf_show_all_button)
                } else {
                    "Сканировать"
                },
                color = colorScheme.onPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun GlassBookList(
    displayItems: List<LibraryDisplayItem>,
    scrollResetKey: String = "",
    isSelectionMode: Boolean = false,
    selectedSha1s: Set<String> = emptySet(),
    onBookClicked: (BookEntity) -> Unit,
    onSeriesClicked: (LibraryDisplayItem.SeriesGroup) -> Unit = {},
    onEnterSelectionMode: (BookEntity) -> Unit = {},
    onToggleSelection: (BookEntity) -> Unit = {},
    onEnterSeriesSelectionMode: (LibraryDisplayItem.SeriesGroup) -> Unit = {},
    onToggleSeriesSelection: (LibraryDisplayItem.SeriesGroup) -> Unit = {}
) {
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    var lastResetKey by remember { mutableStateOf(scrollResetKey) }
    LaunchedEffect(scrollResetKey) {
        if (scrollResetKey != lastResetKey) {
            lastResetKey = scrollResetKey
            if (displayItems.isNotEmpty() && !isSelectionMode) {
                listState.scrollToItem(0)
            }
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
            items = displayItems,
            key = { it.stableKey }
        ) { item ->
            when (item) {
                is LibraryDisplayItem.SingleBook -> {
                    val book = item.book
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
                is LibraryDisplayItem.SeriesGroup -> {
                    GlassSeriesRowItem(
                        group = item,
                        isSelectionMode = isSelectionMode,
                        selectedSha1s = selectedSha1s,
                        onClicked = {
                            if (isSelectionMode) onToggleSeriesSelection(item) else onSeriesClicked(item)
                        },
                        onLongClicked = {
                            if (isSelectionMode) onToggleSeriesSelection(item) else onEnterSeriesSelectionMode(item)
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun GlassBookRowItem(
    book: BookEntity,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onClicked: () -> Unit,
    onLongClicked: () -> Unit = {}
) {
    val colorScheme = MaterialTheme.colorScheme
    val coverUri = rememberVerifiedCoverUri(book.coverPath)

    val goldAccent = Color(0xFFE5C07B)
    val progress = BookReadingStatus.progressFraction(book)
    val isFinished = BookReadingStatus.isFinished(book)
    val isReading = BookReadingStatus.isReading(book)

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
                width = when {
                    isSelectionMode && isSelected -> 2.dp
                    isReading -> 1.2.dp
                    else -> 1.dp
                },
                color = when {
                    isSelectionMode && isSelected -> colorScheme.primary
                    isReading -> goldAccent.copy(alpha = 0.60f)
                    isFinished -> goldAccent.copy(alpha = 0.35f)
                    else -> colorScheme.outline.copy(alpha = 0.3f)
                },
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
                            tint = goldAccent.copy(alpha = 0.78f),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                if (book.isFavorite) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(3.dp)
                            .size(15.dp)
                            .clip(CircleShape)
                            .background(Color(0xBF0F172A))
                            .border(0.7.dp, goldAccent.copy(alpha = 0.65f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = null,
                            tint = goldAccent,
                            modifier = Modifier.size(9.dp)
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
            } else if (isFinished) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(goldAccent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        tint = Color(0xFF12141A),
                        modifier = Modifier.size(12.dp)
                    )
                }
            } else if (isReading && progress > 0f) {
                Text(
                    text = "${(progress * 100).toInt().coerceIn(1, 99)}%",
                    color = goldAccent.copy(alpha = 0.92f),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GlassSeriesRowItem(
    group: LibraryDisplayItem.SeriesGroup,
    isSelectionMode: Boolean = false,
    selectedSha1s: Set<String> = emptySet(),
    onClicked: () -> Unit,
    onLongClicked: () -> Unit = {}
) {
    val colorScheme = MaterialTheme.colorScheme
    val goldAccent = Color(0xFFE5C07B)
    val leadBook = group.leadBook
    val coverUri = rememberVerifiedCoverUri(leadBook.coverPath)
    val seriesProgress = remember(group.books) {
        if (group.books.isEmpty()) 0f
        else group.books.map { BookReadingStatus.progressFraction(it) }.average().toFloat().coerceIn(0f, 1f)
    }
    val selectedCount = remember(group.books, selectedSha1s) {
        group.books.count { it.sha1 in selectedSha1s }
    }
    val allSelected = selectedCount == group.books.size && group.books.isNotEmpty()
    val partialSelected = selectedCount in 1 until group.books.size

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(92.dp)
            .shadow(8.dp, RoundedCornerShape(14.dp), spotColor = colorScheme.outlineVariant)
            .clip(RoundedCornerShape(14.dp))
            .background(
                brush = Brush.horizontalGradient(
                    listOf(
                        if (isSelectionMode && (allSelected || partialSelected)) colorScheme.primary.copy(alpha = 0.24f) else Color(0xFF222D47).copy(alpha = 0.85f),
                        if (isSelectionMode && (allSelected || partialSelected)) colorScheme.primary.copy(alpha = 0.14f) else Color(0xFF131A2B).copy(alpha = 0.92f)
                    )
                )
            )
            .combinedClickable(
                onClick = onClicked,
                onLongClick = onLongClicked
            )
            .border(
                width = if (isSelectionMode && (allSelected || partialSelected)) 2.dp else 1.dp,
                color = when {
                    isSelectionMode && allSelected -> colorScheme.primary
                    isSelectionMode && partialSelected -> goldAccent
                    else -> goldAccent.copy(alpha = 0.35f)
                },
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
                    .width(56.dp)
                    .fillMaxHeight()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 5.dp, bottom = 4.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF33415E))
                        .border(0.8.dp, goldAccent.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(end = 5.dp, top = 4.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF2E3B55))
                        .border(1.dp, goldAccent.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                ) {
                    if (coverUri != null) {
                        AsyncImage(
                            model = coverUri,
                            contentDescription = group.seriesName,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.CollectionsBookmark,
                                contentDescription = null,
                                tint = goldAccent.copy(alpha = 0.8f),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = group.seriesName,
                    color = colorScheme.onSurface,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = buildString {
                        if (!group.commonAuthor.isNullOrBlank()) {
                            append(group.commonAuthor)
                            append(" • ")
                        }
                        append(
                            stringResource(
                                R.string.library_series_card_subtitle,
                                group.finishedCount,
                                group.books.size
                            )
                        )
                    },
                    color = goldAccent.copy(alpha = 0.9f),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { seriesProgress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = goldAccent,
                    trackColor = colorScheme.surfaceVariant
                )
            }

            if (isSelectionMode) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                allSelected -> colorScheme.primary
                                partialSelected -> goldAccent
                                else -> Color(0xFF0F172A).copy(alpha = 0.7f)
                            }
                        )
                        .border(
                            width = 1.5.dp,
                            color = if (allSelected || partialSelected) colorScheme.onPrimary else Color.White.copy(alpha = 0.85f),
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        allSelected -> Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Выбрано",
                            tint = colorScheme.onPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                        partialSelected -> Icon(
                            imageVector = Icons.Default.Remove,
                            contentDescription = "Частично выбрано",
                            tint = Color(0xFF0F172A),
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }
    }
}