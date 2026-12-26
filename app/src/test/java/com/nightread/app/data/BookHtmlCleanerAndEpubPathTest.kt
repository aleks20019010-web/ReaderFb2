package com.nightread.app.data

import com.nightread.app.data.epub.EpubPathResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BookHtmlCleanerAndEpubPathTest {

    @Test
    fun cleanHtmlContent_sanitizesScriptsStripsRemoteImagesAndPreservesSafeMarkup() {
        val raw = """
            <html>
              <head><style>body { color: red; }</style><script>alert(1)</script></head>
              <body>
                <h1>Глава 1</h1>
                <p>Текст с <strong>жирным</strong> и <em>курсивом</em>, сноска <a class="footnote-ref" href="#note1"><sup>1</sup></a> и <a href="javascript:alert(1)">плохая ссылка</a>.</p>
                <img src="file:///cache/cover.jpg" alt="Картинка" />
                <img src="https://evil.example/tracker.png" />
                <p>Сущность&nbsp;&mdash;&nbsp;&laquo;цитата&raquo;[[NR_IMG:legacy_1]]</p>
              </body>
            </html>
        """.trimIndent()

        val cleaned = BookHtmlCleaner.cleanHtmlContent(raw)
        assertFalse(cleaned.contains("alert(1)"))
        assertFalse(cleaned.contains("color: red"))
        assertFalse(cleaned.contains("evil.example"))
        assertFalse(cleaned.contains("[[NR_IMG:"))
        assertFalse(cleaned.contains("javascript:"))

        assertTrue(cleaned.contains("[CHAPTER]Глава 1[/CHAPTER]"))
        assertTrue(cleaned.contains("<b>жирным</b>"))
        assertTrue(cleaned.contains("<i>курсивом</i>"))
        assertTrue(cleaned.contains("""<a class="footnote-ref" href="#note1"><sup>1</sup></a>"""))
        assertTrue(cleaned.contains("""<img class="book-illustration" src="file:///cache/cover.jpg" alt="Картинка" />"""))
        assertTrue(cleaned.contains("Сущность — «цитата»"))
    }

    @Test
    fun cleanHtmlContent_plainTextDecodesEntitiesAndNormalizesNewlines() {
        val plain = "Строка 1&nbsp;—&nbsp;&laquo;тест&raquo;[[NR_IMG:x]]\r\n\r\n\r\n\r\nСтрока 2  "
        val cleaned = BookHtmlCleaner.cleanHtmlContent(plain)
        assertEquals("Строка 1 — «тест»\n\nСтрока 2", cleaned)
    }

    @Test
    fun epubPathResolver_resolvesRelativeEncodedAndParentSegmentsSafely() {
        assertEquals("oebps/text/chapter 1.xhtml", EpubPathResolver.resolvePath("OEBPS", "Text/Chapter%201.xhtml"))
        assertEquals("oebps/images/cover.png", EpubPathResolver.resolvePath("OEBPS/Text", "../Images/Cover.png"))
        assertEquals("secret.xml", EpubPathResolver.resolvePath("OEBPS", "../../../../secret.xml"))
        assertEquals("oebps/content.opf", EpubPathResolver.cleanZipPath("./OEBPS//content.opf"))
    }

    @Test
    fun epubPathResolver_cleanHtmlAndEntitiesHandlesCdataAndNumericEntities() {
        val raw = "<![CDATA[<p>Первый &#8212; абзац&nbsp;&copy;</p><br/><p>Второй &#34;блок&#34;</p>]]>"
        val cleaned = EpubPathResolver.cleanHtmlAndEntities(raw)
        assertEquals("Первый — абзац ©\n\nВторой \"блок\"", cleaned)
        assertNull(EpubPathResolver.cleanHtmlAndEntities("   <p>  </p>  "))
    }
}
