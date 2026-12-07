package com.anindra.messages.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a tile accepts, once the picker has answered.
 *
 * Each picker is launched with a filter, but a provider can ignore it — a
 * document provider that offers everything, or a file named `.mp4` that is
 * really audio. The check on the way back is what makes "Audio means only
 * audio" true rather than likely.
 */
class AttachKindTest {

    @Test
    fun eachKindAcceptsItsOwnPrefix() {
        assertTrue(AttachKind.IMAGE.accepts("image/jpeg"))
        assertTrue(AttachKind.IMAGE.accepts("IMAGE/PNG"))
        assertTrue(AttachKind.VIDEO.accepts("video/mp4"))
        assertTrue(AttachKind.AUDIO.accepts("audio/mpeg"))
        assertTrue(AttachKind.AUDIO.accepts("audio/mp4"))
    }

    @Test
    fun eachKindRejectsTheOthers() {
        assertFalse(AttachKind.IMAGE.accepts("video/mp4"))
        assertFalse(AttachKind.VIDEO.accepts("image/jpeg"))
        assertFalse(AttachKind.AUDIO.accepts("video/mp4"))
        assertFalse(AttachKind.IMAGE.accepts("audio/mpeg"))
        assertFalse(AttachKind.VIDEO.accepts("application/pdf"))
    }

    @Test
    fun anUnknownTypeIsAcceptedRatherThanDropped() {
        // Some providers report no type for a document URI. Rejecting on "we do
        // not know" would throw away a file the user can plainly see is right.
        assertTrue(AttachKind.AUDIO.accepts(null))
        assertTrue(AttachKind.IMAGE.accepts(""))
        assertTrue(AttachKind.VIDEO.accepts("  "))
    }

    @Test
    fun everyKindCanSayWhatItRefused() {
        AttachKind.entries.forEach {
            assertTrue("${it.name} has no message to show", it.rejection != 0)
        }
    }
}
