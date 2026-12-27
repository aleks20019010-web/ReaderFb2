package com.nightread.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ComposeView
import androidx.fragment.app.Fragment
import com.nightread.app.MainActivity
import com.nightread.app.R
import com.nightread.app.data.AppDatabase
import com.nightread.app.data.BookPreloader

class FavoriteBooksFragment : Fragment() {

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.activity_favorite_books, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val composeView = view.findViewById<ComposeView>(R.id.composeFavoriteBooksView)
        composeView?.setContent {
            com.nightread.app.ui.theme.MyApplicationTheme {
                val appCtx = requireContext().applicationContext
                val booksFlow = remember(appCtx) {
                    AppDatabase.getDatabase(appCtx).bookDao().getFavoriteBooks()
                }
                val books by booksFlow.collectAsState(initial = emptyList())

                BookShelfComposeScreen(
                    title = getString(R.string.drawer_favorites),
                    books = books,
                    isBackArrow = false,
                    emptyTitle = "Список избранного пуст",
                    emptySubtitle = "Отмечайте любимые книги сердечком на экране описания.",
                    emptyIcon = Icons.Default.FavoriteBorder,
                    onLeftActionClicked = { (activity as? MainActivity)?.openDrawer() },
                    onBookClicked = { book ->
                        val ctx = context ?: return@BookShelfComposeScreen
                        BookPreloader.preload(ctx, book.sha1, book.filePath)
                        startActivity(
                            Intent(ctx, BookDetailActivity::class.java).apply {
                                putExtra("BOOK_SHA1", book.sha1)
                            }
                        )
                    }
                )
            }
        }
    }
}
