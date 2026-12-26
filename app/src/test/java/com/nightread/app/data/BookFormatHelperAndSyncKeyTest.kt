package com.nightread.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BookFormatHelperAndSyncKeyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun isEbookAndSupported_recognizesStandardAndDoubleExtensions() {
        assertTrue(BookFormatHelper.isEbook("/books/novel.fb2"))
        assertTrue(BookFormatHelper.isEbook("/books/novel.FB2.ZIP"))
        assertTrue(BookFormatHelper.isEbook("/books/novel.fb3.zip"))
        assertTrue(BookFormatHelper.isEbook("/books/novel.epub"))
        assertTrue(BookFormatHelper.isEbook("/books/novel.mobi"))
        assertTrue(BookFormatHelper.isEbook("/books/novel.azw3"))

        assertFalse(BookFormatHelper.isEbook(null))
        assertFalse(BookFormatHelper.isEbook("/books/cover.jpg"))
        assertFalse(BookFormatHelper.isEbook("/books/notes.pdf"))
        assertFalse(BookFormatHelper.isSupported("/books/photo.png"))
    }

    @Test
    fun isWebViewBook_sniffsZipAndJpegMagicBytesOnBinOrExtensionlessFiles() {
        val zipBin = tempFolder.newFile("book.bin")
        zipBin.writeBytes(byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4, 0, 0))
        assertTrue(BookFormatHelper.isWebViewBook(zipBin.absolutePath))

        val jpgNoExt = tempFolder.newFile("image_no_ext")
        jpgNoExt.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 0))
        assertFalse(BookFormatHelper.isWebViewBook(jpgNoExt.absolutePath))
    }

    @Test
    fun isCloudBookCandidate_filtersOutNonBookZipsOversizedZipsAndDotfiles() {
        assertTrue(BookFormatHelper.isCloudBookCandidate("Война и мир.fb2.zip", 2_000_000L))
        assertTrue(BookFormatHelper.isCloudBookCandidate("Dune.epub", 5_000_000L))
        assertTrue(BookFormatHelper.isCloudBookCandidate("Архив_книги.zip", 3_000_000L))

        assertFalse(BookFormatHelper.isCloudBookCandidate(null))
        assertFalse(BookFormatHelper.isCloudBookCandidate("   "))
        assertFalse(BookFormatHelper.isCloudBookCandidate(".hidden.epub"))
        assertFalse(BookFormatHelper.isCloudBookCandidate("nightread-release.zip", 1_000_000L))
        assertFalse(BookFormatHelper.isCloudBookCandidate("project-main.zip", 1_000_000L))
        assertFalse(BookFormatHelper.isCloudBookCandidate("IMG_20250101.zip", 1_000_000L))
        assertFalse(BookFormatHelper.isCloudBookCandidate("scan.a6.zip", 1_000_000L))
        assertFalse(BookFormatHelper.isCloudBookCandidate("huge_archive.zip", 60L * 1024 * 1024))
    }

    @Test
    fun syncKeyHelper_identifiesFb2AndBuildsNormalizedSyncKey() {
        assertTrue(SyncKeyHelper.isFb2OrFb2Zip("book.fb2"))
        assertTrue(SyncKeyHelper.isFb2OrFb2Zip("BOOK.FB2.ZIP"))
        assertTrue(SyncKeyHelper.isFb2OrFb2Zip("story.fbz"))
        assertFalse(SyncKeyHelper.isFb2OrFb2Zip("book.epub"))

        assertEquals("abc123sha1", SyncKeyHelper.getSyncKey("/dir/Book.EPUB", "abc123sha1"))
        assertEquals("my_book.epub", SyncKeyHelper.getSyncKey("/dir/My_Book.EPUB", null))
        assertEquals("my_book.epub", SyncKeyHelper.getSyncKey("/dir/My_Book.EPUB", "   "))
    }
}
