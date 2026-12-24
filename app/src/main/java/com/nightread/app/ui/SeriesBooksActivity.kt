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
import com.nightread.app.data.BookDeduplicator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.Locale

class SeriesBooksActivity : BaseActivity() {

    private lateinit var rvBooks: RecyclerView
    private lateinit var adapter: BookAdapter
    private lateinit var selectionHelper: BookSelectionHelper

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_series_books)

        findViewById<StarryNightView>(R.id.starryOverlay)?.transparentBackground = true

        // Support Edge-to-Edge immersion and safe areas (Status Bar + Notch + 12dp spacing)
        val rootLayout = findViewById<android.view.View>(R.id.rootSeriesBooks)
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

        val seriesName = intent.getStringExtra("SERIES_NAME") ?: "Неизвестная"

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
            normalTitle = seriesName,
            normalLeftIconRes = R.drawable.ic_arrow_back,
            onNormalLeftClick = { onBackPressedDispatcher.onBackPressed() }
        )

        loadBooks(seriesName)
    }

    private fun loadBooks(series: String) {
        val targetNorm = BookDeduplicator.normalizeSeries(series)
        lifecycleScope.launch {
            val db = AppDatabase.getDatabase(this@SeriesBooksActivity)
            db.bookDao().getAllBooks()
                .map { allBooks ->
                    allBooks
                        .filter { book ->
                            if (targetNorm.isNotEmpty()) {
                                BookDeduplicator.normalizeSeries(book.series) == targetNorm
                            } else {
                                book.series?.trim()?.equals(series.trim(), ignoreCase = true) == true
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
                .collect { books ->
                    adapter.updateData(books)
                    val readCount = books.count { com.nightread.app.data.BookReadingStatus.isFinished(it) }
                    val newTitle = if (books.isNotEmpty()) {
                        "$series • $readCount/${books.size} прочит."
                    } else {
                        series
                    }
                    selectionHelper.updateNormalTitle(newTitle)
                    selectionHelper.refreshHeaderUi()
                }
        }
    }
}
