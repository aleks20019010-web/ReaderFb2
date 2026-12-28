package com.nightread.app.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nightread.app.R
import com.nightread.app.data.AppDatabase
import com.nightread.app.data.BookDeletionManager
import com.nightread.app.data.BookEntity
import com.nightread.app.data.BookMetadataSyncStore
import com.nightread.app.data.BookReadingStatus
import com.nightread.app.data.BookShelvesHelper
import com.nightread.app.data.LibraryFlagsSyncStore
import com.nightread.app.data.SafeProgressManager
import com.nightread.app.data.SettingsManager
import com.nightread.app.util.StoragePermissionHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Единый Compose-экран полки книг (Избранное, Хочу прочитать, Новые, Серия, Автор),
 * полностью совпадающий по оформлению, 3D-обложкам, режиму Сетка/Список и пакетным действиям
 * с основным экраном библиотеки.
 */
@Composable
internal fun BookShelfComposeScreen(
    title: String,
    books: List<BookEntity>,
    isBackArrow: Boolean = false,
    subtitleOverride: String? = null,
    emptyTitle: String = "Список пуст",
    emptySubtitle: String = "",
    emptyIcon: ImageVector = Icons.Default.MenuBook,
    onLeftActionClicked: () -> Unit,
    onBookClicked: (BookEntity) -> Unit,
    onBooksDeleted: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colorScheme = MaterialTheme.colorScheme

    var isGridView by remember { mutableStateOf(SettingsManager.isLibraryGridView(context)) }
    var isSelectionMode by remember { mutableStateOf(false) }
    var selectedSha1s by remember { mutableStateOf(setOf<String>()) }

    var showBatchShelvesDialog by remember { mutableStateOf(false) }
    var existingShelves by remember { mutableStateOf<List<String>>(emptyList()) }
    var showBatchStatusDialog by remember { mutableStateOf(false) }
    var showBatchDeleteDialog by remember { mutableStateOf(false) }
    var deleteFromDeviceChecked by remember { mutableStateOf(false) }
    var isDeletingBatch by remember { mutableStateOf(false) }

    val uniqueBooks = remember(books) { books.distinctBy { it.sha1 } }
    val visibleSha1s = remember(uniqueBooks) { uniqueBooks.mapTo(HashSet()) { it.sha1 } }

    LaunchedEffect(visibleSha1s) {
        if (selectedSha1s.isNotEmpty()) {
            val pruned = selectedSha1s.filterTo(LinkedHashSet()) { it in visibleSha1s }
            if (pruned.size != selectedSha1s.size) {
                selectedSha1s = pruned
            }
        }
        if (uniqueBooks.isEmpty() && isSelectionMode) {
            isSelectionMode = false
            selectedSha1s = emptySet()
        }
    }

    val selectedBooksList = remember(uniqueBooks, selectedSha1s) {
        if (selectedSha1s.isEmpty()) emptyList()
        else uniqueBooks.filter { it.sha1 in selectedSha1s }
    }
    val allSelectedFavorite = remember(selectedBooksList) {
        selectedBooksList.isNotEmpty() && selectedBooksList.all { it.isFavorite }
    }
    val allSelectedWantToRead = remember(selectedBooksList) {
        selectedBooksList.isNotEmpty() && selectedBooksList.all { it.isWantToRead }
    }

    BackHandler(enabled = isSelectionMode) {
        isSelectionMode = false
        selectedSha1s = emptySet()
    }

    fun toggleBookSelection(book: BookEntity) {
        val next = selectedSha1s.toMutableSet()
        if (!next.add(book.sha1)) {
            next.remove(book.sha1)
        }
        if (next.isEmpty()) {
            isSelectionMode = false
            selectedSha1s = emptySet()
        } else {
            selectedSha1s = next
        }
    }

    val goldAccent = Color(0xFFE5C07B)

    Column(modifier = Modifier.fillMaxSize()) {
        // Единая стеклянная шапка (как GlassmorphicTopBar в LibraryComposeUI)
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
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF2A3754).copy(alpha = 0.6f))
                            .clickable {
                                if (isSelectionMode) {
                                    isSelectionMode = false
                                    selectedSha1s = emptySet()
                                } else {
                                    onLeftActionClicked()
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = when {
                                isSelectionMode -> Icons.Default.Close
                                isBackArrow -> Icons.AutoMirrored.Filled.ArrowBack
                                else -> Icons.Default.Menu
                            },
                            contentDescription = if (isSelectionMode) "Отменить выбор" else null,
                            tint = goldAccent,
                            modifier = Modifier.size(19.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    Column {
                        Text(
                            text = if (isSelectionMode) "Выбрано: ${selectedSha1s.size}" else title,
                            color = colorScheme.onSurface,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (isSelectionMode) {
                                "из ${uniqueBooks.size} книг"
                            } else {
                                subtitleOverride ?: "${uniqueBooks.size} книг"
                            },
                            color = goldAccent.copy(alpha = 0.85f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (isSelectionMode) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val allSelected = selectedSha1s.size >= uniqueBooks.size && uniqueBooks.isNotEmpty()
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(
                                    if (allSelected) Color(0xFFE5C07B).copy(alpha = 0.22f)
                                    else Color(0xFF222C44).copy(alpha = 0.5f)
                                )
                                .clickable {
                                    selectedSha1s = if (allSelected) {
                                        emptySet()
                                    } else {
                                        uniqueBooks.mapTo(LinkedHashSet()) { it.sha1 }
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.DoneAll,
                                contentDescription = if (allSelected) "Снять выделение" else "Выбрать все",
                                tint = if (allSelected) Color(0xFFE5C07B) else colorScheme.tertiary.copy(alpha = 0.9f),
                                modifier = Modifier.size(17.dp)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(
                                    if (selectedSha1s.isNotEmpty()) Color(0xFFEF4444).copy(alpha = 0.25f)
                                    else Color(0xFF222C44).copy(alpha = 0.35f)
                                )
                                .clickable(enabled = selectedSha1s.isNotEmpty()) {
                                    deleteFromDeviceChecked = false
                                    showBatchDeleteDialog = true
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Удалить выбранные",
                                tint = if (selectedSha1s.isNotEmpty()) Color(0xFFFF6B6B) else colorScheme.secondary.copy(alpha = 0.4f),
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (uniqueBooks.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF222C44).copy(alpha = 0.5f))
                                    .clickable {
                                        isSelectionMode = true
                                        selectedSha1s = emptySet()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Checklist,
                                    contentDescription = "Выбрать книги",
                                    tint = colorScheme.tertiary.copy(alpha = 0.9f),
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF222C44).copy(alpha = 0.5f))
                                .clickable {
                                    isGridView = !isGridView
                                    SettingsManager.setLibraryGridView(context, isGridView)
                                    CustomToast.show(context, if (isGridView) "Вид: Сетка" else "Вид: Список")
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isGridView) Icons.Default.ViewAgenda else Icons.Default.GridView,
                                contentDescription = "Смена вида",
                                tint = colorScheme.tertiary.copy(alpha = 0.9f),
                                modifier = Modifier.size(17.dp)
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
                onBatchShelvesClicked = {
                    if (selectedBooksList.isNotEmpty()) {
                        scope.launch {
                            existingShelves = withContext(Dispatchers.IO) {
                                val all = AppDatabase.getDatabase(context.applicationContext).bookDao().getAllBooksSync()
                                BookShelvesHelper.collectAllShelves(all)
                            }
                            showBatchShelvesDialog = true
                        }
                    }
                },
                onBatchStatusClicked = {
                    if (selectedBooksList.isNotEmpty()) {
                        showBatchStatusDialog = true
                    }
                },
                onBatchFavoriteClicked = {
                    if (selectedBooksList.isNotEmpty()) {
                        val target = !allSelectedFavorite
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                applyBatchFavorite(context.applicationContext, selectedBooksList, target)
                            }
                            CustomToast.show(
                                context,
                                context.getString(
                                    if (target) R.string.batch_favorite_added_toast
                                    else R.string.batch_favorite_removed_toast,
                                    selectedBooksList.size
                                )
                            )
                        }
                    }
                },
                onBatchWantToReadClicked = {
                    if (selectedBooksList.isNotEmpty()) {
                        val target = !allSelectedWantToRead
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                applyBatchWantToRead(context.applicationContext, selectedBooksList, target)
                            }
                            CustomToast.show(
                                context,
                                context.getString(
                                    if (target) R.string.batch_want_added_toast
                                    else R.string.batch_want_removed_toast,
                                    selectedBooksList.size
                                )
                            )
                        }
                    }
                },
                onBatchDeleteClicked = {
                    if (selectedBooksList.isNotEmpty()) {
                        deleteFromDeviceChecked = false
                        showBatchDeleteDialog = true
                    }
                }
            )
        }

        if (uniqueBooks.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(84.dp)
                            .shadow(14.dp, CircleShape, spotColor = goldAccent)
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
                            imageVector = emptyIcon,
                            contentDescription = null,
                            tint = Color(0xFFE5C07B),
                            modifier = Modifier.size(38.dp)
                        )
                    }
                    Text(
                        text = emptyTitle,
                        color = colorScheme.onSurface,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    if (emptySubtitle.isNotBlank()) {
                        Text(
                            text = emptySubtitle,
                            color = colorScheme.secondary,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                            lineHeight = 18.sp,
                            modifier = Modifier.widthIn(max = 260.dp)
                        )
                    }
                }
            }
        } else if (isGridView) {
            val pulsePhaseState = rememberCoverPulsePhase()
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)
            ) {
                gridItems(uniqueBooks, key = { it.sha1 }) { book ->
                    GlassBookCard(
                        book = book,
                        pulsePhaseProvider = { pulsePhaseState.value },
                        isSelectionMode = isSelectionMode,
                        isSelected = book.sha1 in selectedSha1s,
                        onClicked = {
                            if (isSelectionMode) toggleBookSelection(book) else onBookClicked(book)
                        },
                        onLongClicked = {
                            if (isSelectionMode) {
                                toggleBookSelection(book)
                            } else {
                                isSelectionMode = true
                                selectedSha1s = setOf(book.sha1)
                            }
                        }
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)
            ) {
                items(uniqueBooks, key = { it.sha1 }) { book ->
                    GlassBookRowItem(
                        book = book,
                        isSelectionMode = isSelectionMode,
                        isSelected = book.sha1 in selectedSha1s,
                        onClicked = {
                            if (isSelectionMode) toggleBookSelection(book) else onBookClicked(book)
                        },
                        onLongClicked = {
                            if (isSelectionMode) {
                                toggleBookSelection(book)
                            } else {
                                isSelectionMode = true
                                selectedSha1s = setOf(book.sha1)
                            }
                        }
                    )
                }
            }
        }
    }

    if (showBatchShelvesDialog && selectedBooksList.isNotEmpty()) {
        BatchShelvesGlassDialog(
            selectedBooks = selectedBooksList,
            existingShelves = existingShelves,
            onDismiss = { showBatchShelvesDialog = false },
            onApply = { shelvesToAdd, shelvesToRemove ->
                val targetBooks = selectedBooksList
                showBatchShelvesDialog = false
                scope.launch {
                    withContext(Dispatchers.IO) {
                        applyBatchShelves(context.applicationContext, targetBooks, shelvesToAdd, shelvesToRemove)
                    }
                    isSelectionMode = false
                    selectedSha1s = emptySet()
                    CustomToast.show(context, context.getString(R.string.batch_shelves_updated_toast, targetBooks.size))
                }
            }
        )
    }

    if (showBatchStatusDialog && selectedBooksList.isNotEmpty()) {
        BatchReadingStatusGlassDialog(
            selectedBooks = selectedBooksList,
            onDismiss = { showBatchStatusDialog = false },
            onApplyStatus = { target ->
                val targetBooks = selectedBooksList
                showBatchStatusDialog = false
                scope.launch {
                    withContext(Dispatchers.IO) {
                        applyBatchStatus(context.applicationContext, targetBooks, target)
                    }
                    isSelectionMode = false
                    selectedSha1s = emptySet()
                    val msgRes = when (target) {
                        BookReadingStatus.ReadingCategory.UNREAD -> R.string.status_set_unread_toast
                        BookReadingStatus.ReadingCategory.READING -> R.string.status_set_reading_toast
                        BookReadingStatus.ReadingCategory.FINISHED -> R.string.status_set_finished_toast
                    }
                    CustomToast.show(context, context.getString(msgRes))
                }
            }
        )
    }

    if (showBatchDeleteDialog && selectedBooksList.isNotEmpty()) {
        val hasPermission = StoragePermissionHelper.hasStoragePermission(context)
        val targetBooks = selectedBooksList
        AlertDialog(
            onDismissRequest = { if (!isDeletingBatch) showBatchDeleteDialog = false },
            title = {
                Text(
                    text = "Удалить выбранные книги (${targetBooks.size})?",
                    color = Color(0xFFF1F5F9)
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Книги будут удалены из библиотеки вместе с прогрессом чтения и обложками.",
                        color = Color(0xFF94A3B8),
                        fontSize = 13.sp
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = !isDeletingBatch) {
                                deleteFromDeviceChecked = !deleteFromDeviceChecked
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = deleteFromDeviceChecked,
                            enabled = !isDeletingBatch,
                            onCheckedChange = { deleteFromDeviceChecked = it }
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Также удалить файлы с устройства",
                            color = Color(0xFFF1F5F9),
                            fontSize = 14.sp
                        )
                    }
                    if (deleteFromDeviceChecked && !hasPermission) {
                        Text(
                            text = "Нет полного доступа к памяти устройства: файлы из общих папок могут не удалиться без разрешения в настройках.",
                            color = Color(0xFFF59E0B),
                            fontSize = 12.sp
                        )
                    }
                    if (isDeletingBatch) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp
                            )
                            Text(
                                text = "Удаление...",
                                color = Color(0xFF94A3B8),
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !isDeletingBatch,
                    onClick = {
                        val deleteFiles = deleteFromDeviceChecked
                        isDeletingBatch = true
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                BookDeletionManager.deleteBooks(
                                    context = context.applicationContext,
                                    books = targetBooks,
                                    deleteFromDevice = deleteFiles,
                                    recordAsDeleted = true
                                )
                            }
                            isDeletingBatch = false
                            showBatchDeleteDialog = false
                            isSelectionMode = false
                            selectedSha1s = emptySet()
                            onBooksDeleted?.invoke()
                            val msg = if (deleteFiles) {
                                buildString {
                                    append("Удалено из библиотеки: ${result.deletedFromLibrary}")
                                    append(", файлов с устройства: ${result.deletedFiles}")
                                    if (result.failedFiles > 0) {
                                        append(" (не удалось удалить файлов: ${result.failedFiles})")
                                    }
                                }
                            } else {
                                "Удалено из библиотеки: ${result.deletedFromLibrary}"
                            }
                            CustomToast.show(context, msg)
                        }
                    }
                ) {
                    Text(text = "Удалить", color = Color(0xFFFF6B6B))
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isDeletingBatch,
                    onClick = { showBatchDeleteDialog = false }
                ) {
                    Text(text = "Отмена", color = Color(0xFF00BCD4))
                }
            },
            containerColor = Color(0xFF192236),
            titleContentColor = Color(0xFFF1F5F9),
            textContentColor = Color(0xFFF1F5F9)
        )
    }
}

