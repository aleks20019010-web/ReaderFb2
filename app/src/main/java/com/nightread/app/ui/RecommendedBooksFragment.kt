package com.nightread.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import coil.compose.AsyncImage
import com.nightread.app.MainActivity
import com.nightread.app.R
import com.nightread.app.data.BookEntity
import com.nightread.app.data.BookPreloader
import com.nightread.app.data.BookReadingStatus
import com.nightread.app.data.SettingsManager
import java.io.File

class RecommendedBooksFragment : Fragment() {

    private val viewModel: BookViewModel by activityViewModels()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return inflater.inflate(R.layout.fragment_recommended_books, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val composeView = view.findViewById<ComposeView>(R.id.composeRecommendedView)
        composeView?.setContent {
            com.nightread.app.ui.theme.MyApplicationTheme {
                val books by viewModel.recommendedBooks.collectAsState()
                var isGridView by remember {
                    mutableStateOf(SettingsManager.isLibraryGridView(requireContext()))
                }

                androidx.compose.runtime.LaunchedEffect(books) {
                    if (books.isNotEmpty()) {
                        viewModel.recordRecommendationExposure(
                            books.filter { !BookReadingStatus.hasStartedReading(it) }.take(10).map { it.sha1 }
                        )
                    }
                }

                RecommendedBooksScreen(
                    books = books,
                    isGridView = isGridView,
                    onToggleViewMode = {
                        isGridView = !isGridView
                        SettingsManager.setLibraryGridView(requireContext(), isGridView)
                    },
                    onMenuClicked = { (activity as? MainActivity)?.openDrawer() },
                    onBookClicked = { book ->
                        val ctx = context ?: return@RecommendedBooksScreen
                        BookPreloader.preload(ctx, book.sha1, book.filePath)
                        viewModel.openBook(book)
                        val intent = Intent(ctx, BookDetailActivity::class.java).apply {
                            putExtra("BOOK_SHA1", book.sha1)
                        }
                        startActivity(intent)
                    },
                    onGoToLibrary = {
                        (activity as? MainActivity)?.openLibraryFragment("all")
                    }
                )
            }
        }
    }
}

