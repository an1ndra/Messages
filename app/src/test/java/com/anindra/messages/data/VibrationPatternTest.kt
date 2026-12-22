package com.anindra.messages.data

import com.anindra.messages.sms.NotificationChannels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VibrationPatternTest {

    @Test
    fun theDefaultPatternIsBlankAndDecodesToNoOverride() {
        assertEquals("", VibrationPattern.DEFAULT)
        assertNull(VibrationPattern.decode(VibrationPattern.DEFAULT))
        assertEquals("", VibrationPattern.channelSuffix(VibrationPattern.DEFAULT))
    }

    @Test
    fun presetsRoundTripThroughStorage() {
        listOf(
            VibrationPattern.SHORT to VibrationPattern.SHORT_KEY,
            VibrationPattern.DOUBLE to VibrationPattern.DOUBLE_KEY,
            VibrationPattern.LONG to VibrationPattern.LONG_KEY,
            VibrationPattern.HEARTBEAT to VibrationPattern.HEARTBEAT_KEY
        ).forEach { (pattern, key) ->
            assertEquals(key, VibrationPattern.encode(pattern))
            assertNotNull(VibrationPattern.decode(key))
            assertEquals(key, VibrationPattern.canonical(key))
        }
        assertTrue(VibrationPattern.PRESET_KEYS.contains(VibrationPattern.HEARTBEAT_KEY))
    }

    @Test
    fun customInputIsNormalisedAndValidated() {
        assertEquals("0,80,100,80", VibrationPattern.canonical("  0, 80 ; 100  80 "))
        assertNotNull(VibrationPattern.canonical("0,100,100,100"))

        // Invalid shapes: blank, odd, non-numeric, negative, zero on-duration,
        // too long, and over the per-step/total caps.
        assertNull(VibrationPattern.canonical(""))
        assertNull(VibrationPattern.canonical("0"))
        assertNull(VibrationPattern.canonical("0,80,100"))
        assertNull(VibrationPattern.canonical("0,abc"))
        assertNull(VibrationPattern.canonical("-1,80"))
        assertNull(VibrationPattern.canonical("0,0"))
        assertNull(VibrationPattern.canonical("0,5001"))
        assertNull(VibrationPattern.canonical((0 until 22).joinToString(",") { "100" }))
        assertNull(VibrationPattern.canonical((0 until 16).joinToString(",") { "5000" }))
    }

    @Test
    fun aCustomPatternGetsADeterministicChannelIdSuffix() {
        val stored = VibrationPattern.canonical("0, 120, 60, 120")!!
        val first = VibrationPattern.channelSuffix(stored)
        val second = VibrationPattern.channelSuffix(stored)
        assertEquals(first, second)
        assertTrue(first.startsWith("vpc"))
        assertEquals("vpshort", VibrationPattern.channelSuffix(VibrationPattern.SHORT_KEY))
        assertEquals("vpdouble", VibrationPattern.channelSuffix(VibrationPattern.DOUBLE_KEY))
        assertEquals("vplong", VibrationPattern.channelSuffix(VibrationPattern.LONG_KEY))
        assertEquals("vpheart", VibrationPattern.channelSuffix(VibrationPattern.HEARTBEAT_KEY))
    }

    @Test
    fun patternedChannelIdsRoundTripWithoutBeingMistakenForLegacy() {
        val patterned = NotificationChannels.forConversation(42, VibrationPattern.DOUBLE_KEY)
        assertEquals("messages_convo_42_vpdouble", patterned)
        assertEquals(42L, NotificationChannels.conversationIdOf(patterned))
        assertFalse(NotificationChannels.isLegacyConversationChannel(patterned))
        assertTrue(NotificationChannels.isLegacyConversationChannel("messages_convo_42_default"))
        assertFalse(NotificationChannels.isLegacyConversationChannel("messages_convo_42"))
        assertEquals("messages_convo_42", NotificationChannels.forConversation(42))
    }
}
