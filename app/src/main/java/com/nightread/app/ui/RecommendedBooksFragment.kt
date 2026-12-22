package com.nightread.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import com.nightread.app.MainActivity
import com.nightread.app.R
import com.nightread.app.data.BookEntity
import com.nightread.app.data.BookPreloader
import com.nightread.app.data.BookReadingStatus
import com.nightread.app.data.SettingsManager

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
    val colorScheme = MaterialTheme.colorScheme
    val goldAccent = Color(0xFFE5C07B)
    val glassBorder = Color.White.copy(alpha = 0.16f)

    // MainActivity already applies system bar insets to fragment_container,
    // so we omit statusBarsPadding/navigationBarsPadding to match LibraryScreen.
    Column(
        modifier = Modifier.fillMaxSize()
    ) {
        // Стекломорфная шапка в стиле Библиотеки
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
                            .clickable(onClick = onMenuClicked),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Menu,
                            contentDescription = stringResource(R.string.drawer_recommended),
                            tint = colorScheme.tertiary,
                            modifier = Modifier.size(19.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Column {
                        Text(
                            text = stringResource(R.string.recommended_title),
                            color = colorScheme.onSurface,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.1.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (books.isNotEmpty()) {
                            Text(
                                text = "${books.size} книг",
                                color = colorScheme.secondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                if (books.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF222C44).copy(alpha = 0.5f))
                            .clickable(onClick = onToggleViewMode),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isGridView) Icons.Default.ViewAgenda else Icons.Default.GridView,
                            contentDescription = null,
                            tint = colorScheme.tertiary.copy(alpha = 0.9f),
                            modifier = Modifier.size(16.dp)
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
            val infiniteTransition = rememberInfiniteTransition(label = "recommended_cover_pulse")
            val pulseScale by infiniteTransition.animateFloat(
                initialValue = 1.0f,
                targetValue = 1.03f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "recommended_pulse_scale"
            )
            val glowAlpha by infiniteTransition.animateFloat(
                initialValue = 0.25f,
                targetValue = 0.55f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "recommended_glow_alpha"
            )

            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)
            ) {
                items(books, key = { it.sha1 }) { book ->
                    GlassBookCard(
                        book = book,
                        pulseScale = pulseScale,
                        glowAlpha = glowAlpha,
                        onClicked = { onBookClicked(book) }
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
                items(books, key = { it.sha1 }) { book ->
                    GlassBookRowItem(
                        book = book,
                        onClicked = { onBookClicked(book) }
                    )
                }
            }
        }
    }
}
