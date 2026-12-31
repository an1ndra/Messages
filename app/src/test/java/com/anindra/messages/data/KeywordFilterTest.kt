package com.anindra.messages.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeywordFilterTest {

    @Test
    fun emptyListBlocksNothing() {
        assertFalse(KeywordFilter.isBlocked("anything at all", emptySet()))
    }

    @Test
    fun matchesSubstringCaseInsensitively() {
        val keywords = setOf("OTP", "winner")
        assertTrue(KeywordFilter.isBlocked("Your OTP is 1234", keywords))
        assertTrue(KeywordFilter.isBlocked("you are a WINNER!", keywords))
        assertTrue(KeywordFilter.isBlocked("winner", keywords))
    }

    @Test
    fun nonMatchingBodyIsAllowed() {
        assertFalse(KeywordFilter.isBlocked("See you at 8", setOf("OTP", "winner")))
    }

    @Test
    fun blankKeywordsAreIgnored() {
        assertFalse(KeywordFilter.isBlocked("hello world", setOf("", "   ")))
        assertTrue(KeywordFilter.isBlocked("hello world", setOf("", "world")))
    }

    @Test
    fun blockedMessagesRouteToTrash() {
        assertEquals(
            KeywordFilter.Route.TRASH,
            KeywordFilter.route("Your OTP is 1234", setOf("OTP"))
        )
    }

    @Test
    fun allowedMessagesRouteToInbox() {
        assertEquals(
            KeywordFilter.Route.INBOX,
            KeywordFilter.route("See you at 8", setOf("OTP"))
        )
    }

    @Test
    fun allowedSenderBypassesKeywordBlock() {
        val keywords = setOf("free prize")
        val body = "You won a free prize"
        assertTrue(KeywordFilter.isBlocked(body, keywords))
        assertFalse(KeywordFilter.isBlocked(body, keywords, senderAllowed = true))
        assertEquals(
            KeywordFilter.Route.INBOX,
            KeywordFilter.route(body, keywords, senderAllowed = true)
        )
        assertEquals(
            InboundKind.NORMAL,
            InboundIngest.classify(
                addressBlocked = false,
                body = body,
                keywords = keywords,
                keywordSenderAllowed = true
            )
        )
        assertEquals(
            MmsBlockRouting.Decision.DELIVER,
            MmsBlockRouting.decide(
                isMe = false,
                addressBlocked = false,
                body = body,
                keywords = keywords,
                keywordSenderAllowed = true
            )
        )
    }

    @Test
    fun senderAllowlistMatchesSpellingsAndAlphanumericIds() {
        assertTrue(KeywordFilter.isSenderAllowed(setOf("+15551230000"), "+15551230000"))
        assertTrue(KeywordFilter.isSenderAllowed(setOf("A1 SRB"), "a1 srb"))
        assertFalse(KeywordFilter.isSenderAllowed(setOf("+15551230000"), "+15551230001"))
        assertFalse(KeywordFilter.isSenderAllowed(emptySet(), "+15551230000"))
        assertFalse(KeywordFilter.isSenderAllowed(setOf("+15551230000"), ""))
    }
}