private suspend fun applyBatchShelves(
    appCtx: Context,
    books: List<BookEntity>,
    shelvesToAdd: Set<String>,
    shelvesToRemove: Set<String>
) {
    val dao = AppDatabase.getDatabase(appCtx).bookDao()
    val prevTagsBySha1 = books.associate { it.sha1 to it.tags }
    val updated = books.distinctBy { it.sha1 }.mapNotNull { book ->
        var nextTags = book.tags
        shelvesToRemove.forEach { nextTags = BookShelvesHelper.removeShelf(nextTags, it) }
        shelvesToAdd.forEach { nextTags = BookShelvesHelper.addShelf(nextTags, it) }
        if (nextTags != book.tags) book.copy(tags = nextTags) else null
    }
    if (updated.isNotEmpty()) {
        updated.chunked(200).forEach { dao.updateBooks(it) }
        val changedSha1s = updated.filter { it.tags != prevTagsBySha1[it.sha1] }.map { it.sha1 }
        if (changedSha1s.isNotEmpty()) {
            BookMetadataSyncStore.recordBatchTagsChanges(appCtx, changedSha1s)
        }
    }
}

private suspend fun applyBatchFavorite(
    appCtx: Context,
    books: List<BookEntity>,
    target: Boolean
) {
    val dao = AppDatabase.getDatabase(appCtx).bookDao()
    val updated = books.distinctBy { it.sha1 }
        .filter { it.isFavorite != target }
        .map { it.copy(isFavorite = target) }
    if (updated.isNotEmpty()) {
        updated.chunked(200).forEach { dao.updateBooks(it) }
        LibraryFlagsSyncStore.recordBatchFlagChanges(appCtx, updated.map { it.sha1 })
    }
}

