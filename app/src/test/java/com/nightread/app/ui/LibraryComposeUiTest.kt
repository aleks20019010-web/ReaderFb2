package com.nightread.app.ui

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.nightread.app.R
import com.nightread.app.data.BookEntity
import com.nightread.app.data.LibraryDisplayItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w720dp-h1024dp")
class LibraryComposeUiTest {

    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain
        .outerRule(EnsureComponentActivityRule())
        .around(composeRule)

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private fun sampleBook(
        sha1: String,
        title: String,
        author: String = "Фёдор Достоевский",
        series: String? = null,
        seriesIndex: Int? = null,
        currentProgressChar: Int = 0,
        totalCharacters: Int = 1000
    ) = BookEntity(
        sha1 = sha1,
        title = title,
        author = author,
        series = series,
        seriesIndex = seriesIndex,
        currentProgressChar = currentProgressChar,
        totalCharacters = totalCharacters
    )

    @Test
    fun emptyLibrary_showsEmptyStateAndInvokesScanCallback() {
        var scanClicks = 0

        composeRule.setContent {
            MaterialTheme {
                LibraryComposeUI(
                    books = emptyList(),
                    onScanClicked = { scanClicks++ },
                    onMenuClicked = {},
                    onBookClicked = {}
                )
            }
        }

        composeRule.onNodeWithText("Библиотека").assertIsDisplayed()
        composeRule.onNodeWithText("0 книг").assertIsDisplayed()
        composeRule.onNodeWithText("Библиотека пуста").assertIsDisplayed()

        composeRule.onNodeWithText("Сканировать").performClick()
        composeRule.waitForIdle()

        assertEquals(1, scanClicks)
    }

    @Test
    fun shelfFilteredEmptyState_showsShelfMessageAndResetsFilter() {
        var selectedFilter by mutableStateOf("sci_fi")

        composeRule.setContent {
            MaterialTheme {
                LibraryComposeUI(
                    books = emptyList(),
                    displayItems = emptyList(),
                    shelfFilters = listOf("__all__" to "Все", "sci_fi" to "Фантастика"),
                    selectedShelfFilter = selectedFilter,
                    onShelfFilterSelected = { selectedFilter = it },
                    onScanClicked = {},
                    onMenuClicked = {},
                    onBookClicked = {}
                )
            }
        }

        composeRule.onNodeWithText(context.getString(R.string.shelf_empty_title)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.shelf_show_all_button)).performClick()
        composeRule.waitForIdle()

