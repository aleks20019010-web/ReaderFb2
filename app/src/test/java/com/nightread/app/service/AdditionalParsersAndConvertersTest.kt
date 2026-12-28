package com.nightread.app.service

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.nightread.app.data.BookEntity
import com.nightread.app.data.BookFileResolver
import com.nightread.app.data.CloudBookParser
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class AdditionalParsersAndConvertersTest {

    private lateinit var context: Context
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(context.cacheDir, "parser_conv_tests").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
        File(context.filesDir, "imported").deleteRecursively()
        File(context.filesDir, "covers").deleteRecursively()
    }

    private fun buildZipFile(name: String, entries: Map<String, ByteArray>): File {
        val file = File(tempDir, name)
        ZipOutputStream(file.outputStream().buffered()).use { zos ->
            for ((entryName, bytes) in entries) {
                zos.putNextEntry(ZipEntry(entryName))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return file
    }

    private fun buildSyntheticMobi(
        title: String,
        author: String,
        description: String,
        bodyHtml: String
    ): ByteArray {
        val titleBytes = title.toByteArray(Charsets.UTF_8)
        val authorBytes = author.toByteArray(Charsets.UTF_8)
        val descBytes = description.toByteArray(Charsets.UTF_8)
        val textBytes = bodyHtml.toByteArray(Charsets.UTF_8)

        // Build EXTH section
        val exthOut = ByteArrayOutputStream()
        fun writeU32(out: ByteArrayOutputStream, v: Int) {
            val bb = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(v)
            out.write(bb.array())
        }
        fun writeU16(out: ByteArrayOutputStream, v: Int) {
            val bb = ByteBuffer.allocate(2).order(ByteOrder.BIG_ENDIAN).putShort(v.toShort())
            out.write(bb.array())
        }
        val exthRecords = ByteArrayOutputStream()
        fun addExthRecord(type: Int, payload: ByteArray) {
            writeU32(exthRecords, type)
            writeU32(exthRecords, 8 + payload.size)
            exthRecords.write(payload)
        }
        addExthRecord(100, authorBytes)
        addExthRecord(503, titleBytes)
        addExthRecord(103, descBytes)

        val exthRecBytes = exthRecords.toByteArray()
        exthOut.write("EXTH".toByteArray(Charsets.US_ASCII))
        writeU32(exthOut, 12 + exthRecBytes.size)
        writeU32(exthOut, 3)
        exthOut.write(exthRecBytes)
        val exthBytes = exthOut.toByteArray()

        // Record 0: 16 bytes PalmDOC header + 244 bytes MOBI header + EXTH + FullName
        val mobiHeaderLen = 244
        val fullNameOffset = 16 + mobiHeaderLen + exthBytes.size
        val rec0 = ByteArrayOutputStream()
        writeU16(rec0, 1) // compression = 1 (uncompressed)
        writeU16(rec0, 0)
        writeU32(rec0, textBytes.size) // text length
        writeU16(rec0, 1) // record count
        writeU16(rec0, 4096)
        writeU32(rec0, 0)

        val mobiHeader = ByteArray(mobiHeaderLen)
        val mhBuf = ByteBuffer.wrap(mobiHeader).order(ByteOrder.BIG_ENDIAN)
        "MOBI".toByteArray(Charsets.US_ASCII).copyInto(mobiHeader, 0)
        mhBuf.putInt(4, mobiHeaderLen)
        mhBuf.putInt(28, 65001) // UTF-8
        mhBuf.putInt(84, fullNameOffset)
        mhBuf.putInt(88, titleBytes.size)
        mhBuf.putInt(108, 999) // no images
        mhBuf.putInt(112, 0x40) // EXTH flag
        rec0.write(mobiHeader)
        rec0.write(exthBytes)
        rec0.write(titleBytes)
        val rec0Bytes = rec0.toByteArray()

        // PDB Header (78 bytes) + 2 record info entries (16 bytes)
        val rec0Start = 78 + 16
        val rec1Start = rec0Start + rec0Bytes.size
        val out = ByteArrayOutputStream()
        out.write(ByteArray(76))
        writeU16(out, 2) // numRecords
        writeU32(out, rec0Start)
        out.write(ByteArray(4))
        writeU32(out, rec1Start)
        out.write(ByteArray(4))
        out.write(rec0Bytes)
        out.write(textBytes)
        return out.toByteArray()
    }

    @Test
    fun fb3Parser_extractsMetadataNotesImagesAndHandlesInvalidInput() {
        val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4)
        val descXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <fb3-description>
              <title><main>Солярис</main></title>
              <fb3-relations>
                <subject>
                  <first-name>Станислав</first-name>
                  <last-name>Лем</last-name>
                </subject>
              </fb3-relations>
              <author>
                <first-name>Станислав</first-name>
                <last-name>Лем</last-name>
              </author>
              <sequence name="Классика фантастики" number="3"/>
              <lang>ru</lang>
              <annotation><p>Роман о разумном океане &amp; памяти.</p></annotation>
              <cover><image src="fb3/img/cover.jpg"/></cover>
            </fb3-description>
        """.trimIndent()
        val bodyXml = """
            <fb3-body>
              <section>
                <title>Глава 1</title>
                <p>Текст сноски<noteref idref="n1">[1]</noteref>.</p>
                <img src="rId1" />
              </section>
              <notes>
                <notebody id="n1"><p>Пояснение к термину.</p></notebody>
              </notes>
            </fb3-body>
        """.trimIndent()
        val relsXml = """
            <Relationships>
              <Relationship Id="rId1" Target="/fb3/img/cover.jpg"/>
            </Relationships>
        """.trimIndent()

        val fb3File = buildZipFile(
            "solaris.fb3",
            mapOf(
                "fb3/description.xml" to descXml.toByteArray(Charsets.UTF_8),
                "fb3/body.xml" to bodyXml.toByteArray(Charsets.UTF_8),
                "fb3/_rels/body.xml.rels" to relsXml.toByteArray(Charsets.UTF_8),
                "fb3/img/cover.jpg" to fakeJpeg
            )
        )
        val zipFb3 = buildZipFile(
            "wrapped_fb3.zip",
            mapOf("fb3/description.xml" to descXml.toByteArray(Charsets.UTF_8))
        )
        val plainZip = buildZipFile("not_fb3.zip", mapOf("readme.txt" to "hi".toByteArray()))

        assertTrue(Fb3Parser.isFb3(fb3File))
        assertTrue(Fb3Parser.isFb3(zipFb3))
        assertFalse(Fb3Parser.isFb3(plainZip))

        val mediaDir = File(tempDir, "fb3_media").apply { mkdirs() }
        val parsed = Fb3Parser.parseFb3(fb3File, "Fallback", extractContent = true, mediaDir = mediaDir)
        assertEquals("Солярис", parsed.title)
        assertEquals("Станислав Лем", parsed.author)
        assertEquals("Классика фантастики", parsed.series)
        assertEquals(3, parsed.seriesIndex)
        assertEquals("Роман о разумном океане & памяти.", parsed.annotation)
        assertNotNull(parsed.coverBytes)
        assertEquals("Пояснение к термину.", parsed.notes["n1"])
        assertTrue(parsed.content.contains("<a class=\"footnote-ref\" href=\"#n1\">[1]</a>"))
        assertTrue(parsed.content.contains("class=\"book-illustration\""))
        assertFalse(parsed.content.contains("Пояснение к термину."))

        val fallback = Fb3Parser.parseBytes(byteArrayOf(1, 2, 3), "Битый FB3")
        assertEquals("Битый FB3", fallback.title)
        assertEquals("Неизвестен", fallback.author)
        assertEquals("<p>Содержимое книги пусто.</p>", fallback.content)
    }

    @Test
    fun mobiParser_parsesSyntheticHeaderExthAndHandlesSlugAndCorruptInput() {
        val mobiBytes = buildSyntheticMobi(
            title = "Трудно быть богом",
            author = "Аркадий Стругацкий",
            description = "Повесть о прогрессорах на Арканаре.",
            bodyHtml = "<html><body><h1>Трудно быть богом</h1><p>Первый абзац текста.</p></body></html>"
        )
        val parsed = MobiParser.parseBytes(mobiBytes, "fallback_slug")
        assertEquals("Трудно быть богом", parsed.title)
        assertEquals("Аркадий Стругацкий", parsed.author)
        assertEquals("Повесть о прогрессорах на Арканаре.", parsed.annotation)
        assertTrue(parsed.content.contains("Первый абзац текста."))

        val corrupt = MobiParser.parseBytes(byteArrayOf(0, 1, 2), "Моя книга")
        assertEquals("Моя книга", corrupt.title)
        assertEquals("Неизвестен", corrupt.author)
        assertEquals("", corrupt.content)

        assertTrue(MobiParser.isSlugTitle("12345-vojna_i_mir"))
        assertFalse(MobiParser.isSlugTitle("Война и мир"))
        assertEquals("Война И Мир", MobiParser.cleanSlugTitle("12345-vojna_i_mir"))
    }

    @Test
    fun fb2ToHtmlConverterAdvanced_rendersFormattingImagesFootnotesAndHandlesMalformedXml() {
        val fb2Xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <FictionBook xmlns:l="http://www.w3.org/1999/xlink">
              <body>
                <epigraph><p>Эпиграф книги</p></epigraph>
                <section>
                  <title><p>Глава 1</p></title>
                  <p>Обычный <emphasis>курсив</emphasis> и <strong>жирный</strong> текст<a l:href="#n1" type="note">[1]</a>.</p>
                  <poem><stanza><v>Строка стиха</v></stanza></poem>
                  <table><tr><th>Колонка</th></tr><tr><td>Ячейка</td></tr></table>
                  <image l:href="#pic1"/>
                </section>
                <note id="n1"><p>Текст сноски</p></note>
              </body>
              <binary id="pic1" content-type="image/jpeg">AQID</binary>
            </FictionBook>
        """.trimIndent()

        val html = Fb2ToHtmlConverterAdvanced.convert(
            fb2Xml = fb2Xml,
            theme = "dark",
            fontSize = 20f,
            lineSpacing = 1.5f,
            fontFamily = "Literata",
            fontWeight = 400,
            fontAlignment = "justify",
            pageMargins = true,
            paddingTop = 16,
            paddingBottom = 16,
            paddingLeft = 12,
            paddingRight = 12,
            paragraphIndent = 14
        )

        assertTrue(html.contains("--bg-color: #121212;"))
        assertTrue(html.contains("--font-family: 'NR-Literata', 'Noto Serif', serif;"))
        assertTrue(html.contains("<div class='epigraph'>"))
        assertTrue(html.contains("<em>курсив</em>"))
        assertTrue(html.contains("<strong>жирный</strong>"))
        assertTrue(html.contains("<div class='poem'><div class='stanza'><div class='verse'>Строка стиха</div></div></div>"))
        assertTrue(html.contains("<table class='fb2-table'>"))
        assertTrue(html.contains("<a href=\"#n1\" class=\"footnote-ref\">[1]</a>"))
        assertTrue(html.contains("src=\"data:image/jpeg;base64,AQID\""))

        // Malformed XML should fall back gracefully without throwing
        val brokenFallback = Fb2ToHtmlConverterAdvanced.convert(
            fb2Xml = "<FictionBook><body><p>Незакрытый тег",
            theme = "light",
            fontSize = 18f,
            lineSpacing = 1.4f,
            fontFamily = "Roboto",
            fontWeight = 400,
            fontAlignment = "left",
            pageMargins = true,
            paddingTop = 10,
            paddingBottom = 10,
            paddingLeft = 10,
            paddingRight = 10
        )
        assertTrue(brokenFallback.contains("column-container"))
        assertTrue(brokenFallback.contains("Незакрытый тег"))
    }

    @Test
    fun epubToHtmlConverter_injectsSequentialParagraphIdsAndAppliesTheme() {
        val xhtml = """<h1 id="old">Заголовок</h1><p class="lead">Первый абзац</p><p>Второй абзац</p>"""
        val html = EpubToHtmlConverter.convert(
            xhtmlContent = xhtml,
            theme = "amoled",
            fontSize = 19f,
            lineSpacing = 1.6f,
            fontFamily = "EB Garamond",
            fontWeight = 700,
            fontAlignment = "left",
            pageMargins = true,
            paddingTop = 12,
            paddingBottom = 12,
            paddingLeft = 16,
            paddingRight = 16
        )

        assertTrue(html.contains("--bg-color: #000000;"))
        assertTrue(html.contains("--text-color: #FFFFFF;"))
        assertTrue(html.contains("--font-family: 'NR-EBGaramond', 'Noto Serif', serif;"))
        assertTrue(html.contains("--font-weight: 700;"))
        assertTrue(html.contains("<h1 id=\"p_0\">Заголовок</h1>"))
        assertTrue(html.contains("<p id=\"p_1\" class=\"lead\">Первый абзац</p>"))
        assertTrue(html.contains("<p id=\"p_2\">Второй абзац</p>"))
        assertFalse(html.contains("id=\"old\""))
    }

    @Test
    fun cloudBookParser_validatesNonBookZipsAndParsesFb2AndZippedFb2() {
        val emptyFile = File(tempDir, "empty.fb2").apply { writeBytes(ByteArray(0)) }
        assertNull(CloudBookParser.parseDownloadedBook(emptyFile, "empty.fb2", context))

        val nonBookZip = buildZipFile("malware.zip", mapOf("classes.dex" to "binary".toByteArray()))
        assertNull(CloudBookParser.parseDownloadedBook(nonBookZip, "malware.zip", context))

        val fb2Content = """
            <?xml version="1.0" encoding="utf-8"?>
            <FictionBook>
              <description>
                <title-info>
                  <author><first-name>Иван</first-name><last-name>Ефремов</last-name></author>
                  <book-title>Туманность Андромеды</book-title>
                  <annotation><p>Великое Кольцо.</p></annotation>
                  <sequence name="Великое Кольцо" number="1"/>
                  <lang>ru</lang>
                </title-info>
              </description>
              <body><section><p>Начало книги.</p></section></body>
            </FictionBook>
        """.trimIndent()
        val fb2Zip = buildZipFile(
            "andromeda.fb2.zip",
            mapOf("andromeda.fb2" to fb2Content.toByteArray(Charsets.UTF_8))
        )

        val parsed = CloudBookParser.parseDownloadedBook(fb2Zip, "andromeda.fb2.zip", context)
        assertNotNull(parsed)
        assertEquals("Туманность Андромеды", parsed!!.title)
        assertEquals("Иван Ефремов", parsed.author)
        assertEquals("Великое Кольцо", parsed.series)
        assertEquals(1, parsed.seriesIndex)
        assertTrue(parsed.sha1.isNotBlank())
    }

    @Test
    fun bookFileResolver_resolvesDirectFileUriAndImportedFallback() = runBlocking {
        val directFile = File(tempDir, "book_direct.fb2").apply { writeText("<FictionBook/>") }
        val directResult = BookFileResolver.resolveBookFile(
            context,
            BookEntity(sha1 = "s-direct", title = "Direct", filePath = directFile.absolutePath)
        )
        assertEquals(directFile.absolutePath, directResult?.absolutePath)

        val fileUriResult = BookFileResolver.resolveBookFile(
            context,
            BookEntity(sha1 = "s-uri", title = "Uri", filePath = "file://${directFile.absolutePath}")
        )
        assertEquals(directFile.absolutePath, fileUriResult?.absolutePath)

        val importedDir = File(context.filesDir, "imported").apply { mkdirs() }
        val fallbackFile = File(importedDir, "sha-fallback-123.fb2").apply { writeText("<FictionBook/>") }
        val fallbackResult = BookFileResolver.resolveBookFile(
            context,
            BookEntity(sha1 = "sha-fallback-123", title = "Moved Book", filePath = "/non/existent/old_name.fb2")
        )
        assertEquals(fallbackFile.absolutePath, fallbackResult?.absolutePath)

        val missingResult = BookFileResolver.resolveBookFile(
            context,
            BookEntity(sha1 = "missing-sha", title = "Missing", filePath = "")
        )
        assertNull(missingResult)
    }
}
