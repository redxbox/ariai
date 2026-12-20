package com.ariai.app.util

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.StringReader
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentIOTest {
    @Test
    fun textReaderHonorsCharacterLimit() {
        assertEquals("abc", StringReader("abcdef").readTextBounded(3))
        assertEquals("abcdef", StringReader("abcdef").readTextBounded(10))
    }

    @Test
    fun byteReaderReturnsContentWithinLimit() {
        val bytes = byteArrayOf(1, 2, 3, 4, 5)
        val result = readBytesBounded(ByteArrayInputStream(bytes), maxBytes = 5, message = "too large")
        assertArrayEquals(bytes, result)
    }

    @Test
    fun byteReaderRejectsOverflow() {
        val error = assertThrows(AttachmentReadException::class.java) {
            readBytesBounded(ByteArrayInputStream(byteArrayOf(1, 2, 3, 4, 5)), 4, "too large")
        }
        assertEquals("too large", error.message)
    }

    @Test
    fun copyChecksLimitBeforeWritingOverflowingChunk() {
        val output = ByteArrayOutputStream()
        assertThrows(AttachmentReadException::class.java) {
            copyBounded(ByteArrayInputStream(byteArrayOf(1, 2, 3, 4, 5)), output, 4, "too large")
        }
        assertEquals(0, output.size())
    }

    @Test
    fun limitedWriterTracksExactFitAndTruncation() {
        val exact = LimitedTextWriter(3)
        exact.write(charArrayOf('a', 'b', 'c'), 0, 3)
        assertEquals("abc", exact.value())
        assertFalse(exact.wasTruncated)

        val truncated = LimitedTextWriter(3)
        truncated.write(charArrayOf('a', 'b', 'c', 'd', 'e'), 1, 4)
        assertEquals("bcd", truncated.value())
        assertTrue(truncated.wasTruncated)
    }
}