        assertEquals("__all__", selectedFilter)
    }

    @Test
    fun gridAndListModes_renderBooksAndSeriesAndDispatchTopBarCallbacks() {
        val book1 = sampleBook("b1", "Дюна", author = "Фрэнк Герберт", series = "Хроники Дюны", seriesIndex = 1, currentProgressChar = 990)
        val book2 = sampleBook("b2", "Мессия Дюны", author = "Фрэнк Герберт", series = "Хроники Дюны", seriesIndex = 2, currentProgressChar = 200)
        val standalone = sampleBook("s1", "Солярис", author = "Станислав Лем")
        val seriesGroup = LibraryDisplayItem.SeriesGroup(
            seriesName = "Хроники Дюны",
            books = listOf(book1, book2),
            leadBook = book1,
            finishedCount = 1,
            readingCount = 1,
            commonAuthor = "Фрэнк Герберт",
            stackCoverPaths = emptyList()
        )
        val items = listOf(seriesGroup, LibraryDisplayItem.SingleBook(standalone))

        var isGrid by mutableStateOf(true)
        var clickedBook: BookEntity? = null
        var clickedSeries: LibraryDisplayItem.SeriesGroup? = null
        var sortClicks = 0
        var groupingToggles = 0

        composeRule.setContent {
            MaterialTheme {
                LibraryComposeUI(
                    books = listOf(book1, book2, standalone),
                    displayItems = items,
                    isGridView = isGrid,
                    isSeriesGroupingEnabled = true,
                    onToggleSeriesGrouping = { groupingToggles++ },
                    onViewModeClicked = { isGrid = !isGrid },
                    onSortClicked = { sortClicks++ },
                    onScanClicked = {},
                    onMenuClicked = {},
                    onBookClicked = { clickedBook = it },
                    onSeriesClicked = { clickedSeries = it }
                )
            }
        }

        val seriesSubtitle = context.getString(R.string.library_series_card_subtitle, 1, 2)
        val groupSeriesToggleDesc = context.getString(R.string.library_group_series_toggle)

        composeRule.onNodeWithText("3 книг").assertIsDisplayed()
        composeRule.onNodeWithText("Хроники Дюны").assertIsDisplayed()
        composeRule.onNodeWithText(seriesSubtitle).assertIsDisplayed()
        composeRule.onNodeWithText("Солярис").assertIsDisplayed()

        composeRule.onNodeWithText("Солярис").performClick()
        composeRule.onNodeWithText("Хроники Дюны").performClick()
        composeRule.onNodeWithContentDescription("Сортировка").performClick()
        composeRule.onNodeWithContentDescription(groupSeriesToggleDesc).performClick()
        composeRule.onNodeWithContentDescription("Смена вида").performClick()
        composeRule.waitForIdle()

        assertEquals("s1", clickedBook?.sha1)
        assertEquals("Хроники Дюны", clickedSeries?.seriesName)
        assertEquals(1, sortClicks)
        assertEquals(1, groupingToggles)
        assertEquals(false, isGrid)

        // List mode should render GlassBookRowItem & GlassSeriesRowItem
        composeRule.onNodeWithText("Фрэнк Герберт • $seriesSubtitle").assertIsDisplayed()
        composeRule.onNodeWithText("Станислав Лем").assertIsDisplayed()
    }

    @Test
    fun searchBar_updatesQueryTriggersGlobalSearchAndCloses() {
        var queryState by mutableStateOf("")
        var searchActive by mutableStateOf(true)
        var globalSearchClicks = 0

        composeRule.setContent {
            MaterialTheme {
                LibraryComposeUI(
                    books = listOf(sampleBook("b1", "Преступление и наказание")),
                    isSearchActive = searchActive,
                    searchQuery = queryState,
                    onSearchQueryChanged = { queryState = it },
                    onSearchActiveChanged = { searchActive = it },
                    onGlobalSearchClicked = { globalSearchClicks++ },
                    onScanClicked = {},
                    onMenuClicked = {},
                    onBookClicked = {}
                )
            }
        }

        composeRule.onNode(hasSetTextAction()).performTextInput("Преступление")
        composeRule.onNodeWithText("Поиск по всем книгам, заметкам и закладкам").performClick()
        composeRule.waitForIdle()

        assertEquals("Преступление", queryState)
        assertEquals(1, globalSearchClicks)

        composeRule.onNodeWithContentDescription("Закрыть поиск").performClick()
        composeRule.waitForIdle()

        assertEquals("", queryState)
        assertEquals(false, searchActive)
    }

    @Test
    fun selectionMode_showsCountAndTriggersBatchActions() {
        val books = listOf(
            sampleBook("b1", "Идиот"),
            sampleBook("b2", "Бесы")
        )
        var shelvesClicks = 0
        var statusClicks = 0
        var favoriteClicks = 0
        var wantClicks = 0
        var deleteClicks = 0
        var selectAllClicks = 0
        var exitClicks = 0

        composeRule.setContent {
            MaterialTheme {
                var selected by remember { mutableStateOf(setOf("b1")) }
                LibraryComposeUI(
                    books = books,
                    isSelectionMode = true,
                    selectedSha1s = selected,
                    onToggleSelection = { b ->
                        selected = if (b.sha1 in selected) selected - b.sha1 else selected + b.sha1
                    },
                    onBatchShelvesClicked = { shelvesClicks++ },
                    onBatchStatusClicked = { statusClicks++ },
                    onBatchFavoriteClicked = { favoriteClicks++ },
                    onBatchWantToReadClicked = { wantClicks++ },
                    onBatchDeleteClicked = { deleteClicks++ },
                    onSelectAllClicked = { selectAllClicks++ },
                    onExitSelectionMode = { exitClicks++ },
                    onScanClicked = {},
                    onMenuClicked = {},
                    onBookClicked = {}
                )
            }
        }

        composeRule.onNodeWithText("Выбрано: 1").assertIsDisplayed()
        composeRule.onNodeWithText("из 2 книг").assertIsDisplayed()

        composeRule.onNodeWithText(context.getString(R.string.batch_action_shelves)).performClick()
        composeRule.onNodeWithText(context.getString(R.string.batch_action_status)).performClick()
        composeRule.onNodeWithText(context.getString(R.string.shelf_favorite)).performClick()
        composeRule.onNodeWithText(context.getString(R.string.shelf_want_to_read)).performClick()
        composeRule.onNodeWithText(context.getString(R.string.batch_action_delete)).performClick()
        composeRule.onNodeWithContentDescription("Выбрать все").performClick()
        composeRule.onNodeWithContentDescription("Отменить выбор").performClick()
        composeRule.waitForIdle()

        assertEquals(1, shelvesClicks)
        assertEquals(1, statusClicks)
        assertEquals(1, favoriteClicks)
        assertEquals(1, wantClicks)
        assertEquals(1, deleteClicks)
        assertEquals(1, selectAllClicks)
        assertEquals(1, exitClicks)
        assertTrue(true)
    }
}
