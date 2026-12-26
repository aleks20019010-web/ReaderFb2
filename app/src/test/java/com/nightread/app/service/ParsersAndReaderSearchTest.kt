package com.nightread.app.service

import com.nightread.app.data.CloudProfileSyncHelper
import com.nightread.app.scanner.EtaCalculator
import com.nightread.app.ui.customlayout.ReaderChapterExtractor
import com.nightread.app.ui.customlayout.ReaderSearchEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class ParsersAndReaderSearchTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun fb2Parser_extractsMetadataChaptersStyledTextNotesAndWindows1251Encoding() {
        val fb2Xml = """
            <?xml version="1.0" encoding="windows-1251"?>
            <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink">
              <description>
                <title-info>
                  <author><first-name>Фёдор</first-name><last-name>Достоевский</last-name></author>
                  <book-title>Игрок</book-title>
                  <annotation><p>История азарта в Рулетенбурге.</p></annotation>
                </title-info>
              </description>
              <body>
                <section>
                  <title><p>Глава первая</p></title>
                  <p>Наконец я воротился из <strong>двухнедельного</strong> отсутствия<a l:href="#n1" type="note">[1]</a>.</p>
                </section>
              </body>
              <body name="notes">
                <section id="n1"><title><p>1</p></title><p>Первое примечание автора.</p></section>
              </body>
              <binary id="cover.jpg" content-type="image/jpeg">AAAA</binary>
            </FictionBook>
        """.trimIndent()

        val bytes = fb2Xml.toByteArray(Charset.forName("windows-1251"))
        val parsed = Fb2Parser.parseFullFb2Stream(ByteArrayInputStream(bytes), "Fallback")

        assertEquals("Игрок", parsed.title)
        assertEquals("Фёдор Достоевский", parsed.author)
        assertTrue(parsed.content.contains("[CHAPTER]Глава первая[/CHAPTER]"))
        assertTrue(parsed.content.contains("<b>двухнедельного</b>"))
        assertTrue(parsed.notes["n1"]?.contains("Первое примечание автора") == true)
        assertTrue(parsed.annotation?.contains("История азарта") == true)
    }

    @Test
    fun fb2Parser_fallsBackSafelyWhenXmlIsMalformed() {
        val brokenFb2 = """
            <FictionBook>
              <description><title-info><author><first-name>Лев</first-name><last-name>Толстой</last-name></author><book-title>Рассказ</book-title></title-info></description>
              <body><section><p>Текст без закрытия &unknownEntity; <brokenTag</body>
            </FictionBook>
        """.trimIndent()
        val file = tempFolder.newFile("broken.fb2")
        file.writeText(brokenFb2, Charsets.UTF_8)

        val parsed = Fb2Parser.parseFullFb2(file, "Default")
        assertEquals("Рассказ", parsed.title)
        assertTrue(parsed.content.contains("Текст без закрытия"))
    }

    @Test
    fun epubParser_parsesValidContainerOpfAndSpineChapters() {
        val epubFile = tempFolder.newFile("sample.epub")
        ZipOutputStream(FileOutputStream(epubFile)).use { zos ->
            zos.putNextEntry(ZipEntry("META-INF/container.xml"))
            zos.write(
                """
                <?xml version="1.0"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles>
                    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                  </rootfiles>
                </container>
                """.trimIndent().toByteArray()
            )
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("OEBPS/content.opf"))
            zos.write(
                """
                <?xml version="1.0" encoding="utf-8"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="2.0">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:title>Путешествие к звёздам</dc:title>
                    <dc:creator>Иван Ефремов</dc:creator>
                  </metadata>
                  <manifest>
                    <item id="ch1" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>
                    <item id="ch2" href="text/ch2.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine>
                    <itemref idref="ch1"/>
                    <itemref idref="ch2"/>
                  </spine>
                </package>
                """.trimIndent().toByteArray()
            )
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("OEBPS/text/ch1.xhtml"))
            zos.write("<html><body><h1>Пролог</h1><p>Первый абзац истории.</p></body></html>".toByteArray())
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("OEBPS/text/ch2.xhtml"))
            zos.write("<html><body><h1>Глава 1</h1><p>Второй абзац истории.</p></body></html>".toByteArray())
            zos.closeEntry()
        }

        val parsed = EpubParser.parse(epubFile, "Fallback")
        assertEquals("Путешествие к звёздам", parsed.title)
        assertEquals("Иван Ефремов", parsed.author)
        assertTrue(parsed.content.contains("Первый абзац истории."))
        assertTrue(parsed.content.contains("Второй абзац истории."))
    }

    @Test
    fun readerSearchAndChapterExtractor_locateTextExcludingMarkupAndSplitChapters() = runBlocking {
        val raw = """
            [CHAPTER]Пролог[/CHAPTER]
            В старом городе жил <b class="chapter">мастер</b>. Город спал.

            Глава 2. Новая дорога
            Путь вел через город к морю.
        """.trimIndent()

        val chapters = ReaderChapterExtractor.parseChapters(raw)
        assertEquals(2, chapters.size)
        assertEquals("Пролог", chapters[0].title)
        assertEquals("Глава 2. Новая дорога", chapters[1].title)
        assertTrue(chapters[1].startOffset > chapters[0].startOffset)

        val engine = ReaderSearchEngine(raw)
        val matches = engine.search("город", ignoreCase = true)
        assertEquals(3, matches.size)
        assertTrue(matches.none { it.contextBefore.contains("<b class") })

        val tagAttrOnly = engine.search("chapter", ignoreCase = true)
        assertTrue(tagAttrOnly.isEmpty())
    }

    @Test
    fun etaCalculatorAndCloudErrorClassifier_behavePredictably() {
        val eta = EtaCalculator()
        assertEquals("Вычисляется...", eta.calculate(0, 100))
        assertEquals("Завершается...", eta.calculate(100, 100))
        assertEquals("Вычисляется...", eta.getSpeed())
        eta.reset()

        assertTrue(CloudProfileSyncHelper.isFatalAuthOrHostFailure(ConnectException("refused")))
        assertTrue(CloudProfileSyncHelper.isFatalAuthOrHostFailure(IllegalStateException("HTTP 401 unauthorized")))
        assertFalse(CloudProfileSyncHelper.isFatalAuthOrHostFailure(SocketTimeoutException("timeout")))

        assertTrue(CloudProfileSyncHelper.isTransientTransferError(SocketTimeoutException("read timed out")))
        assertTrue(CloudProfileSyncHelper.isTransientTransferError(IOException("unexpected end of stream")))
        assertTrue(CloudProfileSyncHelper.isConnectivityOrAuthFailure(ConnectException("down")))
    }
}
