package com.nightread.app.ui

import android.content.Intent
import android.os.Bundle
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.nightread.app.R
import com.nightread.app.data.AppDatabase
import com.nightread.app.data.BookPreloader

class AuthorBooksActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_author_books)

        findViewById<StarryNightView>(R.id.starryOverlay)?.transparentBackground = true

        val rootLayout = findViewById<android.view.View>(R.id.rootAuthorBooks)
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

        val authorName = intent.getStringExtra("AUTHOR_NAME") ?: "Неизвестен"

        val composeView = findViewById<ComposeView>(R.id.composeAuthorBooksView)
        composeView?.setContent {
            com.nightread.app.ui.theme.MyApplicationTheme {
                val booksFlow = remember(authorName) {
                    AppDatabase.getDatabase(applicationContext).bookDao().getBooksByAuthor(authorName)
                }
                val books by booksFlow.collectAsState(initial = emptyList())

                BookShelfComposeScreen(
                    title = authorName,
                    books = books,
                    isBackArrow = true,
                    emptyTitle = "У этого автора нет книг",
                    emptyIcon = Icons.Default.Person,
                    onLeftActionClicked = { onBackPressedDispatcher.onBackPressed() },
                    onBookClicked = { book ->
                        BookPreloader.preload(this@AuthorBooksActivity, book.sha1, book.filePath)
                        startActivity(
                            Intent(this@AuthorBooksActivity, BookDetailActivity::class.java).apply {
                                putExtra("BOOK_SHA1", book.sha1)
                            }
                        )
                    }
                )
            }
        }
    }
}
