package com.nightread.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import com.nightread.app.R
import com.nightread.app.data.BookEntity
import com.nightread.app.data.BookReadingStatus
import com.nightread.app.data.BookRecommendationEngine
import com.nightread.app.data.BookShelvesHelper
import com.nightread.app.data.LibrarySeriesGrouping
import com.nightread.app.data.SettingsManager
import com.nightread.app.util.StoragePermissionHelper

class LibraryFragment : Fragment() {

    private val viewModel: BookViewModel by activityViewModels()

    private val manualImportLauncher = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (!uris.isNullOrEmpty()) {
            val appCtx = context?.applicationContext ?: return@registerForActivityResult
            viewModel.importBooksFromUris(uris, appCtx) { successCount, totalCount ->
                val toastCtx = context ?: appCtx
                if (successCount == totalCount) {
                    CustomToast.show(toastCtx, "Успешно добавлено книг: $successCount")
                } else if (successCount > 0) {
                    CustomToast.show(toastCtx, "Добавлено книг: $successCount из $totalCount")
                } else {
                    CustomToast.show(toastCtx, "Ошибка при импорте выбранных файлов")
                }
            }
        }
    }

    companion object {
        fun newInstance(filter: String): LibraryFragment {
            val fragment = LibraryFragment()
            val args = Bundle()
            args.putString("FILTER_TYPE", filter)
            fragment.arguments = args
            return fragment
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.library_fragment, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val composeView = view.findViewById<androidx.compose.ui.platform.ComposeView>(R.id.composeLibraryView)
        composeView?.setContent {
            com.nightread.app.ui.theme.MyApplicationTheme {
                val filterType = remember { arguments?.getString("FILTER_TYPE") ?: "all" }
                val headerTitle = when (filterType) {
                    "reading" -> "Читаю"
                    "read" -> "Прочитано"
                    else -> "Библиотека"
                }
                val searchedBooks by viewModel.searchedBooks.collectAsState(initial = emptyList())
                val recommendationSnapshot by viewModel.recommendationSnapshot.collectAsState()
                val sortOption by viewModel.sortOption.collectAsState(initial = SettingsManager.SORT_DATE_DESC)
                val groupBySeries by viewModel.groupBySeries.collectAsState(initial = false)
                var selectedShelfFilter by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("__all__") }

                LaunchedEffect(filterType, sortOption, recommendationSnapshot.topExposedSha1s) {
                    if (filterType == "all" &&
                        sortOption == SettingsManager.SORT_RECOMMENDED &&
                        recommendationSnapshot.topExposedSha1s.isNotEmpty()
                    ) {
                        viewModel.recordRecommendationExposure(recommendationSnapshot.topExposedSha1s)
                    }
                }

                val uniqueSearched = remember(searchedBooks) { searchedBooks.distinctBy { it.sha1 } }
                val availableCustomShelves = remember(uniqueSearched) {
                    BookShelvesHelper.collectAllShelves(uniqueSearched)
                }
                val allLabel = stringResource(R.string.shelf_filter_all)
                val shelfFilters = remember(filterType, availableCustomShelves, allLabel) {
                    if (filterType != "all") {
                        emptyList()
                    } else {
                        buildList {
                            add("__all__" to allLabel)
                            availableCustomShelves.forEach { shelf ->
                                add("shelf:$shelf" to shelf)
                            }
                        }
                    }
                }
                LaunchedEffect(shelfFilters) {
                    if (shelfFilters.isNotEmpty() && shelfFilters.none { it.first == selectedShelfFilter }) {
                        selectedShelfFilter = "__all__"
                    }
                }

                val sortedBooks = remember(
                    uniqueSearched,
                    sortOption,
                    filterType,
                    selectedShelfFilter,
                    recommendationSnapshot
                ) {
                    when (filterType) {
                        "reading" -> {
                            val filtered = uniqueSearched.filter { BookReadingStatus.isReading(it) }
                            if (sortOption == SettingsManager.SORT_RECOMMENDED) {
                                filtered.sortedWith(
                                    compareByDescending<BookEntity> { it.lastReadTime }
                                        .thenByDescending { it.dateAdded }
                                        .thenBy { it.sha1 }
                                )
                            } else {
                                viewModel.sortBooks(filtered, sortOption)
                            }
                        }
                        "read" -> {
                            val filtered = uniqueSearched.filter { BookReadingStatus.isFinished(it) }
                            if (sortOption == SettingsManager.SORT_RECOMMENDED) {
                                filtered.sortedWith(
                                    compareByDescending<BookEntity> { it.lastReadTime }
                                        .thenByDescending { it.dateAdded }
                                        .thenBy { it.sha1 }
                                )
                            } else {
                                viewModel.sortBooks(filtered, sortOption)
                            }
                        }
                        else -> {
                            val shelfFiltered = when {
                                selectedShelfFilter.startsWith("shelf:") -> {
                                    val shelfName = selectedShelfFilter.removePrefix("shelf:")
                                    uniqueSearched.filter { BookShelvesHelper.hasShelf(it, shelfName) }
                                }
                                else -> uniqueSearched
                            }
                            val baseSorted = viewModel.sortBooks(shelfFiltered, sortOption)
                            if (sortOption == SettingsManager.SORT_RECOMMENDED) {
                                BookRecommendationEngine.prioritizeLibraryBooks(baseSorted, recommendationSnapshot)
                            } else {
                                baseSorted
                            }
                        }
                    }
                }

                var displayItems by remember {
                    mutableStateOf(
                        if (!groupBySeries || sortedBooks.isEmpty()) {
                            LibrarySeriesGrouping.buildDisplayItems(sortedBooks, groupBySeries = false)
                        } else {
                            emptyList()
                        }
                    )
                }
                LaunchedEffect(sortedBooks, groupBySeries) {
                    if (!groupBySeries || sortedBooks.isEmpty()) {
                        displayItems = LibrarySeriesGrouping.buildDisplayItems(sortedBooks, groupBySeries = false)
                    } else {
                        val computed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            LibrarySeriesGrouping.buildDisplayItems(sortedBooks, groupBySeries = true)
                        }
                        displayItems = computed
                    }
                }

                val scanState by viewModel.scanState.collectAsState()
                val isScanning = scanState.isScanning
                val scanProgressText = scanState.status

                var isGridView by remember { mutableStateOf(SettingsManager.isLibraryGridView(requireContext())) }
                var isSearchActive by remember { mutableStateOf(false) }
                var searchQuery by remember { mutableStateOf("") }
                var showSortDialog by remember { mutableStateOf(false) }
                var isSelectionMode by remember { mutableStateOf(false) }
                var selectedSha1s by remember { mutableStateOf(setOf<String>()) }
                var showBatchDeleteDialog by remember { mutableStateOf(false) }
                var showBatchShelvesDialog by remember { mutableStateOf(false) }
                var showBatchStatusDialog by remember { mutableStateOf(false) }
                var deleteFromDeviceChecked by remember { mutableStateOf(false) }
                var isDeletingBatch by remember { mutableStateOf(false) }

                val selectedBooksList = remember(sortedBooks, selectedSha1s) {
                    if (selectedSha1s.isEmpty()) emptyList()
                    else sortedBooks.filter { it.sha1 in selectedSha1s }
                }
                val allSelectedFavorite = remember(selectedBooksList) {
                    selectedBooksList.isNotEmpty() && selectedBooksList.all { it.isFavorite }
                }
                val allSelectedWantToRead = remember(selectedBooksList) {
                    selectedBooksList.isNotEmpty() && selectedBooksList.all { it.isWantToRead }
                }

                val visibleSha1Set = remember(sortedBooks) { sortedBooks.map { it.sha1 }.toHashSet() }
                LaunchedEffect(visibleSha1Set) {
                    if (selectedSha1s.isNotEmpty()) {
                        val pruned = selectedSha1s.filterTo(LinkedHashSet()) { it in visibleSha1Set }
                        if (pruned.size != selectedSha1s.size) {
                            selectedSha1s = pruned
                        }
                    }
                    if (sortedBooks.isEmpty() && isSelectionMode) {
                        isSelectionMode = false
                        selectedSha1s = emptySet()
                    }
                }

                val backCallback = remember {
                    object : androidx.activity.OnBackPressedCallback(false) {
                        override fun handleOnBackPressed() {
                            val mainAct = activity as? com.nightread.app.MainActivity
                            if (mainAct?.isDrawerOpen() == true) {
                                mainAct.closeDrawer()
                                return
                            }
                            when {
                                isSelectionMode -> {
                                    isSelectionMode = false
                                    selectedSha1s = emptySet()
                                }
                                isSearchActive -> {
                                    isSearchActive = false
                                    searchQuery = ""
                                    viewModel.setSearchQuery("")
                                }
                                filterType == "all" && selectedShelfFilter != "__all__" -> {
                                    selectedShelfFilter = "__all__"
                                }
                            }
                        }
                    }
                }
                DisposableEffect(viewLifecycleOwner) {
                    val dispatcher = requireActivity().onBackPressedDispatcher
                    dispatcher.addCallback(viewLifecycleOwner, backCallback)
                    onDispose { backCallback.remove() }
                }
                SideEffect {
                    backCallback.isEnabled = isSelectionMode || isSearchActive || (filterType == "all" && selectedShelfFilter != "__all__")
                }

                LibraryComposeUI(
                    books = sortedBooks,
                    headerTitle = headerTitle,
                    sortOption = sortOption,
                    isScanning = isScanning,
                    scanProgressText = scanProgressText,
                    isGridView = isGridView,
                    isSearchActive = isSearchActive,
                    searchQuery = searchQuery,
                    isSelectionMode = isSelectionMode,
                    selectedSha1s = selectedSha1s,
                    displayItems = displayItems,
                    isSeriesGroupingEnabled = groupBySeries,
                    onToggleSeriesGrouping = {
                        val enabled = viewModel.toggleGroupBySeries()
                        CustomToast.show(
                            requireContext(),
                            getString(
                                if (enabled) R.string.library_group_series_enabled_toast
                                else R.string.library_group_series_disabled_toast
                            )
                        )
                    },
                    shelfFilters = shelfFilters,
                    selectedShelfFilter = selectedShelfFilter,
                    onShelfFilterSelected = { selectedShelfFilter = it },
                    allSelectedFavorite = allSelectedFavorite,
                    allSelectedWantToRead = allSelectedWantToRead,
                    onBatchShelvesClicked = {
                        if (selectedSha1s.isNotEmpty()) {
                            showBatchShelvesDialog = true
                        }
                    },
                    onBatchStatusClicked = {
                        if (selectedSha1s.isNotEmpty()) {
                            showBatchStatusDialog = true
                        }
                    },
                    onBatchFavoriteClicked = {
                        if (selectedBooksList.isNotEmpty()) {
                            viewModel.batchToggleFavorite(selectedBooksList) { newState, _ ->
                                context?.let { ctx ->
                                    CustomToast.show(
                                        ctx,
                                        ctx.getString(
                                            if (newState) R.string.batch_favorite_added_toast
                                            else R.string.batch_favorite_removed_toast,
                                            selectedBooksList.size
                                        )
                                    )
                                }
                            }
                        }
                    },
                    onBatchWantToReadClicked = {
                        if (selectedBooksList.isNotEmpty()) {
                            viewModel.batchToggleWantToRead(selectedBooksList) { newState, _ ->
                                context?.let { ctx ->
                                    CustomToast.show(
                                        ctx,
                                        ctx.getString(
                                            if (newState) R.string.batch_want_added_toast
                                            else R.string.batch_want_removed_toast,
                                            selectedBooksList.size
                                        )
                                    )
                                }
                            }
                        }
                    },
                    onSearchQueryChanged = { query ->
                        searchQuery = query
                        viewModel.setSearchQuery(query)
                    },
                    onSearchActiveChanged = { active ->
                        isSearchActive = active
                        if (!active) {
                            searchQuery = ""
                            viewModel.setSearchQuery("")
                        }
                    },
                    onGlobalSearchClicked = {
                        GlobalSearchBottomSheet.show(childFragmentManager, searchQuery)
                    },
                    onScanClicked = { checkStoragePermissionAndScan() },
                    onSearchClicked = {
                        isSearchActive = !isSearchActive
                        if (!isSearchActive) {
                            searchQuery = ""
                            viewModel.setSearchQuery("")
                        }
                    },
                    onViewModeClicked = {
                        isGridView = !isGridView
                        SettingsManager.setLibraryGridView(requireContext(), isGridView)
                        CustomToast.show(requireContext(), if (isGridView) "Вид: Сетка" else "Вид: Список")
                    },
                    onManualImportClicked = {
                        try {
                            manualImportLauncher.launch(arrayOf("application/epub+zip", "application/x-fictionbook+xml", "text/xml", "application/zip", "application/x-mobipocket-ebook", "*/*"))
                        } catch (e: Exception) {
                            CustomToast.show(requireContext(), "Не удалось открыть выбор файлов: ${e.message}")
                        }
                    },
                    onSortClicked = {
                        showSortDialog = true
                    },
                    onCancelScanClicked = {
                        viewModel.cancelAllScanningTasks()
                        CustomToast.show(requireContext(), "Сканирование остановлено")
                    },
                    onMenuClicked = {
                        (requireActivity() as? com.nightread.app.MainActivity)?.openDrawer()
                    },
                    onBookClicked = { book ->
                        com.nightread.app.data.BookPreloader.preload(requireContext(), book.sha1, book.filePath)
                        viewModel.openBook(book)
                        val intent = Intent(requireContext(), BookDetailActivity::class.java).apply {
                            putExtra("BOOK_SHA1", book.sha1)
                        }
                        startActivity(intent)
                    },
                    onSeriesClicked = { group ->
                        val intent = Intent(requireContext(), SeriesBooksActivity::class.java).apply {
                            putExtra("SERIES_NAME", group.seriesName)
                        }
                        startActivity(intent)
                    },
                    onStartSelectionModeClicked = {
                        isSelectionMode = true
                        selectedSha1s = emptySet()
                    },
                    onEnterSelectionMode = { book ->
                        isSelectionMode = true
                        selectedSha1s = setOf(book.sha1)
                    },
                    onToggleSelection = { book ->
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
                    },
                    onEnterSeriesSelectionMode = { group ->
                        isSelectionMode = true
                        selectedSha1s = group.books.mapTo(LinkedHashSet()) { it.sha1 }
                    },
                    onToggleSeriesSelection = { group ->
                        val groupSha1s = group.books.map { it.sha1 }
                        val allIn = groupSha1s.all { it in selectedSha1s }
                        val next = selectedSha1s.toMutableSet()
                        if (allIn) {
                            next.removeAll(groupSha1s.toSet())
                        } else {
                            next.addAll(groupSha1s)
                        }
                        if (next.isEmpty()) {
                            isSelectionMode = false
                            selectedSha1s = emptySet()
                        } else {
                            selectedSha1s = next
                        }
                    },
                    onSelectAllClicked = {
                        selectedSha1s = if (selectedSha1s.size >= sortedBooks.size && sortedBooks.isNotEmpty()) {
                            emptySet()
                        } else {
                            sortedBooks.mapTo(LinkedHashSet()) { it.sha1 }
                        }
                    },
                    onExitSelectionMode = {
                        isSelectionMode = false
                        selectedSha1s = emptySet()
                    },
                    onBatchDeleteClicked = {
                        if (selectedSha1s.isNotEmpty()) {
                            deleteFromDeviceChecked = false
                            showBatchDeleteDialog = true
                        }
                    }
                )

                if (showBatchShelvesDialog && selectedBooksList.isNotEmpty()) {
                    BatchShelvesGlassDialog(
                        selectedBooks = selectedBooksList,
                        existingShelves = availableCustomShelves,
                        onDismiss = { showBatchShelvesDialog = false },
                        onApply = { shelvesToAdd, shelvesToRemove ->
                            showBatchShelvesDialog = false
                            viewModel.batchApplyShelfUpdates(
                                books = selectedBooksList,
                                shelvesToAdd = shelvesToAdd,
                                shelvesToRemove = shelvesToRemove
                            ) { updatedCount ->
                                isSelectionMode = false
                                selectedSha1s = emptySet()
                                context?.let { ctx ->
                                    CustomToast.show(
                                        ctx,
                                        ctx.getString(R.string.batch_shelves_updated_toast, selectedBooksList.size)
                                    )
                                }
                            }
                        }
                    )
                }

                if (showBatchStatusDialog && selectedBooksList.isNotEmpty()) {
                    BatchReadingStatusGlassDialog(
                        selectedBooks = selectedBooksList,
                        onDismiss = { showBatchStatusDialog = false },
                        onApplyStatus = { target ->
                            showBatchStatusDialog = false
                            viewModel.batchSetReadingStatus(selectedBooksList, target) { _ ->
                                isSelectionMode = false
                                selectedSha1s = emptySet()
                                context?.let { ctx ->
                                    val msgRes = when (target) {
                                        BookReadingStatus.ReadingCategory.UNREAD -> R.string.status_set_unread_toast
                                        BookReadingStatus.ReadingCategory.READING -> R.string.status_set_reading_toast
                                        BookReadingStatus.ReadingCategory.FINISHED -> R.string.status_set_finished_toast
                                    }
                                    CustomToast.show(ctx, ctx.getString(msgRes))
                                }
                            }
                        }
                    )
                }

                if (showBatchDeleteDialog) {
                    val selectedBooks = remember(sortedBooks, selectedSha1s) {
                        sortedBooks.filter { it.sha1 in selectedSha1s }
                    }
                    val hasPermission = StoragePermissionHelper.hasStoragePermission(requireContext())
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { if (!isDeletingBatch) showBatchDeleteDialog = false },
                        title = {
                            androidx.compose.material3.Text(
                                text = "Удалить выбранные книги (${selectedBooks.size})?",
                                color = Color(0xFFF1F5F9)
                            )
                        },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                androidx.compose.material3.Text(
                                    text = "Книги будут удалены из библиотеки, вместе с прогрессом чтения и обложками.",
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
                                    androidx.compose.material3.Checkbox(
                                        checked = deleteFromDeviceChecked,
                                        enabled = !isDeletingBatch,
                                        onCheckedChange = { deleteFromDeviceChecked = it }
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    androidx.compose.material3.Text(
                                        text = "Также удалить файлы с устройства",
                                        color = Color(0xFFF1F5F9),
                                        fontSize = 14.sp
                                    )
                                }
                                if (deleteFromDeviceChecked && !hasPermission) {
                                    androidx.compose.material3.Text(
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
                                        androidx.compose.material3.CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp
                                        )
                                        androidx.compose.material3.Text(
                                            text = "Удаление...",
                                            color = Color(0xFF94A3B8),
                                            fontSize = 13.sp
                                        )
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            androidx.compose.material3.TextButton(
                                enabled = !isDeletingBatch && selectedBooks.isNotEmpty(),
                                onClick = {
                                    val ctx = context ?: return@TextButton
                                    isDeletingBatch = true
                                    val deleteFiles = deleteFromDeviceChecked
                                    viewModel.deleteBooks(selectedBooks, deleteFiles, ctx) { result ->
                                        isDeletingBatch = false
                                        showBatchDeleteDialog = false
                                        isSelectionMode = false
                                        selectedSha1s = emptySet()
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
                                        context?.let { CustomToast.show(it, msg) }
                                    }
                                }
                            ) {
                                androidx.compose.material3.Text(
                                    text = "Удалить",
                                    color = Color(0xFFFF6B6B)
                                )
                            }
                        },
                        dismissButton = {
                            androidx.compose.material3.TextButton(
                                enabled = !isDeletingBatch,
                                onClick = { showBatchDeleteDialog = false }
                            ) {
                                androidx.compose.material3.Text("Отмена", color = Color(0xFF00BCD4))
                            }
                        },
                        containerColor = Color(0xFF192236),
                        titleContentColor = Color(0xFFF1F5F9),
                        textContentColor = Color(0xFFF1F5F9)
                    )
                }

                if (showSortDialog) {
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { showSortDialog = false },
                        title = { androidx.compose.material3.Text("Сортировка книг", color = Color(0xFFF1F5F9)) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                val options = listOf(
                                    com.nightread.app.data.SettingsManager.SORT_DATE_DESC to "Сначала новые",
                                    com.nightread.app.data.SettingsManager.SORT_DATE_ASC to "Сначала старые",
                                    com.nightread.app.data.SettingsManager.SORT_TITLE_ASC to "По названию (А–Я)",
                                    com.nightread.app.data.SettingsManager.SORT_TITLE_DESC to "По названию (Я–А)",
                                    com.nightread.app.data.SettingsManager.SORT_AUTHOR_ASC to "По автору (А–Я)",
                                    com.nightread.app.data.SettingsManager.SORT_AUTHOR_DESC to "По автору (Я–А)",
                                    com.nightread.app.data.SettingsManager.SORT_PROGRESS_DESC to "По прогрессу чтения",
                                    com.nightread.app.data.SettingsManager.SORT_RECOMMENDED to "Сначала рекомендуемые"
                                )
                                options.forEach { (optionKey, optionLabel) ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                viewModel.setSortOption(optionKey)
                                                showSortDialog = false
                                                CustomToast.show(requireContext(), "Сортировка: $optionLabel")
                                            }
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        androidx.compose.material3.RadioButton(
                                            selected = sortOption == optionKey,
                                            onClick = {
                                                viewModel.setSortOption(optionKey)
                                                showSortDialog = false
                                                CustomToast.show(requireContext(), "Сортировка: $optionLabel")
                                            }
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        androidx.compose.material3.Text(
                                            text = optionLabel,
                                            color = Color(0xFFF1F5F9),
                                            fontSize = 14.sp
                                        )
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            androidx.compose.material3.TextButton(onClick = { showSortDialog = false }) {
                                androidx.compose.material3.Text("Закрыть", color = Color(0xFF00BCD4))
                            }
                        },
                        containerColor = Color(0xFF192236),
                        titleContentColor = Color(0xFFF1F5F9),
                        textContentColor = Color(0xFFF1F5F9)
                    )
                }
            }
        }
    }

    private fun checkStoragePermissionAndScan() {
        val act = activity ?: return
        val ctx = context ?: return
        com.nightread.app.util.StoragePermissionHelper.checkAndRequestStoragePermission(act) {
            viewModel.startIncrementalBookScan(silent = false)
            CustomToast.show(ctx, "Поиск новых книг...")
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val ctx = context ?: return
        if (com.nightread.app.util.StoragePermissionHelper.hasStoragePermission(ctx)) {
            com.nightread.app.service.AutoDiscoveryWorker.schedule(ctx)
            com.nightread.app.service.AutoDiscoveryWorker.scheduleContentTriggered(ctx)
            viewModel.startIncrementalBookScan(silent = false)
            CustomToast.show(ctx, "Поиск новых книг...")
        } else {
            CustomToast.show(ctx, getString(R.string.storage_permission_denied))
        }
    }
}

