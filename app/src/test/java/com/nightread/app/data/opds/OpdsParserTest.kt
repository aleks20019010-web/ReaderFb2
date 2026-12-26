package com.nightread.app.data.opds

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OpdsParserTest {

    @Test
    fun resolveUrl_handlesRelativeAndAbsoluteLinks() {
        assertNull(OpdsParser.resolveUrl("https://catalog.example/opds/", "   "))
        assertEquals("https://cdn.example/book.epub", OpdsParser.resolveUrl("https://catalog.example/opds/", "https://cdn.example/book.epub"))
        assertEquals("https://catalog.example/opds/authors", OpdsParser.resolveUrl("https://catalog.example/opds/", "authors"))
        assertEquals("https://catalog.example/search?q=dune", OpdsParser.resolveUrl("https://catalog.example/opds/", "/search?q=dune"))
    }

    @Test
    fun parseFeed_extractsFeedMetadataNavigationEntriesAndBookAcquisitions() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>Мой OPDS Каталог</title>
              <link rel="search" type="application/opensearchdescription+xml" href="/opensearch.xml" />
              <link rel="next" type="application/atom+xml" href="page2.xml" />
              <entry>
                <id>nav-1</id>
                <title>Новинки фантастики</title>
                <summary type="html">&lt;p&gt;Свежие поступления&lt;/p&gt;</summary>
                <link rel="subsection" type="application/atom+xml;profile=opds-catalog" href="/opds/scifi" />
              </entry>
              <entry>
                <id>book-1</id>
                <title>Солярис</title>
                <author><name>Станислав Лем</name></author>
                <updated>2025-05-01T10:00:00Z</updated>
                <summary>Классика научной фантастики.</summary>
                <link rel="http://opds-spec.org/image" href="/covers/solaris.jpg" />
                <link rel="http://opds-spec.org/image/thumbnail" href="/covers/solaris_thumb.jpg" />
                <link rel="http://opds-spec.org/acquisition" type="application/fb2+zip" href="/dl/solaris.fb2.zip" />
                <link rel="http://opds-spec.org/acquisition/open-access" type="application/epub+zip" href="/dl/solaris.epub" />
              </entry>
            </feed>
        """.trimIndent()

        val feed = OpdsParser.parseFeed(xml, "https://books.example/opds/")
        assertEquals("Мой OPDS Каталог", feed.title)
        assertEquals("https://books.example/opensearch.xml", feed.openSearchDescriptorUrl)
        assertEquals("https://books.example/opds/page2.xml", feed.nextPageUrl)
        assertEquals(2, feed.entries.size)

        val nav = feed.entries[0]
        assertFalse(nav.isBookEntry)
        assertEquals("https://books.example/opds/scifi", nav.navigationHref)
        assertEquals("Свежие поступления", nav.summary)

        val book = feed.entries[1]
        assertTrue(book.isBookEntry)
        assertNull(book.navigationHref)
        assertEquals("Станислав Лем", book.authors)
        assertEquals("https://books.example/covers/solaris.jpg", book.coverUrl)
        assertEquals("https://books.example/covers/solaris_thumb.jpg", book.thumbnailUrl)
        assertEquals(listOf("FB2.ZIP", "EPUB"), book.acquisitions.map { it.formatLabel })
        assertEquals("https://books.example/dl/solaris.epub", book.acquisitions[1].href)
    }

    @Test
    fun parseOpenSearchTemplate_prefersAtomOpdsTemplateUrl() {
        val osXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <OpenSearchDescription xmlns="http://a9.com/-/spec/opensearch/1.1/">
              <Url type="text/html" template="/web/search?q={searchTerms}" />
              <Url type="application/atom+xml;profile=opds-catalog" template="/opds/search?q={searchTerms}" />
            </OpenSearchDescription>
        """.trimIndent()

        val resolved = OpdsParser.parseOpenSearchTemplate(osXml, "https://books.example/opensearch.xml")
        assertNotNull(resolved)
        assertEquals("https://books.example/opds/search?q={searchTerms}", resolved)
    }
}
