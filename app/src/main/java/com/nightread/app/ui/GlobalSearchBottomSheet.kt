package com.nightread.app.ui

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.nightread.app.data.BookPreloader
import com.nightread.app.data.GlobalSearchEngine
import com.nightread.app.data.GlobalSearchFilter
import com.nightread.app.data.GlobalSearchOutput
import com.nightread.app.data.GlobalSearchResult
import com.nightread.app.data.SnippetMatch
import kotlinx.coroutines.delay

/**
 * Frosted dark-glass global search sheet across books, series, notes, quotes, and bookmarks.
 */
class GlobalSearchBottomSheet : DialogFragment() {

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val initialQuery = arguments?.getString(ARG_INITIAL_QUERY).orEmpty()
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                GlobalSearchSheetContent(
                    initialQuery = initialQuery,
                    onDismiss = { dismissAllowingStateLoss() },
                    onOpenBook = { book ->
                        BookPreloader.preload(requireContext(), book.sha1, book.filePath)
                        startActivity(
                            Intent(requireContext(), BookDetailActivity::class.java).apply {
                                putExtra("BOOK_SHA1", book.sha1)
                            }
                        )
                        dismissAllowingStateLoss()
                    },
                    onOpenReaderAtOffset = { sha1, charOffset ->
                        startActivity(
                            Intent(requireContext(), BookReaderActivity::class.java).apply {
                                putExtra("BOOK_SHA1", sha1)
                                if (charOffset >= 0) {
                                    putExtra("NAVIGATE_TO_OFFSET", charOffset)
                                }
                            }
                        )
                        dismissAllowingStateLoss()
                    }
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.apply {
            setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
            setGravity(Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            val dm = resources.displayMetrics
            val targetWidth = (dm.widthPixels * 0.96f).toInt().coerceAtMost((640 * dm.density).toInt())
            setLayout(targetWidth, WindowManager.LayoutParams.WRAP_CONTENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            setDimAmount(0.62f)
            setWindowAnimations(com.nightread.app.R.style.NightReadTopSheetAnimation)
            attributes = attributes.apply {
                y = (28 * dm.density).toInt()
            }
        }
    }

    companion object {
        private const val TAG = "GlobalSearchBottomSheet"
        private const val ARG_INITIAL_QUERY = "initial_query"

        fun show(fragmentManager: FragmentManager, initialQuery: String = "") {
            if (fragmentManager.isStateSaved) return
            val existing = fragmentManager.findFragmentByTag(TAG)
            if (existing is DialogFragment && existing.isAdded) return
            GlobalSearchBottomSheet().apply {
                if (initialQuery.isNotBlank()) {
                    arguments = Bundle().apply {
                        putString(ARG_INITIAL_QUERY, initialQuery)
                    }
                }
            }.show(fragmentManager, TAG)
        }
    }
}

private val GlassSheetBg = Color(0xF5141B2D)
private val GlassCardBg = Color(0xF21C253B)
private val GlassBorder = Color(0x38E5C07B)
private val GlassDivider = Color(0x22FFFFFF)
private val GoldAccent = Color(0xFFE5C07B)
private val TextPrimary = Color(0xFFF3F4F6)
private val TextSecondary = Color(0xFF9CA3AF)

@Composable
private fun GlobalSearchSheetContent(
    initialQuery: String,
    onDismiss: () -> Unit,
    onOpenBook: (com.nightread.app.data.BookEntity) -> Unit,
    onOpenReaderAtOffset: (String, Int) -> Unit
) {
    val context = LocalContext.current
    val focusRequester = remember { FocusRequester() }
    var query by remember { mutableStateOf(initialQuery) }
    var selectedFilter by remember { mutableStateOf(GlobalSearchFilter.ALL) }
    var isSearching by remember { mutableStateOf(false) }
    var output by remember { mutableStateOf(GlobalSearchOutput(query = "")) }
    var recentQueries by remember { mutableStateOf(GlobalSearchEngine.getRecentQueries(context)) }

    LaunchedEffect(Unit) {
        delay(80)
        runCatching { focusRequester.requestFocus() }
    }

    LaunchedEffect(query) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            output = GlobalSearchOutput(query = "")
            isSearching = false
            return@LaunchedEffect
        }
        isSearching = true
        delay(160)
        output = GlobalSearchEngine.searchAll(context, trimmed)
        isSearching = false
    }

    val saveQueryAndRun: (String) -> Unit = { q ->
        val cleaned = q.trim()
        if (cleaned.length >= 2) {
            GlobalSearchEngine.addRecentQuery(context, cleaned)
            recentQueries = GlobalSearchEngine.getRecentQueries(context)
        }
    }

