package com.anindra.messages.data

import org.junit.Assert.assertEquals
import org.junit.Test

class MessageBodyTest {

    @Test
    fun stripsATrailingNewline() {
        assertEquals("hello", MessageBody.normalize("hello\n"))
    }

    @Test
    fun stripsMultipleTrailingNewlines() {
        assertEquals("hello", MessageBody.normalize("hello\n\n\n"))
    }

    @Test
    fun stripsTrailingWhitespaceAndNewlines() {
        assertEquals("hello", MessageBody.normalize("hello \n \t\n"))
        assertEquals("hello", MessageBody.normalize("hello   "))
    }

    @Test
    fun preservesInteriorNewlines() {
        assertEquals("line1\nline2", MessageBody.normalize("line1\nline2\n"))
        assertEquals("a\n\nb", MessageBody.normalize("a\n\nb\n\n"))
    }

    @Test
    fun leavesCleanBodiesUntouched() {
        assertEquals("hello", MessageBody.normalize("hello"))
        assertEquals("line1\nline2", MessageBody.normalize("line1\nline2"))
    }

    @Test
    fun handlesEmptyAndWhitespaceOnly() {
        assertEquals("", MessageBody.normalize(""))
        assertEquals("", MessageBody.normalize("\n\n"))
        assertEquals("", MessageBody.normalize("   "))
    }

    /** An inbound body is read again before it is filed, so a Wordle grid that
     *  arrived as `â¬›` triples is stored as squares (#652). */
    @Test
    fun inboundReadsAGridOfSquaresAgain() {
        val grid = "Wordle 2,002 4/6*\n\n⬛⬛🟨⬛⬛"
        val broken = String(
            grid.toByteArray(java.nio.charset.StandardCharsets.UTF_8),
            java.nio.charset.StandardCharsets.ISO_8859_1,
        )
        assertEquals(grid, MessageBody.inbound(broken))
    }

    @Test
    fun inboundStillTrimsAndLeavesCleanTextAlone() {
        assertEquals("hello", MessageBody.inbound("hello\n"))
        assertEquals("Café", MessageBody.inbound("Café"))
    }

    /** Outgoing text is the sender's own: only trimming applies. */
    @Test
    fun normalizeDoesNotRepair() {
        val broken = "\u00E2\u00AC\u009B"
        assertEquals(broken, MessageBody.normalize(broken))
    }
}
