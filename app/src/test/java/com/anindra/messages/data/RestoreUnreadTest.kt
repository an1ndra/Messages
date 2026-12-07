package com.anindra.messages.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * #604: a restore marked every message unread, so a thread with 80 messages
 * came back as 80 unread and the badge counted work the user had already done.
 *
 * The database keeps read state in one number per conversation — `unread_count`,
 * covering its newest incoming messages — so a merged backup can only add what
 * that number still accounts for. A conversation inserted whole already carries
 * the number and must add nothing.
 */
class RestoreUnreadTest {

    private val main: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main") }
            .firstOrNull { File(it, "java").isDirectory }
            ?: error("app/src/main not found")
    }

    private fun src(path: String) = File(main, path).readText()

    @Test
    fun aFreshConversationAddsNothingOnTopOfItsRestoredCount() {
        assertEquals(
            "80 messages restored with unread_count 2 must stay 2, not become 82",
            0,
            RestoreUnread.toAdd(conversationCreated = true, backupUnread = 2, incomingAdded = 80)
        )
        assertEquals(
            "a fully read thread restores fully read",
            0,
            RestoreUnread.toAdd(conversationCreated = true, backupUnread = 0, incomingAdded = 80)
        )
    }

    @Test
    fun aMergedThreadOnlyGainsWhatTheBackupStillHeldUnread() {
        assertEquals(
            "three unread in the backup are three messages, not fifty",
            3,
            RestoreUnread.toAdd(conversationCreated = false, backupUnread = 3, incomingAdded = 50)
        )
        assertEquals(
            "a read backup adds nothing to an existing unread count",
            0,
            RestoreUnread.toAdd(conversationCreated = false, backupUnread = 0, incomingAdded = 50)
        )
        assertEquals(
            "no more than the messages this merge actually inserted",
            2,
            RestoreUnread.toAdd(conversationCreated = false, backupUnread = 9, incomingAdded = 2)
        )
    }

    @Test
    fun nonsenseInputsCannotInventUnread() {
        assertEquals(0, RestoreUnread.toAdd(false, backupUnread = -4, incomingAdded = 10))
        assertEquals(0, RestoreUnread.toAdd(false, backupUnread = 5, incomingAdded = -1))
    }

    @Test
    fun theMergeCarriesReadStateAndBlockedSenders() {
        val repo = src("java/com/anindra/messages/data/Repository.kt")
        assertTrue(
            "the unread decision has to be the one place the merge adds unread",
            Regex("""RestoreUnread\.toAdd\([\s\S]{0,220}?conversationCreated = tId in createdConversations""")
                .containsMatchIn(repo)
        )
        assertFalse(
            "bumping one unread per restored message is the bug this replaces",
            repo.contains("unreadBump")
        )
        assertTrue(
            "a restored blocked conversation must stay blocked",
            Regex("""put\("blocked", if \(blocked\) 1 else 0\)""").containsMatchIn(repo)
        )
        assertTrue(
            "and keep the moment it was blocked, for retention",
            Regex("""put\("blocked_at", if \(blocked\) blockedAt else 0L\)""").containsMatchIn(repo)
        )
        assertTrue(
            "the columns are optional, because blocking postdates soft delete",
            repo.contains("LegacyBackupSchema.conversationsQuery(conversationColumns)")
        )
        assertTrue(
            "a restored blocked sender has to reach the blocklist screen too",
            Regex("""for \(\(address, at\) in restoredBlocks\)""").containsMatchIn(repo)
        )
    }
}
