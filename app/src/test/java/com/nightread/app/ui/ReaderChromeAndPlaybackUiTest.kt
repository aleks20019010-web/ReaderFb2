package com.nightread.app.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.nightread.app.data.BookmarkEntity
import com.nightread.app.data.ReaderTtsManager
import com.nightread.app.data.ReaderTtsState
import com.nightread.app.ui.customlayout.ReaderChapter
import com.nightread.app.ui.reader.ReaderAutoScrollBar
import com.nightread.app.ui.reader.ReaderBottomBar
import com.nightread.app.ui.reader.ReaderJumpBackPoint
import com.nightread.app.ui.reader.ReaderTopBar
import com.nightread.app.ui.reader.ReaderTtsMiniPlayerBar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w480dp-h854dp")
class ReaderChromeAndPlaybackUiTest {

    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain
        .outerRule(EnsureComponentActivityRule())
        .around(composeRule)

    @Test
    fun readerTopBar_rendersBookInfoAndDispatchesAllActionCallbacks() {
        var backClicks = 0
        var searchClicks = 0
        var bookmarkClicks = 0
        var tocClicks = 0
        var bookmarksListClicks = 0
        var ttsClicks = 0
        var distractionFreeClicks = 0
        var themeClicks = 0
        var settingsClicks = 0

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
                        onBackClick = { backClicks++ },
                        onSearchClick = { searchClicks++ },
                        onToggleBookmarkClick = { bookmarkClicks++ },
                        onTocClick = { tocClicks++ },
                        onBookmarksListClick = { bookmarksListClicks++ },
                        onTtsToggleClick = { ttsClicks++ },
                        onDistractionFreeToggleClick = { distractionFreeClicks++ },
                        onCycleThemeClick = { themeClicks++ },
                        onSettingsClick = { settingsClicks++ }
                    )
                }
            }
        }

        composeRule.onNodeWithText("Мастер и Маргарита").assertIsDisplayed()
        composeRule.onNodeWithText("Михаил Булгаков • Глава 1").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Назад").performClick()
        composeRule.onNodeWithTag("btn_reader_search").performClick()
        composeRule.onNodeWithContentDescription("Закладка").performClick()
        composeRule.onNodeWithContentDescription("Оглавление").performClick()
        composeRule.onNodeWithContentDescription("Закладки и заметки").performClick()
        composeRule.onNodeWithTag("btn_tts_read_aloud").performClick()
        composeRule.onNodeWithTag("btn_distraction_free").performClick()
        composeRule.onNodeWithContentDescription("Быстрое переключение темы").performClick()
        composeRule.onNodeWithContentDescription("Настройки").performClick()
        composeRule.waitForIdle()

        assertEquals(1, backClicks)
        assertEquals(1, searchClicks)
        assertEquals(1, bookmarkClicks)
        assertEquals(1, tocClicks)
        assertEquals(1, bookmarksListClicks)
        assertEquals(1, ttsClicks)
        assertEquals(1, distractionFreeClicks)
        assertEquals(1, themeClicks)
        assertEquals(1, settingsClicks)
    }

    @Test
    fun readerBottomBar_displaysProgressJumpBackAndChapterNavigation() {
        val chapters = listOf(
            ReaderChapter(chapterIndex = 0, title = "Глава 1", startOffset = 0, endOffset = 1000),
            ReaderChapter(chapterIndex = 1, title = "Глава 2", startOffset = 1000, endOffset = 2000),
            ReaderChapter(chapterIndex = 2, title = "Глава 3", startOffset = 2000, endOffset = 3000)
        )
        val bookmarks = listOf(
            BookmarkEntity(
                bookSha1 = "sha-book",
                bookTitle = "Тест",
                charOffset = 750,
                pageIndex = 5,
                snippet = "Цитата"
            )
        )
        var jumpBackClicked: ReaderJumpBackPoint? = null
        var jumpBackDismissed = 0
        var openJumpPageClicks = 0
        val jumpedOffsets = mutableListOf<Int>()

        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    ReaderBottomBar(
                        visible = true,
                        mainTextLength = 3000,
                        savedTextOffset = 1000,
                        currentWebViewPage = 4,
                        totalWebViewPages = 20,
                        chapters = chapters,
                        currentChapter = chapters[1],
                        bookmarks = bookmarks,
                        jumpBackPoint = ReaderJumpBackPoint(offset = 120, page = 1, label = "стр. 2"),
                        isStatusBarShowTimeLeft = true,
                        remainingTimeLabel = "15 мин до конца главы",
                        onJumpBackClick = { jumpBackClicked = it },
                        onDismissJumpBack = { jumpBackDismissed++ },
                        onLongPressSearch = {},
                        onOpenJumpToPage = { openJumpPageClicks++ },
                        onJumpToOffset = { offset, _ -> jumpedOffsets += offset }
                    )
                }
            }
        }

        composeRule.onNodeWithText("Стр. 5 из 20").assertIsDisplayed()
        composeRule.onNodeWithText("15 мин до конца главы").assertIsDisplayed()
        composeRule.onNodeWithText("25.0%").assertIsDisplayed()
        composeRule.onNodeWithText("↩ Вернуться к стр. 2").assertIsDisplayed()

        composeRule.onNodeWithText("↩ Вернуться к стр. 2").performClick()
        composeRule.onNodeWithContentDescription("Скрыть").performClick()
        composeRule.onNodeWithText("Стр. 5 из 20").performClick()
        composeRule.onNodeWithContentDescription("Предыдущая глава").performClick()
        composeRule.onNodeWithContentDescription("Следующая глава").performClick()
        composeRule.waitForIdle()

        assertEquals(120, jumpBackClicked?.offset)
        assertEquals(1, jumpBackDismissed)
        assertEquals(1, openJumpPageClicks)
        assertEquals(listOf(0, 2000), jumpedOffsets)
    }

    @Test
    fun readerAutoScrollBar_rendersSpeedAndHandlesPlaybackCallbacks() {
        var paused by mutableStateOf(false)
        var seconds by mutableIntStateOf(18)
        var closeClicks = 0

        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    ReaderAutoScrollBar(
                        visible = true,
                        isHideBars = false,
                        isStatusBarEnabled = true,
                        isAutoScrollPaused = paused,
                        autoScrollProgress = 0.5f,
                        autoScrollSecondsPerPage = seconds,
                        onTogglePause = { paused = !paused },
                        onDecreaseSpeed = { seconds += 2 },
                        onIncreaseSpeed = { seconds -= 2 },
                        onClose = { closeClicks++ }
                    )
                }
            }
        }

        composeRule.onNodeWithTag("auto_scroll_bar").assertIsDisplayed()
        composeRule.onNodeWithText("Автолистание • 18 с/стр.").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Пауза автолистания").performClick()
        composeRule.onNodeWithText("+").performClick()
        composeRule.waitForIdle()

        assertTrue(paused)
        assertEquals(16, seconds)
        composeRule.onNodeWithContentDescription("Продолжить автолистание").assertIsDisplayed()
        composeRule.onNodeWithText("Автолистание • 16 с/стр.").assertIsDisplayed()

        composeRule.onNodeWithText("−").performClick()
        composeRule.onNodeWithContentDescription("Выключить автолистание").performClick()
        composeRule.waitForIdle()

        assertEquals(18, seconds)
        assertEquals(1, closeClicks)
    }

    @Test
    fun readerTtsMiniPlayerBar_displaysSnippetTimerAndControlsWithoutNativeEngineCrash() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val ttsManager = ReaderTtsManager(context)
        try {
            val state = ReaderTtsState(
                isActive = true,
                isInitializing = false,
                isReady = true,
                isPlaying = false,
                speechRate = 1.25f,
                voiceName = "ru-ru-voice",
                currentSegmentIndex = 2,
                totalSegments = 10,
                currentSnippet = "Над Москвой спускались сумерки.",
                currentCharOffset = 300,
                currentEndOffset = 360,
                stopAtChapterEnd = true
            )
            var gestureMsg: String? = null

            composeRule.setContent {
                MaterialTheme {
                    Box(modifier = Modifier.fillMaxSize()) {
                        ReaderTtsMiniPlayerBar(
                            visible = true,
                            isHideBars = false,
                            isStatusBarEnabled = true,
                            ttsState = state,
                            ttsManager = ttsManager,
                            mainTextLength = 3000,
                            savedTextOffset = 300,
                            chapters = listOf(ReaderChapter(0, "Глава 1", 0, 1500)),
                            isSleepTimerEnabled = true,
                            sleepTimerDuration = 30,
                            sleepTimerRemaining = 900_000L,
                            isTtsFadeOutEnabled = false,
                            onResetSleepTimer = {},
                            onShowGestureIndicator = { msg, _ -> gestureMsg = msg }
                        )
                    }
                }
            }

            composeRule.onNodeWithTag("tts_mini_player").assertIsDisplayed()
            composeRule.onNodeWithText("Над Москвой спускались сумерки.").assertIsDisplayed()
            composeRule.onNodeWithText("1.25×").assertIsDisplayed()
            composeRule.onNodeWithText("До главы").assertIsDisplayed()
            composeRule.onNodeWithText("15:00").assertIsDisplayed()

            composeRule.onNodeWithText("До главы").performClick()
            composeRule.onNodeWithContentDescription("Закрыть плеер").performClick()
            composeRule.waitForIdle()

            assertTrue(gestureMsg != null)
            assertEquals(false, ttsManager.state.value.isActive)
        } finally {
            ttsManager.release()
        }
    }
}
