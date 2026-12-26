package com.nightread.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingPositionAnchorHelperTest {

    @Test
    fun cleanReadableText_removesMarkupTagsSafeTokensAndExtraWhitespace() {
        val raw = "[CHAPTER]Глава 1[/CHAPTER]  Текст <b>с  тегом</b> @@NR_SAFE_12@@\nи продолжение."
        assertEquals("Глава 1 Текст с тегом и продолжение.", ReadingPositionAnchorHelper.cleanReadableText(raw))
    }

    @Test
    fun extractSnippet_returnsReadableWindowAroundOffset() {
        val text = "В начале было слово. Позднее герой вышел из старого дома на пустынную площадь перед собором."
        val offset = text.indexOf("герой вышел")
        val snippet = ReadingPositionAnchorHelper.extractSnippet(text, offset, maxLength = 45)
        assertTrue(snippet.contains("герой вышел"))
        assertTrue(snippet.length <= 45)
    }

    @Test
    fun resolveOffsetWithAnchor_recoversShiftedPositionIgnoringHtmlAndYoDifferences() {
        val prefix = "Дополнительное предисловие от издательства.\n\n"
        val body = "Начало романа. Старый Ёжик пошел через туманный лес к далекому маяку."
        val mainText = prefix + "<p>Начало романа.</p> <p>Старый <b>Ёжик</b> пошел через туманный лес к далекому маяку.</p>"

        val anchor = "Старый ежик пошел через туманный лес"
        val expectedWithoutPrefix = body.indexOf("Старый")
        val resolved = ReadingPositionAnchorHelper.resolveOffsetWithAnchor(
            mainText = mainText,
            expectedOffset = expectedWithoutPrefix,
            totalChars = body.length,
            anchorSnippet = anchor
        )

        val expectedTarget = mainText.indexOf("Старый")
        assertEquals(expectedTarget, resolved)
    }

    @Test
    fun resolveOffsetWithAnchor_choosesClosestOccurrenceWhenTextRepeatsAndFallsBackOnNoMatch() {
        val repeated = "Повторяющаяся фраза звучит в темноте. "
        val text = repeated + "Абзац первый. ".repeat(30) + repeated + "Конец главы."
        val secondOcc = text.lastIndexOf("Повторяющаяся фраза")

        val resolvedClosest = ReadingPositionAnchorHelper.resolveOffsetWithAnchor(
            mainText = text,
            expectedOffset = secondOcc + 10,
            totalChars = text.length,
            anchorSnippet = "Повторяющаяся фраза звучит в темноте"
        )
        assertEquals(secondOcc, resolvedClosest)

        val fallback = ReadingPositionAnchorHelper.resolveOffsetWithAnchor(
            mainText = text,
            expectedOffset = 100,
            totalChars = text.length,
            anchorSnippet = "Несуществующий фрагмент книги"
        )
        assertEquals(100, fallback)
    }
}
