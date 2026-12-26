package com.nightread.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.nightread.app.data.BookEntity
import com.nightread.app.data.LibraryDisplayItem
import com.nightread.app.ui.customlayout.ReaderChapter
import com.nightread.app.ui.reader.ReaderAutoScrollBar
import com.nightread.app.ui.reader.ReaderBottomBar
import com.nightread.app.ui.reader.ReaderJumpBackPoint
import com.nightread.app.ui.reader.ReaderTopBar
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Snapshot regression suite powered by Roborazzi.
 *
 * - Regular unit test runs (`testDebugUnitTest` / `testReleaseUnitTest`) render every screen
 *   state and assert key semantic nodes without failing when baseline PNGs are absent.
 * - Snapshot recording/verification runs via `./gradlew recordRoborazziDebug` or
 *   `./gradlew verifyRoborazziDebug` (or `-Droborazzi.enabled=true`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h915dp-xxhdpi")
class UiSnapshotsRoborazziTest {

    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain
        .outerRule(EnsureComponentActivityRule())
        .around(composeRule)

    private fun isRoborazziCaptureEnabled(): Boolean {
        return System.getProperty("roborazzi.test.record") == "true" ||
            System.getProperty("roborazzi.test.verify") == "true" ||
            System.getProperty("roborazzi.test.compare") == "true" ||
            System.getProperty("roborazzi.enabled") == "true"
    }

    private fun maybeCapture(name: String) {
        if (isRoborazziCaptureEnabled()) {
            composeRule.onRoot().captureRoboImage("src/test/snapshots/$name.png")
        }
    }

    @Test
    fun snapshot_libraryEmptyState() {
        composeRule.setContent {
            MaterialTheme {
                LibraryComposeUI(
                    books = emptyList(),
                    onScanClicked = {},
                    onMenuClicked = {},
                    onBookClicked = {}
                )
            }
        }
        composeRule.onNodeWithText("Библиотека пуста").assertIsDisplayed()
        maybeCapture("library_empty")
    }

    @Test
    fun snapshot_libraryPopulatedWithSeries() {
        val dune1 = BookEntity(
            sha1 = "snap_d1",
            title = "Дюна",
            author = "Фрэнк Герберт",
            series = "Хроники Дюны",
            seriesIndex = 1,
            currentProgressChar = 800,
            totalCharacters = 1000
        )
        val dune2 = BookEntity(
            sha1 = "snap_d2",
            title = "Мессия Дюны",
            author = "Фрэнк Герберт",
            series = "Хроники Дюны",
            seriesIndex = 2,
            currentProgressChar = 200,
            totalCharacters = 1000
        )
        val solaris = BookEntity(
            sha1 = "snap_s1",
            title = "Солярис",
            author = "Станислав Лем"
        )
        val items = listOf(
            LibraryDisplayItem.SeriesGroup(
                seriesName = "Хроники Дюны",
                books = listOf(dune1, dune2),
                leadBook = dune1,
                finishedCount = 0,
                readingCount = 2,
                commonAuthor = "Фрэнк Герберт",
                stackCoverPaths = emptyList()
            ),
            LibraryDisplayItem.SingleBook(solaris)
        )

        composeRule.setContent {
            MaterialTheme {
                LibraryComposeUI(
                    books = listOf(dune1, dune2, solaris),
                    displayItems = items,
                    onScanClicked = {},
                    onMenuClicked = {},
                    onBookClicked = {}
                )
            }
        }
        composeRule.onNodeWithText("Библиотека").assertIsDisplayed()
        maybeCapture("library_populated")
    }

    @Test
    fun snapshot_readerChromeTopAndBottomBars() {
        val chapters = listOf(
            ReaderChapter(0, "Глава 1", 0, 1500),
            ReaderChapter(1, "Глава 2", 1500, 3000)
        )

        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    ReaderTopBar(
                        visible = true,
                        bookTitle = "Мастер и Маргарита",
                        authorAndChapter = "Михаил Булгаков • Глава 1",
                        isBookmarked = true,
                        isTtsActive = false,
                        isDistractionFreeMode = false,
                        onBackClick = {},
                        onSearchClick = {},
                        onToggleBookmarkClick = {},
                        onTocClick = {},
                        onBookmarksListClick = {},
                        onTtsToggleClick = {},
                        onDistractionFreeToggleClick = {},
                        onCycleThemeClick = {},
                        onSettingsClick = {}
                    )
                    ReaderBottomBar(
                        visible = true,
                        mainTextLength = 3000,
                        savedTextOffset = 900,
                        currentWebViewPage = 6,
                        totalWebViewPages = 24,
                        chapters = chapters,
                        currentChapter = chapters[0],
                        bookmarks = emptyList(),
                        jumpBackPoint = ReaderJumpBackPoint(offset = 100, page = 0, label = "стр. 1"),
                        isStatusBarShowTimeLeft = true,
                        remainingTimeLabel = "12 мин до конца главы",
                        onJumpBackClick = {},
                        onDismissJumpBack = {},
                        onLongPressSearch = {},
                        onOpenJumpToPage = {},
                        onJumpToOffset = { _, _ -> }
                    )
                }
            }
        }
        composeRule.onNodeWithText("Мастер и Маргарита").assertIsDisplayed()
        composeRule.onNodeWithText("Стр. 7 из 24").assertIsDisplayed()
        maybeCapture("reader_chrome")
    }

    @Test
    fun snapshot_readerAutoScrollBar() {
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    ReaderAutoScrollBar(
                        visible = true,
                        isHideBars = false,
                        isStatusBarEnabled = true,
                        isAutoScrollPaused = false,
                        autoScrollProgress = 0.6f,
                        autoScrollSecondsPerPage = 16,
                        onTogglePause = {},
                        onDecreaseSpeed = {},
                        onIncreaseSpeed = {},
                        onClose = {}
                    )
                }
            }
        }
        composeRule.onNodeWithTag("auto_scroll_bar").assertIsDisplayed()
        maybeCapture("reader_autoscroll")
    }
}