@Composable
private fun RecommendedBooksScreen(
    books: List<BookEntity>,
    isGridView: Boolean,
    onToggleViewMode: () -> Unit,
    onMenuClicked: () -> Unit,
    onBookClicked: (BookEntity) -> Unit,
    onGoToLibrary: () -> Unit
) {
    val goldAccent = Color(0xFFE5C07B)
    val glassBorder = Color.White.copy(alpha = 0.16f)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Компактная стекломорфная шапка
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFF1F2A44).copy(alpha = 0.80f),
                            Color(0xFF121828).copy(alpha = 0.74f)
                        )
                    )
                )
                .border(1.dp, glassBorder, RoundedCornerShape(18.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onMenuClicked,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Default.Menu,
                        contentDescription = stringResource(R.string.drawer_recommended),
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                }

                Spacer(modifier = Modifier.width(6.dp))

                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.recommended_title),
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (books.isNotEmpty()) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "· ${books.size}",
                            color = goldAccent.copy(alpha = 0.9f),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }

                if (books.isNotEmpty()) {
                    IconButton(
                        onClick = onToggleViewMode,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                    ) {
                        Icon(
                            imageVector = if (isGridView) {
                                Icons.AutoMirrored.Filled.ViewList
                            } else {
                                Icons.Default.GridView
                            },
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }
            }
        }

        if (books.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    color = Color(0xFF141B2D).copy(alpha = 0.74f),
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, glassBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.MenuBook,
                            contentDescription = null,
                            tint = goldAccent,
                            modifier = Modifier.size(40.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = stringResource(R.string.recommended_empty_title),
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.recommended_empty_subtitle),
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(
                            onClick = onGoToLibrary,
                            colors = ButtonDefaults.buttonColors(containerColor = goldAccent),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.recommended_open_library),
                                color = Color(0xFF12141A),
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        } else if (isGridView) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(books, key = { it.sha1 }) { book ->
                    CompactRecommendedGridCard(
                        book = book,
                        onClick = { onBookClicked(book) }
                    )
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(books, key = { it.sha1 }) { book ->
                    CompactRecommendedRowCard(
                        book = book,
                        onClick = { onBookClicked(book) }
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactRecommendedGridCard(
    book: BookEntity,
    onClick: () -> Unit
) {
    val goldAccent = Color(0xFFE5C07B)
    val coverUri = remember(book.coverPath) { resolveCoverUri(book.coverPath) }
    val fallbackGradient = remember(book.coverGradientStart, book.coverGradientEnd) {
        buildFallbackBrush(book.coverGradientStart, book.coverGradientEnd)
    }
    val progress = remember(book.currentProgressChar, book.currentPageIndex, book.totalCharacters) {
        BookReadingStatus.progressFraction(book)
    }
    val initialLetter = remember(book.title) {
        book.title.trim().firstOrNull()?.uppercase() ?: "К"
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(216.dp)
            .shadow(8.dp, RoundedCornerShape(14.dp))
            .clip(RoundedCornerShape(14.dp))
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF1E273D).copy(alpha = 0.80f),
                        Color(0xFF111827).copy(alpha = 0.90f)
                    )
                )
            )
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(144.dp)
                    .padding(start = 7.dp, end = 7.dp, top = 7.dp, bottom = 5.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(fallbackGradient),
                contentAlignment = Alignment.Center
            ) {
                if (coverUri != null) {
                    AsyncImage(
                        model = coverUri,
                        contentDescription = book.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(
                        text = initialLetter,
                        color = Color.White.copy(alpha = 0.82f),
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 8.dp)
            ) {
                Text(
                    text = book.title.ifBlank { stringResource(R.string.recommended_untitled) },
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 14.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = book.author?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.recommended_unknown_author),
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (progress > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp)
                        .background(Color.White.copy(alpha = 0.12f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(progress.coerceIn(0.03f, 1f))
                            .background(goldAccent)
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactRecommendedRowCard(
    book: BookEntity,
    onClick: () -> Unit
) {
    val goldAccent = Color(0xFFE5C07B)
    val colorScheme = MaterialTheme.colorScheme
    val coverUri = remember(book.coverPath) { resolveCoverUri(book.coverPath) }
    val progress = remember(book.currentProgressChar, book.currentPageIndex, book.totalCharacters) {
        BookReadingStatus.progressFraction(book)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(78.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(
                Brush.horizontalGradient(
                    colors = listOf(
                        Color(0xFF202A42).copy(alpha = 0.80f),
                        Color(0xFF131A2B).copy(alpha = 0.90f)
                    )
                )
            )
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(44.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF2E3B55)),
                contentAlignment = Alignment.Center
            ) {
                if (coverUri != null) {
                    AsyncImage(
                        model = coverUri,
                        contentDescription = book.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Book,
                        contentDescription = null,
                        tint = colorScheme.tertiary.copy(alpha = 0.7f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = book.title.ifBlank { stringResource(R.string.recommended_untitled) },
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = book.author?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.recommended_unknown_author),
                    color = Color.White.copy(alpha = 0.68f),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (progress > 0f) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(Color.White.copy(alpha = 0.1f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(progress.coerceIn(0.03f, 1f))
                        .background(goldAccent)
                )
            }
        }
    }
}

private fun resolveCoverUri(coverPath: String?): Uri? {
    if (coverPath.isNullOrBlank()) return null
    return try {
        val file = File(coverPath)
        if (file.exists() && file.length() > 0L) Uri.fromFile(file) else null
    } catch (_: Exception) {
        null
    }
}

private fun buildFallbackBrush(startHex: String, endHex: String): Brush {
    val start = try {
        Color(android.graphics.Color.parseColor(startHex))
    } catch (_: Exception) {
        Color(0xFF1A233A)
    }
    val end = try {
        Color(android.graphics.Color.parseColor(endHex))
    } catch (_: Exception) {
        Color(0xFF0D121F)
    }
    return Brush.linearGradient(listOf(start, end))
}
