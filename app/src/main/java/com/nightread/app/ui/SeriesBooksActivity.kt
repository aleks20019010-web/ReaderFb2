package com.nightread.app.ui

import android.content.Intent
import android.os.Bundle
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.nightread.app.R
import com.nightread.app.data.AppDatabase
import com.nightread.app.data.BookDeduplicator
import com.nightread.app.data.BookPreloader
import com.nightread.app.data.BookReadingStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.util.Locale

class SeriesBooksActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_series_books)

        findViewById<StarryNightView>(R.id.starryOverlay)?.transparentBackground = true

        val rootLayout = findViewById<android.view.View>(R.id.rootSeriesBooks)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { view, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.statusBars() or
                    WindowInsetsCompat.Type.displayCutout()
            )
            val bottomPadding = windowInsets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            view.setPadding(0, insets.top, 0, bottomPadding)
            windowInsets
        }

        val seriesName = intent.getStringExtra("SERIES_NAME") ?: "Неизвестная"
        val targetNorm = BookDeduplicator.normalizeSeries(seriesName)

        val composeView = findViewById<ComposeView>(R.id.composeSeriesBooksView)
        composeView?.setContent {
            com.nightread.app.ui.theme.MyApplicationTheme {
                val booksFlow = remember(seriesName, targetNorm) {
                    AppDatabase.getDatabase(applicationContext).bookDao().getAllBooks()
                        .map { allBooks ->
                            allBooks
                                .filter { book ->
                                    if (targetNorm.isNotEmpty()) {
                                        BookDeduplicator.normalizeSeries(book.series) == targetNorm
                                    } else {
                                        book.series?.trim()?.equals(seriesName.trim(), ignoreCase = true) == true
                                    }
                                }
                                .sortedWith(
                                    compareBy(
                                        { it.seriesIndex ?: Int.MAX_VALUE },
                                        { it.title.lowercase(Locale.ROOT) }
                                    )
                                )
                        }
                        .flowOn(Dispatchers.Default)
                }
                val books by booksFlow.collectAsState(initial = emptyList())
                val readCount = remember(books) { books.count { BookReadingStatus.isFinished(it) } }
                val subtitle = if (books.isNotEmpty()) {
                    "$readCount/${books.size} прочит."
                } else {
                    "0 книг"
                }

                BookShelfComposeScreen(
                    title = seriesName,
                    subtitleOverride = subtitle,
                    books = books,
                    isBackArrow = true,
                    emptyTitle = "В этой серии нет книг",
                    emptyIcon = Icons.Default.CollectionsBookmark,
                    onLeftActionClicked = { onBackPressedDispatcher.onBackPressed() },
                    onBookClicked = { book ->
                        BookPreloader.preload(this@SeriesBooksActivity, book.sha1, book.filePath)
                        startActivity(
                            Intent(this@SeriesBooksActivity, BookDetailActivity::class.java).apply {
                                putExtra("BOOK_SHA1", book.sha1)
                            }
                        )
                    }
                )
            }
        }
    }
}
