package com.nightread.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.nightread.app.MainActivity
import com.nightread.app.R
import com.nightread.app.data.AppDatabase
import kotlinx.coroutines.launch

class NewBooksFragment : Fragment() {

    private lateinit var rvNewBooks: RecyclerView
    private lateinit var adapter: BookAdapter
    private lateinit var selectionHelper: BookSelectionHelper

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.activity_new_books, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        GalaxyBgHelper.applyBackground(view)

        val glassHeader = view.findViewById<View>(R.id.glassHeader)
        rvNewBooks = view.findViewById(R.id.rvNewBooks)
        rvNewBooks.layoutManager = GridLayoutManager(requireContext(), 3)

        adapter = BookAdapter(
            books = emptyList(),
            onOpenBook = { book, coverView ->
                val intent = Intent(requireContext(), BookDetailActivity::class.java).apply {
                    putExtra("BOOK_SHA1", book.sha1)
                }
                val options = androidx.core.app.ActivityOptionsCompat.makeSceneTransitionAnimation(
                    requireActivity(),
                    coverView,
                    "cover_${book.sha1}"
                )
                startActivity(intent, options.toBundle())
            }
        )
        rvNewBooks.adapter = adapter

        selectionHelper = BookSelectionHelper(
            context = requireContext(),
            activity = activity,
            glassHeader = glassHeader,
            adapter = adapter,
            lifecycleOwner = viewLifecycleOwner,
            backPressedDispatcher = requireActivity().onBackPressedDispatcher,
            normalTitle = getString(R.string.title_new_books),
            normalLeftIconRes = R.drawable.ic_action_menu,
            onNormalLeftClick = { (activity as? MainActivity)?.openDrawer() },
            onBooksDeleted = { loadNewBooks() }
        )

        loadNewBooks()
    }

    override fun onResume() {
        super.onResume()
        loadNewBooks()
    }

    private fun loadNewBooks() {
        viewLifecycleOwner.lifecycleScope.launch {
            val db = AppDatabase.getDatabase(requireContext())
            val newBooks = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                db.bookDao().getRecentlyAddedBooks()
            }
            adapter.updateData(newBooks)
            selectionHelper.refreshHeaderUi()
        }
    }
}
