package com.nightread.app.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GlobalSearchAndNotesTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        GlobalSearchEngine.clearRecentQueries(context)
        TtsPronunciationManager.saveRules(context, emptyList(), notifySync = false)
    }

    @Test
    fun globalSearchEngine_normalizesFindsRangesBuildsSnippetsAndStoresRecentQueries() {
        assertEquals("ежик в тумане", GlobalSearchEngine.normalizeForSearch("  Ёжик   в   ТУМАНЕ "))

        val text = "Старый  Ёжик медленно вышел на тропинку."
        val range = GlobalSearchEngine.findMatchRange(text, "ежик медленно")
        assertNotNull(range)
        assertEquals("Ёжик медленно", text.substring(range!!.first, range.last + 1))

        val longText = "Очень длинное вступление о природе и погоде, где среди деревьев гулял маленький Ёжик под луной, а потом вернулся домой."
        val snippet = GlobalSearchEngine.buildSnippet(longText, "ежик", maxLen = 60)
        assertTrue(snippet.matchStart >= 0)
        assertTrue(snippet.matchEnd > snippet.matchStart)
        assertTrue(snippet.text.contains("Ёжик"))

        GlobalSearchEngine.addRecentQuery(context, "x") // too short (<2)
        assertEquals(emptyList<String>(), GlobalSearchEngine.getRecentQueries(context))

        GlobalSearchEngine.addRecentQuery(context, "Дюна")
        GlobalSearchEngine.addRecentQuery(context, "Ведьмак")
        GlobalSearchEngine.addRecentQuery(context, "дюна")
        assertEquals(listOf("дюна", "Ведьмак"), GlobalSearchEngine.getRecentQueries(context))

        GlobalSearchEngine.clearRecentQueries(context)
        assertEquals(emptyList<String>(), GlobalSearchEngine.getRecentQueries(context))
    }

    @Test
    fun noteColorHelper_resolvesExactLegacyAndNearestPaletteColors() {
        val blue = NoteColorHelper.PALETTE.first { it.key == "blue" }
        assertEquals(blue, NoteColorHelper.resolveTag(blue.colorInt))
        assertEquals("Голубой", NoteColorHelper.labelFor(blue.colorInt))

        assertEquals("Золотой", NoteColorHelper.resolveTag(0).label)
        assertEquals(NoteColorHelper.DEFAULT_COLOR, NoteColorHelper.normalizeColor(0xFFFFEE58.toInt()))

        val nearGreen = 0xFF80C583.toInt()
        assertEquals("green", NoteColorHelper.resolveTag(nearGreen).key)
    }

    @Test
    fun noteExportHelper_formatsMarkdownAndPlainTextWithQuotesAndComments() {
        val notes = listOf(
            NoteEntity(
                id = 1,
                bookId = "b1",
                bookTitle = "Мастер и Маргарита",
                selectedText = "Рукописи\nне горят",
                noteText = "Ключевая мысль романа",
                charOffset = 500,
                timestamp = 1_700_000_000_000L,
                color = 0xFF64B5F6.toInt()
            )
        )

        val md = NoteExportHelper.formatMarkdown("Избранные цитаты", notes, includeBookTitlePerNote = true)
        assertTrue(md.contains("# Избранные цитаты"))
        assertTrue(md.contains("### 1. Мастер и Маргарита"))
        assertTrue(md.contains("Метка: Голубой"))
        assertTrue(md.contains("> Рукописи\n> не горят"))
        assertTrue(md.contains("Ключевая мысль романа"))

        val txt = NoteExportHelper.formatPlainText("Цитаты", notes, includeBookTitlePerNote = true)
        assertTrue(txt.contains("Мастер и Маргарита —"))
        assertTrue(txt.contains("[Голубой]"))
        assertTrue(txt.contains("«Рукописи\nне горят»"))
        assertTrue(txt.contains("Заметка: Ключевая мысль романа"))
    }

    @Test
    fun ttsPronunciationManager_appliesSmartCleanupCustomRulesAndLwwMerge() {
        val rule = TtsPronunciationRule(
            id = "r1",
            pattern = "AI",
            replacement = "искусственный интеллект",
            matchWholeWord = true,
            ignoreCase = true,
            enabled = true,
            updatedAt = 2000L
        )
        val input = "А. С. Пушкин [1] жил в XIX в., т. е. в 1820 г. Про AI и aircargo."
        val spoken = TtsPronunciationManager.normalizeForSpeech(input, listOf(rule), isSmartCleanupEnabled = true)

        assertTrue(spoken.contains("А С Пушкин"))
        assertTrue(!spoken.contains("[1]"))
        assertTrue(spoken.contains("19 век"))
        assertTrue(spoken.contains("то есть"))
        assertTrue(spoken.contains("1820 год"))
        assertTrue(spoken.contains("Про искусственный интеллект и aircargo"))

        // Persistence & remote tombstone LWW merge
        TtsPronunciationManager.upsertRule(context, rule)
        assertEquals(1, TtsPronunciationManager.getRules(context).size)

        val bundleWithNewerDelete = SyncTtsDictionaryBundlePayload(
            version = 1,
            lastUpdated = 9_999_999_999_999L,
            rules = listOf(
                TtsRuleSyncPayload(
                    id = "r1",
                    pattern = "",
                    replacement = "",
                    updatedAt = System.currentTimeMillis() + 60_000L,
                    isDeleted = true
                ),
                TtsRuleSyncPayload(
                    id = "r2",
                    pattern = "др.",
                    replacement = "другие",
                    updatedAt = System.currentTimeMillis() + 1_000L,
                    isDeleted = false
                )
            )
        )
        val (activeChanged, _) = TtsPronunciationManager.mergeRemoteBundle(context, bundleWithNewerDelete)
        assertTrue(activeChanged)
        val merged = TtsPronunciationManager.getRules(context)
        assertEquals(listOf("r2"), merged.map { it.id })
        assertNull(merged.firstOrNull { it.id == "r1" })
    }
}