private suspend fun applyBatchWantToRead(
    appCtx: Context,
    books: List<BookEntity>,
    target: Boolean
) {
    val dao = AppDatabase.getDatabase(appCtx).bookDao()
    val updated = books.distinctBy { it.sha1 }
        .filter { it.isWantToRead != target }
        .map { it.copy(isWantToRead = target) }
    if (updated.isNotEmpty()) {
        updated.chunked(200).forEach { dao.updateBooks(it) }
        LibraryFlagsSyncStore.recordBatchFlagChanges(appCtx, updated.map { it.sha1 })
    }
}

private suspend fun applyBatchStatus(
    appCtx: Context,
    books: List<BookEntity>,
    target: BookReadingStatus.ReadingCategory
) {
    val dao = AppDatabase.getDatabase(appCtx).bookDao()
    val spEditor = appCtx.getSharedPreferences("reader_prefs", Context.MODE_PRIVATE).edit()
    val safeMgr = runCatching { SafeProgressManager.getInstance(appCtx) }.getOrNull()
    val now = System.currentTimeMillis()
    val updated = ArrayList<BookEntity>(books.size)

    for (book in books.distinctBy { it.sha1 }) {
        val currentCat = BookReadingStatus.getCategory(book)
        if (currentCat == target) continue
        val next = when (target) {
            BookReadingStatus.ReadingCategory.UNREAD -> {
                spEditor
                    .remove("book_page_${book.sha1}")
                    .remove("book_char_offset_${book.sha1}")
                    .remove("book_last_timestamp_${book.sha1}")
                runCatching { safeMgr?.clearProgress(book.sha1) }
                book.copy(currentProgressChar = 0, currentPageIndex = 0, lastReadTime = 0L)
            }
            BookReadingStatus.ReadingCategory.READING -> {
                val safeTotal = maxOf(book.totalCharacters, 1000)
                val newChar = if (currentCat == BookReadingStatus.ReadingCategory.FINISHED) {
                    (safeTotal / 2).coerceAtLeast(1)
                } else {
                    maxOf(book.currentProgressChar, 1)
                }
                spEditor
                    .putInt("book_page_${book.sha1}", book.currentPageIndex)
                    .putInt("book_char_offset_${book.sha1}", newChar)
                    .putLong("book_last_timestamp_${book.sha1}", now)
                runCatching {
                    safeMgr?.saveProgressWithTimestamp(book.sha1, book.currentPageIndex, 0, newChar, now)
                }
                book.copy(totalCharacters = safeTotal, currentProgressChar = newChar, lastReadTime = now)
            }
            BookReadingStatus.ReadingCategory.FINISHED -> {
                val safeTotal = maxOf(book.totalCharacters, 1000)
                spEditor
                    .putInt("book_page_${book.sha1}", book.currentPageIndex)
                    .putInt("book_char_offset_${book.sha1}", safeTotal)
                    .putLong("book_last_timestamp_${book.sha1}", now)
                runCatching {
                    safeMgr?.saveProgressWithTimestamp(book.sha1, book.currentPageIndex, 0, safeTotal, now)
                }
                book.copy(totalCharacters = safeTotal, currentProgressChar = safeTotal, lastReadTime = now)
            }
        }
        updated.add(next)
    }
    spEditor.apply()
    if (updated.isNotEmpty()) {
        updated.chunked(200).forEach { dao.updateBooks(it) }
    }
}
