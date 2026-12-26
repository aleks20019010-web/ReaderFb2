package com.nightread.app.service

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.nightread.app.data.BookHtmlCleaner
import com.nightread.app.data.CloudBookParser
import com.nightread.app.scanner.processors.ZipProcessor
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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class MalformedBooksAndTagsTest {

    private lateinit var context: Context
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(context.cacheDir, "malformed_books_tests").apply {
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

    private fun buildSyntheticMobiWithRawTextRecord(
        title: String,
        author: String,
        compression: Int,
        rawTextRecord: ByteArray,
        corruptExthTail: Boolean = false
    ): ByteArray {
        val titleBytes = title.toByteArray(Charsets.UTF_8)
        val authorBytes = author.toByteArray(Charsets.UTF_8)

        fun writeU32(out: ByteArrayOutputStream, v: Int) {
            out.write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(v).array())
        }

        fun writeU16(out: ByteArrayOutputStream, v: Int) {
            out.write(ByteBuffer.allocate(2).order(ByteOrder.BIG_ENDIAN).putShort(v.toShort()).array())
        }

        val exthRecords = ByteArrayOutputStream()
        fun addExthRecord(type: Int, payload: ByteArray) {
            writeU32(exthRecords, type)
            writeU32(exthRecords, 8 + payload.size)
            exthRecords.write(payload)
        }
        addExthRecord(100, authorBytes)
        addExthRecord(503, titleBytes)
        var exthCount = 2
        if (corruptExthTail) {
            // Invalid length (< 8) to verify EXTH loop breaks cleanly without infinite looping
            writeU32(exthRecords, 999)
            writeU32(exthRecords, 2)
            exthCount = 99
        }

        val exthRecBytes = exthRecords.toByteArray()
        val exthOut = ByteArrayOutputStream()
        exthOut.write("EXTH".toByteArray(Charsets.US_ASCII))
        writeU32(exthOut, 12 + exthRecBytes.size)
        writeU32(exthOut, exthCount)
        exthOut.write(exthRecBytes)
        val exthBytes = exthOut.toByteArray()

        val mobiHeaderLen = 244
        val fullNameOffset = 16 + mobiHeaderLen + exthBytes.size
        val rec0 = ByteArrayOutputStream()
        writeU16(rec0, compression)
        writeU16(rec0, 0)
        writeU32(rec0, rawTextRecord.size)
        writeU16(rec0, 1) // 1 text record
        writeU16(rec0, 4096)
        writeU32(rec0, 0)

        val mobiHeader = ByteArray(mobiHeaderLen)
        val mhBuf = ByteBuffer.wrap(mobiHeader).order(ByteOrder.BIG_ENDIAN)
        "MOBI".toByteArray(Charsets.US_ASCII).copyInto(mobiHeader, 0)
        mhBuf.putInt(4, mobiHeaderLen)
        mhBuf.putInt(28, 65001) // UTF-8
        mhBuf.putInt(84, fullNameOffset)
        mhBuf.putInt(88, titleBytes.size)
        mhBuf.putInt(108, 999)
        mhBuf.putInt(112, 0x40) // has EXTH
        rec0.write(mobiHeader)
        rec0.write(exthBytes)
        rec0.write(titleBytes)
        val rec0Bytes = rec0.toByteArray()

        val rec0Start = 78 + 16
        val rec1Start = rec0Start + rec0Bytes.size
        val out = ByteArrayOutputStream()
        out.write(ByteArray(76))
        writeU16(out, 2) // rec0 + rec1
        writeU32(out, rec0Start)
        out.write(ByteArray(4))
        writeU32(out, rec1Start)
        out.write(ByteArray(4))
        out.write(rec0Bytes)
        out.write(rawTextRecord)
        return out.toByteArray()
    }

    @Test
    fun fb2Parser_recoversFromOverlappingTagsBrokenEntitiesControlCharsBomAndTruncatedXml() {
        val longBrokenTail = "Повреждённый абзац номер ".repeat(110)
        val malformedFb2 = "\uFEFF" +
            "<?xml version=\"1.0\" encoding=\"x-nonexistent-charset\"?>\n" +
            "<FictionBook>\n" +
            "  <description><title-info>\n" +
            "    <author><first-name>Иван</first-name><last-name>Тестов</last-name></author>\n" +
            "    <book-title>Сломанный &amp; Роман &mdash; том 1</book-title>\n" +
            "    <annotation><p>Аннотация с &unknown_entity; и без закрытия\n" +
            "  </title-info></description>\n" +
            "  <body>\n" +
            "    <section>\n" +
            "      <title><p>Глава первая</p></title>\n" +
            "      <p>Текст\u0000 с \u0007управляющими &nbsp;и <strong>жирным и <emphasis>пересечением</strong></em> &laquo;цитатой&raquo;.</p>\n" +
            "      <p>$longBrokenTail\n" +
            "      <p id=\"cut_attr\" attr=\"unclosed\n" +
            "  <body name=\"notes\">\n" +
            "    <section id=\"n1\"><p>Примечание с &broken; и без закрытия section\n" +
            "  </body>\n" +
            "  <binary id=\"cover.jpg\" content-type=\"image/jpeg\">TRUNCATED_BASE64_WITHOUT_END"

        val parsed = Fb2Parser.parseFullFb2Stream(
            ByteArrayInputStream(malformedFb2.toByteArray(Charsets.UTF_8)),
            "Запасное название"
        )

        assertEquals("Сломанный & Роман — том 1", parsed.title)
        assertTrue(parsed.content.contains("[CHAPTER]Глава первая[/CHAPTER]"))
        assertTrue(parsed.content.contains("Повреждённый абзац номер"))
        assertFalse(parsed.content.contains("TRUNCATED_BASE64_WITHOUT_END"))
        assertFalse(parsed.content.contains('\u0000'))
        assertFalse(parsed.content.contains('\u0007'))

        // Pure binary garbage with .fb2 stream must not throw
        val garbage = byteArrayOf(0x00, 0xFF.toByte(), 0x13, 0x37, 0x01, 0x02, 0x03)
        val fallback = Fb2Parser.parseFullFb2Stream(ByteArrayInputStream(garbage), "Битый файл")
        assertEquals("Битый файл", fallback.title)
        assertEquals("Unknown Author", fallback.author)
        assertEquals("", fallback.content)
    }

    @Test
    fun epubParser_handlesMissingContainerBrokenOpfReversedAttrsMissingChaptersAndDirtyHtml() {
        // EPUB without META-INF/container.xml, reversed <item> attrs, missing spine files, missing images, and dirty XHTML
        val brokenEpub = buildZipFile(
            "broken.epub",
            mapOf(
                "OEBPS/package.opf" to """
                    <?xml version="1.0" encoding="utf-8"?>
                    <package xmlns="http://www.idpf.org/2007/opf" version="2.0">
                      <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                        <dc:title>Битый EPUB</dc:title>
                        <dc:creator>Мария Кривая</dc:creator>
                      </metadata>
                      <manifest>
                        <item href="Text/ch1%20part.xhtml" id="ch1" media-type="application/xhtml+xml"/>
                        <item id="ch_missing" href="Text/absent.xhtml" media-type="application/xhtml+xml"/>
                      </manifest>
                      <spine>
                        <itemref idref="ch1"/>
                        <itemref idref="ch_missing"/>
                        <itemref idref="unknown_idref"/>
                      </spine>
                    </package>
                """.trimIndent().toByteArray(),
                "OEBPS/Text/ch1 part.xhtml" to """
                    <html>
                      <head><title>Ignored Title</title><script>alert('xss')</script><style>p{color:red}</style></head>
                      <body>
                        <h1>Пролог</h1>
                        <p class="lead">Первый <strong style="color:red">жирный <em id="x">курсив</strong></em> и <a href="javascript:alert(1)">опасная ссылка</a>.</p>
                        <img src="../Images/missing_picture.png" alt="missing"/>
                        <p>Сноска<a class="noteref" href="notes.xhtml#fn1">[1]</a> &nbsp;&mdash;&nbsp;&laquo;текст&raquo;<br>перенос
                        <aside id="fn1"><p>Текст <a href="#back">↑</a> сноски</p></aside>
                      </body>
                    </html>
                """.trimIndent().toByteArray()
            )
        )

        val mediaDir = File(tempDir, "epub_media").apply { mkdirs() }
        val parsed = EpubParser.parseForReader(brokenEpub, "Fallback", mediaDir)

        assertEquals("Битый EPUB", parsed.title)
        assertEquals("Мария Кривая", parsed.author)
        assertTrue(parsed.content.contains("[CHAPTER]Пролог[/CHAPTER]"))
        assertTrue(parsed.content.contains("<b>жирный <i>курсив</b></i>"))
        assertTrue(parsed.content.contains("опасная ссылка"))
        assertFalse(parsed.content.contains("javascript:"))
        assertFalse(parsed.content.contains("alert('xss')"))
        assertFalse(parsed.content.contains("color:red"))
        assertTrue(parsed.content.contains("— «текст»"))
        assertEquals("Текст сноски", parsed.notes["fn1"])

        // Corrupt non-ZIP .epub must safely fall back
        val corruptEpub = File(tempDir, "not_a_zip.epub").apply {
            writeBytes("not a valid zip archive <broken".toByteArray())
        }
        val corruptParsed = EpubParser.parse(corruptEpub, "Запасное")
        assertEquals("Запасное", corruptParsed.title)
        assertEquals("", corruptParsed.content)
    }

    @Test
    fun fb3Parser_handlesMalformedDescriptionUnclosedBodyBrokenRelsAndCorruptZip() {
        val fakePng = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 1, 2, 3, 4)
        val brokenFb3 = buildZipFile(
            "broken.fb3",
            mapOf(
                "fb3/description.xml" to """
                    <fb3-description>
                      <title><main>Кривой FB3</main></title>
                      <author><first-name>Анна</first-name><last-name>Смирнова</last-name></author>
                      <sequence name="Тестовый цикл" number="not_a_number"/>
                      <annotation><p>Аннотация с <b>кривым тегом</annotation>
                    </fb3-description>
                """.trimIndent().toByteArray(),
                "fb3/body.xml" to """
                    <fb3-body>
                      <section>
                        <title>Глава 1</title>
                        <p>Текст сноски<noteref idref="#n1">[1]</noteref> и картинка<img src="rIdValid"/><img src="rIdMissing"/>
                        <p>Незакрытый абзац перед примечаниями
                      <notes>
                        <notebody id="n1"><p>Пояснение из битого FB3</p></notebody>
                      </notes>
                """.trimIndent().toByteArray(),
                "fb3/_rels/body.xml.rels" to """
                    <Relationships>
                      <Relationship Target="broken_without_id.jpg"/>
                      <Relationship Id="rIdValid" Target="/fb3/img/pic.png"/>
                    </Relationships>
                """.trimIndent().toByteArray(),
                "fb3/img/pic.png" to fakePng
            )
        )

        val mediaDir = File(tempDir, "fb3_media").apply { mkdirs() }
        val parsed = Fb3Parser.parseFb3(brokenFb3, "Fallback", extractContent = true, mediaDir = mediaDir)
        assertEquals("Кривой FB3", parsed.title)
        assertEquals("Анна Смирнова", parsed.author)
        assertEquals("Тестовый цикл", parsed.series)
        assertNull(parsed.seriesIndex)
        assertEquals("Аннотация с кривым тегом", parsed.annotation)
        assertEquals("Пояснение из битого FB3", parsed.notes["n1"])
        assertTrue(parsed.content.contains("class=\"book-illustration\""))
        assertTrue(parsed.content.contains("Незакрытый абзац перед примечаниями"))

        // FB3 missing body.xml -> empty placeholder without crash
        val noBodyFb3 = buildZipFile(
            "nobody.fb3",
            mapOf("fb3/description.xml" to "<fb3-description><title><main>Без тела</main></title></fb3-description>".toByteArray())
        )
        val noBodyParsed = Fb3Parser.parseFb3(noBodyFb3, "Fallback")
        assertEquals("Без тела", noBodyParsed.title)
        assertEquals("<p>Содержимое книги пусто.</p>", noBodyParsed.content)

        // Truncated ZIP bytes -> safe fallback
        val truncatedZip = brokenFb3.readBytes().copyOf(40)
        val truncatedParsed = Fb3Parser.parseBytes(truncatedZip, "Обрезанный FB3")
        assertEquals("Обрезанный FB3", truncatedParsed.title)
    }

    @Test
    fun mobiParser_handlesTruncatedPalmDocLz77MalformedExthOutOfBoundsHeadersAndDirtyHtml() {
        // PalmDOC LZ77 payload:
        // - 0x05 literal run of 5 bytes ("<p>Ab")
        // - plain ASCII bytes ("cd</p><p>Test ")
        // - valid backreference 0x80 0x29 -> distance = 5, length = (1 + 3) = 4 -> copies "Test"
        // - corrupted backreference 0xBF 0xFF -> distance = 2047 > currentSize (must be ignored!)
        // - truncated literal run 0x08 followed by only 6 bytes before EOF: "Ok</p>"
        val lz77Out = ByteArrayOutputStream().apply {
            write(0x05)
            write("<p>Ab".toByteArray(Charsets.US_ASCII))
            write("cd</p><p>Test ".toByteArray(Charsets.US_ASCII))
            write(0x80)
            write(0x29) // distance = (0 shl 5) or (0x29 shr 3) = 5, len = (0x29 and 0x07) + 3 = 4 -> "Test"
            write(0xBF)
            write(0xFF) // distance = 2047 -> out of bounds, ignored
            write(0x08) // asks for 8 literal bytes, only 6 remain before EOF
            write("Ok</p>".toByteArray(Charsets.US_ASCII))
        }.toByteArray()

        val mobiBytes = buildSyntheticMobiWithRawTextRecord(
            title = "Битый MOBI",
            author = "Борис Стругацкий",
            compression = 2, // PalmDOC LZ77
            rawTextRecord = lz77Out,
            corruptExthTail = true
        )

        val parsed = MobiParser.parseBytes(mobiBytes, "fallback")
        assertEquals("Битый MOBI", parsed.title)
        assertEquals("Борис Стругацкий", parsed.author)
        assertTrue(parsed.content.contains("<p>Abcd</p>"))
        assertTrue(parsed.content.contains("Test Test"))
        assertTrue(parsed.content.contains("Ok</p>"))

        // Truncated 2-byte LZ77 backreference (0x80 at EOF without second byte) must not throw
        val truncatedLz77 = ByteArrayOutputStream().apply {
            write("<p>Tail ".toByteArray(Charsets.US_ASCII))
            write(0x80) // missing 2nd byte at EOF
        }.toByteArray()
        val truncatedMobiBytes = buildSyntheticMobiWithRawTextRecord(
            title = "Обрезанный LZ77",
            author = "Автор",
            compression = 2,
            rawTextRecord = truncatedLz77
        )
        val truncatedLz77Parsed = MobiParser.parseBytes(truncatedMobiBytes, "fallback")
        assertEquals("Обрезанный LZ77", truncatedLz77Parsed.title)
        assertTrue(truncatedLz77Parsed.content.contains("Tail"))

        // Corrupt PDB offsets (numRecords = 500 on 90-byte array, rec0Offset = 10 < 78)
        val bogusPdb = ByteArray(90)
        bogusPdb[76] = 0x01
        bogusPdb[77] = 0xF4.toByte() // 500 records
        bogusPdb[81] = 10 // rec0Offset = 10 (< 78)
        val bogusParsed = MobiParser.parseBytes(bogusPdb, "Кривой PDB")
        assertEquals("Кривой PDB", bogusParsed.title)
        assertEquals("", bogusParsed.content)
    }

    @Test
    fun convertersAndCleaner_sanitizeOverlappingTagsScriptsMathBracketsAndTruncatedHtml() {
        // 1. Fb2ToHtmlConverterAdvanced fallback on broken/overlapping tags + <binary> stripping
        val brokenFb2Xml = """
            <FictionBook>
              <body>
                <section>
                  <title><p>Глава с ошибкой</title>
                  <p><b><i>Кривой</b></i> текст & условия</p>
                  <p>Незакрытый абзац
                </section>
              </body>
              <binary id="huge">SHOULD_BE_STRIPPED</binary>
            </FictionBook>
        """.trimIndent()

        val convertedBroken = Fb2ToHtmlConverterAdvanced.convert(
            fb2Xml = brokenFb2Xml,
            theme = "dark",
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
        assertTrue(convertedBroken.contains("column-container"))
        assertTrue(convertedBroken.contains("Кривой"))
        assertFalse(convertedBroken.contains("SHOULD_BE_STRIPPED"))

        // 2. Valid FB2 with escaped script tags in text must stay escaped in HTML output
        val escapedScriptFb2 = """
            <?xml version="1.0" encoding="utf-8"?>
            <FictionBook><body><section><p>Код: &lt;script&gt;alert(1)&lt;/script&gt;</p></section></body></FictionBook>
        """.trimIndent()
        val convertedEscaped = Fb2ToHtmlConverterAdvanced.convert(
            fb2Xml = escapedScriptFb2,
            theme = "light",
            fontSize = 18f,
            lineSpacing = 1.4f,
            fontFamily = "Serif",
            fontWeight = 400,
            fontAlignment = "justify",
            pageMargins = true,
            paddingTop = 8,
            paddingBottom = 8,
            paddingLeft = 8,
            paddingRight = 8
        )
        assertTrue(convertedEscaped.contains("&lt;script&gt;alert(1)&lt;/script&gt;"))
        assertFalse(convertedEscaped.contains("<script>alert(1)</script>"))

        // 3. EpubToHtmlConverter on unclosed tags, unknown theme, and data-id attribute
        val brokenXhtml = """<h1 id='old' class="hdr">Заголовок<p id="p99" data-id="keep">Первый <b class="x">жирный<p>Второй"""
        val epubHtml = EpubToHtmlConverter.convert(
            xhtmlContent = brokenXhtml,
            theme = "unknown_theme",
            fontSize = 17f,
            lineSpacing = 1.3f,
            fontFamily = "UnknownFont",
            fontWeight = 400,
            fontAlignment = "justify",
            pageMargins = false,
            paddingTop = 8,
            paddingBottom = 8,
            paddingLeft = 8,
            paddingRight = 8
        )
        assertTrue(epubHtml.contains("--bg-color: #FFFBF0;"))
        assertTrue(epubHtml.contains("<h1 id=\"p_0\" class=\"hdr\">"))
        assertTrue(epubHtml.contains("<p id=\"p_1\" data-id=\"keep\">"))
        assertTrue(epubHtml.contains("<p id=\"p_2\">"))
        assertFalse(epubHtml.contains("id='old'"))

        // 4. BookHtmlCleaner with dirty attributes, XSS, unclosed trailing tag, and math inequalities
        val dirtyHtml = """
            <p>Привет <strong onclick="evil()">мир</b> и <script>bad()</script>
            <a href="javascript:xss()">клик</a>
            <img src="https://evil.example/a.png" onerror="xss()">
            <img src="file:///covers/ok.jpg" alt="Тест < ok">
            <p>Хвост <em class="unclosed
        """.trimIndent()
        val cleaned = BookHtmlCleaner.cleanHtmlContent(dirtyHtml)
        assertFalse(cleaned.contains("bad()"))
        assertFalse(cleaned.contains("javascript:"))
        assertFalse(cleaned.contains("onclick"))
        assertFalse(cleaned.contains("evil.example"))
        assertTrue(cleaned.contains("<b>мир</b>"))
        assertTrue(cleaned.contains("клик"))
        assertTrue(cleaned.contains("alt=\"Тест &lt; ok\""))
        assertTrue(cleaned.contains("Хвост"))

        val mathPlain = "Если x < 5 и y > 2 & z < 10"
        assertEquals(mathPlain, BookHtmlCleaner.cleanHtmlContent(mathPlain))
    }

    @Test
    fun cloudBookParserAndZipProcessor_handleSpoofedBinaryBooksCorruptZipsAndTraversalNames() {
        // 1. Spoofed .fb2 containing PNG bytes instead of XML
        val pngHeader = byteArrayOf(
            0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(),
            0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D
        )
        val spoofedFb2 = File(tempDir, "spoofed.fb2").apply { writeBytes(pngHeader) }
        val parsedSpoofed = CloudBookParser.parseDownloadedBook(spoofedFb2, "spoofed.fb2", context)
        assertNotNull(parsedSpoofed)
        assertEquals("spoofed.fb2", parsedSpoofed!!.title)

        // 2. Corrupt .epub (invalid ZIP bytes) does not crash CloudBookParser
        val corruptEpub = File(tempDir, "corrupt.epub").apply { writeText("not-a-zip") }
        val parsedCorruptEpub = CloudBookParser.parseDownloadedBook(corruptEpub, "corrupt.epub", context)
        assertNotNull(parsedCorruptEpub)
        assertEquals("corrupt", parsedCorruptEpub!!.title)

        // 3. Archive with traversal entry name + __MACOSX junk + broken FB2 inside
        val brokenInnerFb2 = """
            <FictionBook>
              <description><title-info><book-title>Книга из архива</book-title><author><first-name>Олег</first-name><last-name>Волков</last-name></author></title-info></description>
              <body><p>Текст с &unknown; и <b>незакрытым тегом</body>
            </FictionBook>
        """.trimIndent()
        val fbzArchive = buildZipFile(
            "bundle.fbz",
            mapOf(
                "__MACOSX/._book.fb2" to "junk".toByteArray(),
                "../../escaped/book.fb2" to brokenInnerFb2.toByteArray(Charsets.UTF_8)
            )
        )

        assertTrue(ZipProcessor.hasSupportedBookInside(fbzArchive))
        val extracted = ZipProcessor.extractInnerBookToTemp(fbzArchive, context.cacheDir)
        assertNotNull(extracted)
        try {
            assertNotNull(extracted!!.tempFile)
            // Temp extraction must stay strictly inside cacheDir despite traversal entry name
            assertEquals(context.cacheDir.canonicalPath, extracted.tempFile!!.parentFile!!.canonicalPath)
        } finally {
            extracted?.tempFile?.delete()
        }

        val cloudFromFbz = CloudBookParser.parseDownloadedBook(fbzArchive, "bundle.fbz", context)
        assertNotNull(cloudFromFbz)
        assertEquals("Книга из архива", cloudFromFbz!!.title)
        assertEquals("Олег Волков", cloudFromFbz.author)

        // 4. Truncated/corrupt ZIP archive rejected cleanly
        val corruptZip = File(tempDir, "broken.zip").apply { writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 1, 2)) }
        assertFalse(ZipProcessor.hasSupportedBookInside(corruptZip))
        assertNull(CloudBookParser.parseDownloadedBook(corruptZip, "broken.zip", context))
    }
}