private enum class BatchShelfTriState {
    NONE,
    PARTIAL,
    ALL
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BatchShelvesGlassDialog(
    selectedBooks: List<BookEntity>,
    existingShelves: List<String>,
    onDismiss: () -> Unit,
    onApply: (shelvesToAdd: Set<String>, shelvesToRemove: Set<String>) -> Unit
) {
    val goldAccent = Color(0xFFE5C07B)
    val candidates = remember(selectedBooks, existingShelves) {
        val fromSelected = BookShelvesHelper.collectAllShelves(selectedBooks)
        (existingShelves + fromSelected + BookShelvesHelper.DEFAULT_PRESET_SHELVES)
            .distinctBy { it.lowercase(java.util.Locale.ROOT) }
    }
    val initialStates = remember(selectedBooks, candidates) {
        candidates.associateWith { shelf ->
            val count = selectedBooks.count { BookShelvesHelper.hasShelf(it, shelf) }
            when {
                count == 0 -> BatchShelfTriState.NONE
                count == selectedBooks.size -> BatchShelfTriState.ALL
                else -> BatchShelfTriState.PARTIAL
            }
        }
    }
    val statesMap = remember(initialStates) {
        mutableStateMapOf<String, BatchShelfTriState>().apply { putAll(initialStates) }
    }
    var newShelfInput by remember { mutableStateOf("") }

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF192236),
        titleContentColor = Color(0xFFF1F5F9),
        textContentColor = Color(0xFFF1F5F9),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                androidx.compose.material3.Icon(
                    imageVector = Icons.Default.Bookmarks,
                    contentDescription = null,
                    tint = goldAccent,
                    modifier = Modifier.size(22.dp)
                )
                Column {
                    androidx.compose.material3.Text(
                        text = stringResource(R.string.batch_shelves_dialog_title, selectedBooks.size),
                        color = Color(0xFFF1F5F9),
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    androidx.compose.material3.Text(
                        text = stringResource(R.string.batch_shelves_dialog_hint),
                        color = Color(0xFF94A3B8),
                        fontSize = 12.sp
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    candidates.forEach { shelf ->
                        val st = statesMap[shelf] ?: BatchShelfTriState.NONE
                        val prefix = when (st) {
                            BatchShelfTriState.ALL -> "✓ "
                            BatchShelfTriState.PARTIAL -> "~ "
                            BatchShelfTriState.NONE -> "+ "
                        }
                        val bg = when (st) {
                            BatchShelfTriState.ALL -> goldAccent.copy(alpha = 0.24f)
                            BatchShelfTriState.PARTIAL -> Color(0xFF33415E).copy(alpha = 0.72f)
                            BatchShelfTriState.NONE -> Color(0xFF101726).copy(alpha = 0.8f)
                        }
                        val border = when (st) {
                            BatchShelfTriState.ALL -> goldAccent.copy(alpha = 0.9f)
                            BatchShelfTriState.PARTIAL -> goldAccent.copy(alpha = 0.5f)
                            BatchShelfTriState.NONE -> Color(0xFF33415E)
                        }
                        val textColor = when (st) {
                            BatchShelfTriState.ALL -> goldAccent
                            BatchShelfTriState.PARTIAL -> Color(0xFFF1F5F9)
                            BatchShelfTriState.NONE -> Color(0xFFCBD5E1)
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(bg)
                                .border(1.dp, border, RoundedCornerShape(14.dp))
                                .clickable {
                                    statesMap[shelf] = if (st == BatchShelfTriState.ALL) {
                                        BatchShelfTriState.NONE
                                    } else {
                                        BatchShelfTriState.ALL
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                        ) {
                            androidx.compose.material3.Text(
                                text = "$prefix$shelf",
                                color = textColor,
                                fontSize = 13.sp,
                                fontWeight = if (st == BatchShelfTriState.ALL) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }

                androidx.compose.material3.OutlinedTextField(
                    value = newShelfInput,
                    onValueChange = { newShelfInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = {
                        androidx.compose.material3.Text(
                            text = stringResource(R.string.shelf_input_hint),
                            color = Color(0xFF64748B),
                            fontSize = 13.sp
                        )
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = goldAccent,
                        unfocusedBorderColor = Color(0xFF33415E),
                        focusedTextColor = Color(0xFFF1F5F9),
                        unfocusedTextColor = Color(0xFFF1F5F9),
                        cursorColor = goldAccent
                    )
                )
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(
                onClick = {
                    val toAdd = LinkedHashSet<String>()
                    val toRemove = LinkedHashSet<String>()
                    for ((shelf, st) in statesMap) {
                        val init = initialStates[shelf] ?: BatchShelfTriState.NONE
                        if (st != init) {
                            when (st) {
                                BatchShelfTriState.ALL -> toAdd.add(shelf)
                                BatchShelfTriState.NONE -> toRemove.add(shelf)
                                BatchShelfTriState.PARTIAL -> Unit
                            }
                        }
                    }
                    val custom = BookShelvesHelper.sanitizeShelfName(newShelfInput)
                    if (custom.isNotEmpty()) {
                        toAdd.add(custom)
                        toRemove.removeAll { it.equals(custom, ignoreCase = true) }
                    }
                    onApply(toAdd, toRemove)
                }
            ) {
                androidx.compose.material3.Text(
                    text = stringResource(R.string.shelf_save_action),
                    color = goldAccent,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) {
                androidx.compose.material3.Text(
                    text = stringResource(R.string.cancel),
                    color = Color(0xFF94A3B8)
                )
            }
        }
    )
}

@Composable
internal fun BatchReadingStatusGlassDialog(
    selectedBooks: List<BookEntity>,
    onDismiss: () -> Unit,
    onApplyStatus: (BookReadingStatus.ReadingCategory) -> Unit
) {
    val goldAccent = Color(0xFFE5C07B)
    val anyStarted = remember(selectedBooks) { selectedBooks.any { BookReadingStatus.hasStartedReading(it) } }
    var confirmResetUnread by remember { mutableStateOf(false) }

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF192236),
        titleContentColor = Color(0xFFF1F5F9),
        textContentColor = Color(0xFFF1F5F9),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                androidx.compose.material3.Icon(
                    imageVector = Icons.Default.TaskAlt,
                    contentDescription = null,
                    tint = goldAccent,
                    modifier = Modifier.size(22.dp)
                )
                androidx.compose.material3.Text(
                    text = if (confirmResetUnread) {
                        stringResource(R.string.status_reset_title)
                    } else {
                        stringResource(R.string.batch_status_dialog_title, selectedBooks.size)
                    },
                    color = Color(0xFFF1F5F9),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            if (confirmResetUnread) {
                androidx.compose.material3.Text(
                    text = stringResource(R.string.batch_status_reset_warning, selectedBooks.size),
                    color = Color(0xFFCBD5E1),
                    fontSize = 13.5.sp
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    BatchStatusOptionCard(
                        icon = Icons.Default.MenuBook,
                        title = stringResource(R.string.status_reading),
                        subtitle = stringResource(R.string.batch_status_reading_desc),
                        accent = goldAccent,
                        onClick = { onApplyStatus(BookReadingStatus.ReadingCategory.READING) }
                    )
                    BatchStatusOptionCard(
                        icon = Icons.Default.CheckCircle,
                        title = stringResource(R.string.status_finished),
                        subtitle = stringResource(R.string.batch_status_finished_desc),
                        accent = goldAccent,
                        onClick = { onApplyStatus(BookReadingStatus.ReadingCategory.FINISHED) }
                    )
                    BatchStatusOptionCard(
                        icon = Icons.Default.RadioButtonUnchecked,
                        title = stringResource(R.string.status_unread),
                        subtitle = stringResource(R.string.batch_status_unread_desc),
                        accent = Color(0xFFFF8A65),
                        onClick = {
                            if (anyStarted) {
                                confirmResetUnread = true
                            } else {
                                onApplyStatus(BookReadingStatus.ReadingCategory.UNREAD)
                            }
                        }
                    )
                }
            }
        },
        confirmButton = {
            if (confirmResetUnread) {
                androidx.compose.material3.TextButton(
                    onClick = { onApplyStatus(BookReadingStatus.ReadingCategory.UNREAD) }
                ) {
                    androidx.compose.material3.Text(
                        text = stringResource(R.string.status_reset_confirm),
                        color = Color(0xFFFF6B6B),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(
                onClick = {
                    if (confirmResetUnread) confirmResetUnread = false else onDismiss()
                }
            ) {
                androidx.compose.material3.Text(
                    text = stringResource(R.string.cancel),
                    color = Color(0xFF94A3B8)
                )
            }
        }
    )
}

@Composable
private fun BatchStatusOptionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    accent: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF101726).copy(alpha = 0.8f))
            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        androidx.compose.material3.Icon(
            imageVector = icon,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(20.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            androidx.compose.material3.Text(
                text = title,
                color = Color(0xFFF1F5F9),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            androidx.compose.material3.Text(
                text = subtitle,
                color = Color(0xFF94A3B8),
                fontSize = 11.5.sp
            )
        }
    }
}
