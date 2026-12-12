package com.anindra.messages.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * L12-05: the text preparation behind read-aloud — collapsed whitespace,
 * nothing to say for an empty message, and long messages split into
 * speak-sized chunks without losing words.
 */
class Lane12ReadAloudTest {

    @Test
    fun nothingToSayPreparesToNull() {
        assertNull(ReadAloudText.prepare(null))
        assertNull(ReadAloudText.prepare(""))
        assertNull(ReadAloudText.prepare("   \n\t  "))
    }

    @Test
    fun whitespaceCollapsesForSpeech() {
        assertEquals("see you at 8", ReadAloudText.prepare("see  you\n\nat   8  "))
    }

    @Test
    fun overlongTextIsCapped() {
        val prepared = ReadAloudText.prepare("a".repeat(ReadAloudText.MAX_TOTAL_CHARS + 100))
        assertEquals(ReadAloudText.MAX_TOTAL_CHARS, prepared?.length)
    }

    @Test
    fun shortTextIsOneChunk() {
        assertEquals(listOf("hello there"), ReadAloudText.chunks("hello there"))
        assertEquals(emptyList<String>(), ReadAloudText.chunks(""))
    }

    @Test
    fun longTextSplitsWithinTheLimit() {
        val text = "This is a sentence worth hearing. ".repeat(60)
        val chunks = ReadAloudText.chunks(text.trim())
        assertTrue(chunks.size > 1)
        chunks.forEach { chunk ->
            assertTrue(chunk.isNotEmpty())
            assertTrue(chunk.length <= ReadAloudText.MAX_CHUNK_CHARS)
        }
        // No word is lost at a boundary: rejoining the chunks carries the
        // same words as the original.
        assertEquals(text.trim().split(" "), chunks.joinToString(" ").split(" ").filter { it.isNotEmpty() })
    }
}
