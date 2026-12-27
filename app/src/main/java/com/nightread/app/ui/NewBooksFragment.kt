package com.nightread.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.nightread.app.MainActivity
import com.nightread.app.R
import com.nightread.app.data.AppDatabase
import com.nightread.app.data.BookEntity
import com.nightread.app.data.BookPreloader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class NewBooksFragment : Fragment() {

    private val booksState = mutableStateOf<List<BookEntity>>(emptyList())

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.activity_new_books, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val composeView = view.findViewById<ComposeView>(R.id.composeNewBooksView)
        composeView?.setContent {
            com.nightread.app.ui.theme.MyApplicationTheme {
                BookShelfComposeScreen(
                    title = getString(R.string.title_new_books),
                    books = booksState.value,
                    isBackArrow = false,
                    emptyTitle = "Новых книг пока нет",
                    emptySubtitle = "Недавно добавленные книги появятся здесь автоматически.",
                    emptyIcon = Icons.Default.NewReleases,
                    onLeftActionClicked = { (activity as? MainActivity)?.openDrawer() },
                    onBookClicked = { book ->
                        val ctx = context ?: return@BookShelfComposeScreen
                        BookPreloader.preload(ctx, book.sha1, book.filePath)
                        startActivity(
                            Intent(ctx, BookDetailActivity::class.java).apply {
                                putExtra("BOOK_SHA1", book.sha1)
                            }
                        )
                    },
                    onBooksDeleted = { loadNewBooks() }
                )
            }
        }

        loadNewBooks()
    }

    override fun onResume() {
        super.onResume()
        loadNewBooks()
    }

    private fun loadNewBooks() {
        val ctx = context?.applicationContext ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val newBooks = withContext(Dispatchers.IO) {
                AppDatabase.getDatabase(ctx).bookDao().getRecentlyAddedBooks()
            }
            booksState.value = newBooks
        }
    }
}
