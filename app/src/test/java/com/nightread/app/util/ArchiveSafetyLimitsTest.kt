package com.nightread.app.util

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

class ArchiveSafetyLimitsTest {

    @Test
    fun readBytesBounded_truncatesSafelyWhenThrowDisabled() {
        val data = ByteArray(100) { (it % 127).toByte() }
        val result = ArchiveSafetyLimits.readBytesBounded(
            input = ByteArrayInputStream(data),
            maxBytes = 32,
            throwOnOverflow = false
        )
        assertEquals(32, result.size)
        assertArrayEquals(data.copyOf(32), result)
    }

    @Test
    fun readBytesBounded_throwsOnOverflowWhenEnabled() {
        val data = ByteArray(33) { 1 }
        try {
            ArchiveSafetyLimits.readBytesBounded(
                input = ByteArrayInputStream(data),
                maxBytes = 32,
                throwOnOverflow = true
            )
            fail("Expected IOException when stream exceeds maxBytes")
        } catch (_: IOException) {
            // expected
        }
    }

    @Test
    fun readBytesBounded_allowsExactLimitWhenThrowEnabled() {
        val data = ByteArray(32) { 7 }
        val result = ArchiveSafetyLimits.readBytesBounded(
            input = ByteArrayInputStream(data),
            maxBytes = 32,
            throwOnOverflow = true
        )
        assertEquals(32, result.size)
    }

    @Test
    fun copyBounded_throwsOnOverflow() {
        val data = ByteArray(65) { 2 }
        val out = ByteArrayOutputStream()
        try {
            ArchiveSafetyLimits.copyBounded(ByteArrayInputStream(data), out, 64L)
            fail("Expected IOException when copied bytes exceed maxBytes")
        } catch (_: IOException) {
            // expected
        }
    }

    @Test
    fun isPathInsideDirectory_rejectsPrefixSiblingAndTraversal() {
        val base = File("/tmp/nightread_unzip_base")
        assertTrue(ArchiveSafetyLimits.isPathInsideDirectory(base, File(base, "sub/file.xhtml")))
        assertFalse(ArchiveSafetyLimits.isPathInsideDirectory(base, File("/tmp/nightread_unzip_base_evil/file.xhtml")))
        assertFalse(ArchiveSafetyLimits.isPathInsideDirectory(base, File(base, "../escape.txt")))
    }
}
