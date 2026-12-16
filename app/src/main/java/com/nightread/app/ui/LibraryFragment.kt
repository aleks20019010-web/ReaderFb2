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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import com.nightread.app.R
import com.nightread.app.data.BookEntity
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
                val sortOption by viewModel.sortOption.collectAsState(initial = com.nightread.app.data.SettingsManager.SORT_DATE_DESC)
                val sortedBooks = remember(searchedBooks, sortOption, filterType) {
                    val unique = searchedBooks.distinctBy { it.sha1 }
                    when (filterType) {
                        "reading" -> unique
                            .filter { com.nightread.app.data.BookReadingStatus.isReading(it) }
                            .sortedByDescending { it.lastReadTime }
                        "read" -> unique
                            .filter { com.nightread.app.data.BookReadingStatus.isFinished(it) }
                            .sortedByDescending { it.lastReadTime }
                        else -> viewModel.sortBooks(unique, sortOption)
                    }
                }

                val scanState by viewModel.scanState.collectAsState()
                val isScanning = scanState.isScanning
                val scanProgressText = scanState.status

                var isGridView by remember { androidx.compose.runtime.mutableStateOf(true) }
                var isSearchActive by remember { androidx.compose.runtime.mutableStateOf(false) }
                var searchQuery by remember { androidx.compose.runtime.mutableStateOf("") }
                var showSortDialog by remember { androidx.compose.runtime.mutableStateOf(false) }
                var isSelectionMode by remember { mutableStateOf(false) }
                var selectedSha1s by remember { mutableStateOf(setOf<String>()) }
                var showBatchDeleteDialog by remember { mutableStateOf(false) }
                var deleteFromDeviceChecked by remember { mutableStateOf(false) }
                var isDeletingBatch by remember { mutableStateOf(false) }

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
                    backCallback.isEnabled = isSelectionMode || isSearchActive
                }

                LibraryComposeUI(
                    books = sortedBooks,
                    headerTitle = headerTitle,
                    isScanning = isScanning,
                    scanProgressText = scanProgressText,
                    isGridView = isGridView,
                    isSearchActive = isSearchActive,
                    searchQuery = searchQuery,
                    isSelectionMode = isSelectionMode,
                    selectedSha1s = selectedSha1s,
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
                        val intent = android.content.Intent(requireContext(), BookDetailActivity::class.java).apply {
                            putExtra("BOOK_SHA1", book.sha1)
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
                                    com.nightread.app.data.SettingsManager.SORT_PROGRESS_DESC to "По прогрессу чтения"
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
