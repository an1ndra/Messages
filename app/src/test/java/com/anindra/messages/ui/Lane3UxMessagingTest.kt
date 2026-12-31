package com.anindra.messages.ui

import com.anindra.messages.data.InboundIngest
import com.anindra.messages.data.InboundKind
import com.anindra.messages.data.KeywordFilter
import com.anindra.messages.data.MessageSearch
import com.anindra.messages.data.MmsBlockRouting
import com.anindra.messages.data.NotificationActionExtras
import com.anindra.messages.data.MutePolicy
import com.anindra.messages.data.ReactionFallback
import com.anindra.messages.data.ScheduledMessage
import com.anindra.messages.data.SearchFilters
import com.anindra.messages.data.UnreadCountRestore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Lane3UxMessagingTest {

    // Draft autosave

    @Test
    fun draftWaitsForLoadAndDebounce() {
        assertFalse(DraftAutosave.shouldSave(false, "hi", "", 10_000, 0))
        assertFalse(DraftAutosave.shouldSave(true, "hi", "hi", 10_000, 0))
        assertFalse(DraftAutosave.shouldSave(true, "hi", "", 399, 0))
        assertTrue(DraftAutosave.shouldSave(true, "hi", "", 400, 0))
        assertTrue(DraftAutosave.shouldSaveOnLeave(true, "hi", ""))
        assertFalse(DraftAutosave.shouldSaveOnLeave(true, "hi", "hi"))
    }

    // Search groundwork

    @Test
    fun likeEscapeKeepsWildcardsLiteral() {
        assertEquals("%100\\%\\_\\\\%", MessageSearch.likePattern("100%_\\"))
        assertEquals(listOf("cat", "dog"), MessageSearch.searchTokens(" cat  dog "))
    }

    @Test
    fun ftsMatchQuotesAndPrefixesEveryToken() {
        assertEquals("\"cat\"* AND \"do\"\"g\"*", MessageSearch.ftsMatch("cat do\"g"))
        assertNull(MessageSearch.ftsMatch("  "))
        assertNull(MessageSearch.ftsMatch(""))
    }

    @Test
    fun anyFilterCoversFromAndMessageFilters() {
        assertFalse(SearchFilters.parse("plain text").filters.hasAnyFilter)
        assertTrue(SearchFilters.parse("from:Campus cat").filters.hasAnyFilter)
        assertTrue(SearchFilters.parse("has:attachment cat").filters.hasAnyFilter)
        assertTrue(SearchFilters.parse("cat").filters.plainText == "cat")
    }

    // Notification extras, mute, unread restore

    @Test
    fun notificationExtrasPreferExactConversationAndSubscription() {
        assertEquals("conversation_id", NotificationActionExtras.EXTRA_CONVERSATION_ID)
        assertEquals("subscription_id", NotificationActionExtras.EXTRA_SUBSCRIPTION_ID)
        assertEquals(7L, NotificationActionExtras.resolveConversationId(7L, 3L))
        assertEquals(3L, NotificationActionExtras.resolveConversationId(-1L, 3L))
        assertNull(NotificationActionExtras.resolveConversationId(-1L, null))
        assertEquals(2, NotificationActionExtras.resolveSubId(2, 1))
        assertEquals(1, NotificationActionExtras.resolveSubId(-1, 1))
    }

    @Test
    fun mutedChannelNeverNotifiesOrWakes() {
        assertFalse(MutePolicy.mayNotify(channelMuted = true))
        assertTrue(MutePolicy.mayNotify(channelMuted = false))
        assertFalse(MutePolicy.mayWake(channelMuted = true, silentRepost = false))
        assertFalse(MutePolicy.mayWake(channelMuted = false, silentRepost = true))
        assertTrue(MutePolicy.mayWake(channelMuted = false, silentRepost = false))
    }

    @Test
    fun markUnreadRestoresThePreviousCount() {
        assertEquals(5, UnreadCountRestore.restoredCount(5))
        assertEquals(1, UnreadCountRestore.restoredCount(0))
        assertEquals(1, UnreadCountRestore.restoredCount(-3))
    }

    // Reaction fallback parsing and matching

    @Test
    fun reactionParseStripsOuterQuotes() {
        assertEquals(
            ReactionFallback.Parsed("👍", "hello world", true),
            ReactionFallback.parse("Reacted 👍 to \u201Chello world\u201D")
        )
        assertEquals(
            ReactionFallback.Parsed("❤️", "hi there", false),
            ReactionFallback.parse("Removed ❤️ from \"hi there\"")
        )
        assertEquals("hello world", ReactionFallback.normalizedSnippet(" \u201C hello  world \u201D "))
    }

    @Test
    fun reactionParseReadsIosWordedTapbacks() {
        assertEquals(
            ReactionFallback.Parsed("❤️", "Dune", true),
            ReactionFallback.parse("Loved \u201CDune\u201D")
        )
        assertEquals(
            ReactionFallback.Parsed("👍", "Dune", true),
            ReactionFallback.parse("Liked \u201CDune\u201D")
        )
        assertEquals(
            ReactionFallback.Parsed("😂", "Dune", true),
            ReactionFallback.parse("Laughed at \u201CDune\u201D")
        )
        assertEquals(
            ReactionFallback.Parsed("❓", "Dune", false),
            ReactionFallback.parse("Removed a question mark from \u201CDune\u201D")
        )
        assertEquals(
            ReactionFallback.Parsed("👎", "Dune", false),
            ReactionFallback.parse("Removed a dislike from \u201CDune\u201D")
        )
    }

    @Test
    fun reactionParseDoesNotEatOrdinarySentences() {
        assertNull(ReactionFallback.parse("Loved \"Dune\" the movie"))
        assertNull(ReactionFallback.parse("Removed you from the group"))
        assertNull(ReactionFallback.parse("Reacted to the news"))
        assertNull(ReactionFallback.parse("just a normal message"))
    }

    @Test
    fun reactionMatchIsPrefixAfterNormalisation() {
        assertTrue(ReactionFallback.matchesBody("hello   world again", "\u201Chello world\u201D"))
        assertTrue(ReactionFallback.matchesBody("Hello world", "hello"))
        assertFalse(ReactionFallback.matchesBody("say hello world", "hello"))
        assertFalse(ReactionFallback.matchesBody("hello", ""))
    }

    // MMS and general ingest classification

    @Test
    fun classifyBlocksNumberBeforeKeywordAndNeverOwn() {
        assertEquals(
            InboundKind.BLOCKED_NUMBER,
            InboundIngest.classify(true, "winner prize", setOf("winner"))
        )
        assertEquals(
            InboundKind.BLOCKED_KEYWORD,
            InboundIngest.classify(false, "You are a WINNER", setOf("winner"))
        )
        assertEquals(
            InboundKind.NORMAL,
            InboundIngest.classify(true, "winner", setOf("winner"), isMe = true)
        )
        assertEquals("winner", KeywordFilter.matchedKeyword("a WINNER here", setOf("winner", "prize")))
    }

    @Test
    fun mmsRoutingMirrorsSmsAndOnlyDeliveredNotifies() {
        assertEquals(
            MmsBlockRouting.Decision.BLOCKED_NUMBER,
            MmsBlockRouting.decide(false, true, "photo", emptySet())
        )
        assertEquals(
            MmsBlockRouting.Decision.BLOCKED_KEYWORD,
            MmsBlockRouting.decide(false, false, "WIN a prize", setOf("win"))
        )
        assertEquals(
            MmsBlockRouting.Decision.DELIVER,
            MmsBlockRouting.decide(true, true, "WIN", setOf("win"))
        )
        assertEquals(
            MmsBlockRouting.Decision.DELIVER,
            MmsBlockRouting.decide(false, false, "", setOf("win"))
        )
        assertFalse(MmsBlockRouting.shouldNotify(MmsBlockRouting.Decision.BLOCKED_NUMBER))
        assertFalse(MmsBlockRouting.shouldCountUnread(MmsBlockRouting.Decision.BLOCKED_KEYWORD))
        assertTrue(MmsBlockRouting.shouldNotify(MmsBlockRouting.Decision.DELIVER))
        assertEquals(
            "blocked_keyword",
            MmsBlockRouting.blockedReason(MmsBlockRouting.Decision.BLOCKED_KEYWORD)
        )
        assertNull(MmsBlockRouting.blockedReason(MmsBlockRouting.Decision.BLOCKED_NUMBER))
    }

    // OTP tap-copy

    @Test
    fun otpTapCopyFindsTheCodeAtTheTapOffset() {
        val body = "Your OTP is 482913 ok"
        assertEquals("482913", OtpTapCopy.codeAt(body, body.indexOf("482913") + 2))
        assertNull(OtpTapCopy.codeAt(body, 0))
        assertNull(OtpTapCopy.codeAt(body, body.length - 1))
        assertEquals("482 913", OtpTapCopy.clipboardText(" 482 913 "))
    }

    // Scheduled re-arm after reboot

    @Test
    fun rearmPlanSplitsFutureFromOverdue() {
        val now = 10_000L
        val rows = listOf(
            ScheduledMessage(1, "+1", "later", now + 5_000, 1),
            ScheduledMessage(2, "+1", "due", now, 1),
            ScheduledMessage(3, "+1", "past", now - 1, 1)
        )
        val plan = ScheduledRearmPlan.plan(rows, now)
        assertEquals(listOf(1L), plan.rearm.map { it.id })
        assertEquals(listOf(2L, 3L), plan.overdue.map { it.id })
        assertTrue(ScheduledRearmPlan.plan(emptyList(), now).rearm.isEmpty())
    }

    @Test
    fun scheduledBodyEditIsWiredThroughTheScreenCallback() {
        val main = generateSequence(java.io.File("").absoluteFile) { it.parentFile }
            .map { java.io.File(it, "app/src/main") }
            .firstOrNull { java.io.File(it, "java").isDirectory }
            ?: error("app/src/main not found")
        val source = java.io.File(
            main, "java/com/anindra/messages/ui/ScheduledMessagesScreen.kt"
        ).readText()
        assertTrue(source.contains("onEditScheduledBody"))
        assertTrue(source.contains("onEditBody"))
        assertTrue(source.contains("settings_scheduled_edit_body"))
        assertTrue(source.contains("trimmed != sm.body.trim()"))
        // No standalone dialog composable: it would need its own preview, and
        // the screen is the exempt, ViewModel-taking surface.
        assertFalse(source.contains("fun ScheduledBodyEditDialog("))
    }
}
