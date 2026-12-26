package com.nightread.app.ui

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.nightread.app.data.BookEntity
import com.nightread.app.data.SettingsManager
import com.nightread.app.ui.customlayout.ReaderChapterExtractor
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BookViewModelAndReaderDocumentTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences("reader_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        app.getSharedPreferences("reader_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    // -------------------------------------------------------------------------
    // BookViewModel
    // -------------------------------------------------------------------------

    @Test
    fun bookViewModel_updatesSearchSortSeriesGroupingAndSortsBooks() {
        val vm = BookViewModel(app)

        assertEquals("", vm.searchQuery.value)
        vm.setSearchQuery("Солярис")
        assertEquals("Солярис", vm.searchQuery.value)

        vm.setSortOption("title_asc")
        assertEquals("title_asc", vm.sortOption.value)
        assertEquals("title_asc", SettingsManager.getSortOption(app))

        val initialGroup = vm.groupBySeries.value
        val toggled = vm.toggleGroupBySeries()
        assertEquals(!initialGroup, toggled)
        assertEquals(toggled, vm.groupBySeries.value)
        assertEquals(toggled, SettingsManager.isLibrarySeriesGroupingEnabled(app))

        vm.setGroupBySeries(false)
        assertFalse(vm.groupBySeries.value)

        val sorted = vm.sortBooks(
            listOf(
                BookEntity(sha1 = "b", title = "Якорь", author = "А"),
                BookEntity(sha1 = "a", title = "Азбука", author = "Б")
            ),
            "title_asc"
        )
        assertEquals(listOf("Азбука", "Якорь"), sorted.map { it.title })

        vm.cancelAllScanningTasks()
        assertFalse(vm.isScanning)
    }

    // -------------------------------------------------------------------------
    // ReaderChapterExtractor (ReaderDocument.kt)
    // -------------------------------------------------------------------------

    @Test
    fun readerChapterExtractor_splitsChaptersStripsMarkupAndHandlesEmptyInput() = runTest {
        assertTrue(ReaderChapterExtractor.parseChapters("").isEmpty())

        val text = buildString {
            appendLine("Предисловие автора без заголовка.")
            appendLine()
            appendLine("[CHAPTER]Глава 1. Утро[/CHAPTER]")
            appendLine("Первый абзац первой главы.")
            appendLine("<h1>Вторая часть</h1>")
            appendLine("Содержимое второй части.")
            appendLine("III. Эпилог")
            appendLine("Финальные строки.")
        }

        val chapters = ReaderChapterExtractor.parseChapters(text)
        assertEquals(4, chapters.size)
        assertEquals("Начало книги", chapters[0].title)
        assertEquals("Глава 1. Утро", chapters[1].title)
        assertEquals("Вторая часть", chapters[2].title)
        assertEquals("III. Эпилог", chapters[3].title)

        // Offsets must be contiguous and cover the entire document
        assertEquals(0, chapters.first().startOffset)
        assertEquals(text.length, chapters.last().endOffset)
        for (i in 0 until chapters.size - 1) {
            assertEquals(chapters[i].endOffset, chapters[i + 1].startOffset)
            assertEquals(i, chapters[i].chapterIndex)
        }
    }

    @Test
    fun readerChapterExtractor_handlesSingleChapterAndLongTitleTruncation() = runTest {
        val longHeading = "Глава " + "А".repeat(65)
        val doc = "$longHeading\nКороткий текст."
        val chapters = ReaderChapterExtractor.parseChapters(doc)
        assertEquals(1, chapters.size)
        assertTrue(chapters[0].title.length <= 60)
        assertEquals(0, chapters[0].startOffset)
        assertEquals(doc.length, chapters[0].endOffset)
    }
}
