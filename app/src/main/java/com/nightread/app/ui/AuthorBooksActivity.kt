package com.nightread.app.ui

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.nightread.app.R
import com.nightread.app.data.AppDatabase
import com.nightread.app.data.BookEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AuthorBooksActivity : BaseActivity() {

    private lateinit var rvBooks: RecyclerView
    private lateinit var adapter: BookAdapter
    private lateinit var selectionHelper: BookSelectionHelper

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_author_books)

        findViewById<StarryNightView>(R.id.starryOverlay)?.transparentBackground = true

        // Support Edge-to-Edge immersion and safe areas (Status Bar + Notch + 12dp spacing)
        val rootLayout = findViewById<android.view.View>(R.id.rootAuthorBooks)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { view, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.statusBars() or
                WindowInsetsCompat.Type.displayCutout()
            )
            val topPadding = insets.top + (12 * resources.displayMetrics.density).toInt()
            val bottomPadding = windowInsets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            view.setPadding(0, topPadding, 0, bottomPadding)
            windowInsets
        }

        val authorName = intent.getStringExtra("AUTHOR_NAME") ?: "Неизвестен"

        val glassHeader = findViewById<android.view.View>(R.id.glassHeader)
        rvBooks = findViewById(R.id.rvBooks)
        rvBooks.layoutManager = androidx.recyclerview.widget.GridLayoutManager(this, 3)

        adapter = BookAdapter(emptyList(), { book, coverView ->
            val intent = Intent(this, BookDetailActivity::class.java).apply {
                putExtra("BOOK_SHA1", book.sha1)
            }
            val options = androidx.core.app.ActivityOptionsCompat.makeSceneTransitionAnimation(
                this,
                coverView,
                "cover_${book.sha1}"
            )
            startActivity(intent, options.toBundle())
        })
        rvBooks.adapter = adapter

        selectionHelper = BookSelectionHelper(
            context = this,
            activity = this,
            glassHeader = glassHeader,
            adapter = adapter,
            lifecycleOwner = this,
            backPressedDispatcher = onBackPressedDispatcher,
            normalTitle = authorName,
            normalLeftIconRes = R.drawable.ic_arrow_back,
            onNormalLeftClick = { onBackPressedDispatcher.onBackPressed() }
        )

        loadBooks(authorName)
    }

    private fun loadBooks(author: String) {
        lifecycleScope.launch {
            val db = AppDatabase.getDatabase(this@AuthorBooksActivity)
            db.bookDao().getBooksByAuthor(author).collect { books ->
                adapter.updateData(books)
                selectionHelper.refreshHeaderUi()
            }
        }
    }
}
