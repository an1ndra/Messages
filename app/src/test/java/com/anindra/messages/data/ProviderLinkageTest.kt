package com.anindra.messages.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #780: a provider id reused after another app restored the database must not
 *  hide the new row behind the old local message. */
class ProviderLinkageTest {

    private val base = 1_790_279_506_000L

    @Test
    fun matchingMessageIsStillConsideredImported() {
        val stored = ProviderLinkage.Stored("Bonjour", base, isMe = false)
        assertFalse(ProviderLinkage.isStale(stored, "Bonjour", base, isMe = false))
        // A linked local send can carry the time our composer made the row,
        // which is within the same day of the provider's timestamp.
        assertFalse(ProviderLinkage.isStale(stored, "Bonjour", base + 30_000L, isMe = false))
    }

    @Test
    fun differentTextOrDirectionMarksTheMappingStale() {
        val stored = ProviderLinkage.Stored("Old sent message", base, isMe = true)
        assertTrue(ProviderLinkage.isStale(stored, "New incoming", base, isMe = false))
        assertTrue(ProviderLinkage.isStale(stored, "New incoming", base, isMe = true))
    }

    @Test
    fun aReusedIdOnAnotherDayMarksTheMappingStaleEvenWithTheSameText() {
        val stored = ProviderLinkage.Stored("Tkt", base, isMe = false)
        assertTrue(ProviderLinkage.isStale(stored, "Tkt", base + 3L * 86_400_000L, isMe = false))
    }
}
