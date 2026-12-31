package com.anindra.messages.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Issue #737: folding duplicate threads kept the messages but discarded the
 * absorbed thread's unread count, so the merged chat lost its badge.
 */
class MergeUnreadCountTest {

    private val repository: String by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java/com/anindra/messages/data/Repository.kt") }
            .firstOrNull { it.isFile }
            ?.readText()
            ?: error("Repository.kt not found")
    }

    @Test
    fun duplicateThreadUnreadCountsAreAdded() {
        assertEquals(3, mergedUnreadCount(0, 3))
        assertEquals(5, mergedUnreadCount(2, 3))
        assertEquals(3, mergedUnreadCount(3, 0))
        assertEquals(0, mergedUnreadCount(0, 0))
    }

    @Test
    fun negativeCountsDoNotReduceTheSurvivingBadge() {
        assertEquals(3, mergedUnreadCount(-2, 3))
        assertEquals(0, mergedUnreadCount(-1, -1))
    }

    @Test
    fun theMergeLoopWritesTheCombinedUnreadCount() {
        val body = repository.substringAfter("private fun mergeSplitConversations()")
            .substringBefore("private fun migrateParticipants")
        assertTrue(
            "the absorbed thread's unread_count must be read",
            body.contains("SELECT draft, archived, unread_count FROM conversations WHERE id=?")
        )
        assertTrue(
            "the primary must be updated with the combined unread count",
            body.contains("UPDATE conversations SET draft=?, archived=?, unread_count=? WHERE id=?") &&
                body.contains("mergedUnreadCount(pUnread, sUnread)")
        )
    }
}