    val filteredItems = remember(output, selectedFilter) {
        output.filtered(selectedFilter)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(GlassSheetBg)
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    colors = listOf(
                        GoldAccent.copy(alpha = 0.65f),
                        Color(0x33B0BEC5),
                        GlassBorder
                    )
                ),
                shape = RoundedCornerShape(24.dp)
            )
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Глобальный поиск",
                color = TextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Закрыть",
                    tint = TextSecondary
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester),
            placeholder = {
                Text(
                    text = "Книги, авторы, заметки, цитаты, закладки…",
                    color = TextSecondary,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    tint = GoldAccent
                )
            },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Очистить",
                            tint = TextSecondary
                        )
                    }
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { saveQueryAndRun(query) }),
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = GoldAccent,
                unfocusedBorderColor = Color(0x33FFFFFF),
                focusedTextColor = TextPrimary,
                unfocusedTextColor = TextPrimary,
                cursorColor = GoldAccent,
                focusedContainerColor = GlassCardBg,
                unfocusedContainerColor = GlassCardBg
            )
        )

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            GlobalSearchFilter.values().forEach { filter ->
                val count = when (filter) {
                    GlobalSearchFilter.ALL -> output.totalCount
                    GlobalSearchFilter.BOOKS -> output.books.size
                    GlobalSearchFilter.NOTES -> output.notes.size
                    GlobalSearchFilter.BOOKMARKS -> output.bookmarks.size
                }
                val isSelected = selectedFilter == filter
                val label = if (query.isNotBlank() && count > 0) "${filter.label} · $count" else filter.label
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (isSelected) GoldAccent else GlassCardBg)
                        .border(
                            width = 1.dp,
                            color = if (isSelected) GoldAccent else GlassDivider,
                            shape = RoundedCornerShape(999.dp)
                        )
                        .clickable { selectedFilter = filter }
                        .padding(horizontal = 13.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = label,
                        color = if (isSelected) Color(0xFF12141A) else TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (query.trim().isEmpty()) {
            if (recentQueries.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Недавние запросы",
                        color = TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "Очистить",
                        color = GoldAccent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable {
                                GlobalSearchEngine.clearRecentQueries(context)
                                recentQueries = emptyList()
                            }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    recentQueries.forEach { item ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(GlassCardBg)
                                .border(1.dp, GlassDivider, RoundedCornerShape(12.dp))
                                .clickable { query = item }
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                        ) {
                            Text(
                                text = item,
                                color = TextPrimary,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            } else {
                Text(
                    text = "Введите слово или фразу для поиска по всей библиотеке, заметкам, цитатам и закладкам.",
                    color = TextSecondary,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(vertical = 18.dp, horizontal = 4.dp)
                )
            }
        } else if (isSearching) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    color = GoldAccent,
                    strokeWidth = 2.5.dp
                )
            }
        } else if (filteredItems.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Ничего не найдено",
                    color = TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Попробуйте изменить запрос или выбрать вкладку «Все»",
                    color = TextSecondary,
                    fontSize = 12.sp
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 4.dp)
            ) {
                items(
                    items = filteredItems,
                    key = { item ->
                        when (item) {
                            is GlobalSearchResult.BookHit -> "book_${item.book.sha1}"
                            is GlobalSearchResult.NoteHit -> "note_${item.note.id}"
                            is GlobalSearchResult.BookmarkHit -> "bm_${item.bookmark.id}"
                        }
                    }
                ) { item ->
                    when (item) {
                        is GlobalSearchResult.BookHit -> BookResultRow(item) {
                            saveQueryAndRun(query)
                            onOpenBook(item.book)
                        }
                        is GlobalSearchResult.NoteHit -> NoteResultRow(item) {
                            saveQueryAndRun(query)
                            onOpenReaderAtOffset(item.resolvedBookSha1, item.note.charOffset)
                        }
                        is GlobalSearchResult.BookmarkHit -> BookmarkResultRow(item) {
                            saveQueryAndRun(query)
                            onOpenReaderAtOffset(item.bookmark.bookSha1, item.bookmark.charOffset)
                        }
                    }
                }
            }
        }
    }
}

private fun highlightSnippet(snippet: SnippetMatch): AnnotatedString {
    return buildAnnotatedString {
        append(snippet.text)
        if (snippet.matchStart in 0..snippet.text.length &&
            snippet.matchEnd in (snippet.matchStart + 1)..snippet.text.length
        ) {
            addStyle(
                style = SpanStyle(
                    color = Color(0xFF12141A),
                    background = GoldAccent.copy(alpha = 0.88f),
                    fontWeight = FontWeight.SemiBold
                ),
                start = snippet.matchStart,
                end = snippet.matchEnd
            )
        }
    }
}

@Composable
private fun BookResultRow(hit: GlobalSearchResult.BookHit, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(GlassCardBg)
            .border(1.dp, GlassDivider, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Default.MenuBook,
            contentDescription = null,
            tint = GoldAccent,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (hit.matchedFieldLabel == null && hit.snippet != null) {
                    highlightSnippet(hit.snippet)
                } else {
                    AnnotatedString(hit.book.title)
                },
                color = TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val subtitle = buildString {
                if (!hit.book.author.isNullOrBlank()) append(hit.book.author)
                if (!hit.book.series.isNullOrBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append(hit.book.series)
                }
                if (isEmpty()) append(hit.book.category)
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = TextSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (hit.matchedFieldLabel != null && hit.snippet != null) {
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = buildAnnotatedString {
                        append("${hit.matchedFieldLabel}: ")
                        append(highlightSnippet(hit.snippet))
                    },
                    color = TextSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun NoteResultRow(hit: GlobalSearchResult.NoteHit, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(GlassCardBg)
            .border(1.dp, GlassDivider, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = Icons.Default.Notes,
            contentDescription = null,
            tint = GoldAccent,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(20.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (hit.isQuoteOnly) "Цитата" else "Заметка",
                    color = GoldAccent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "· ${hit.note.bookTitle}",
                    color = TextSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = highlightSnippet(hit.snippet),
                color = TextPrimary,
                fontSize = 13.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            hit.secondarySnippet?.let { secondary ->
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = highlightSnippet(secondary),
                    color = TextSecondary,
                    fontSize = 12.sp,
                    fontStyle = FontStyle.Italic,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun BookmarkResultRow(hit: GlobalSearchResult.BookmarkHit, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(GlassCardBg)
            .border(1.dp, GlassDivider, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = Icons.Default.Bookmark,
            contentDescription = null,
            tint = GoldAccent,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(20.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Закладка · стр. ${hit.bookmark.pageIndex + 1}",
                    color = GoldAccent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "· ${hit.displayBookTitle}",
                    color = TextSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = highlightSnippet(hit.snippet),
                color = TextPrimary,
                fontSize = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
