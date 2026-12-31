package com.anindra.messages.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Issue #739: duplicate threads merged into the older row, dropping a muted
 * thread's Android notification channel. A muted duplicate must survive;
 * otherwise the older/default primary keeps its profile.
 */
class MergeNotificationProfileTest {

    private val repo: String by lazy { source("data/Repository.kt") }
    private val smsSupport: String by lazy { source("sms/SmsSupport.kt") }

    private fun source(path: String): String =
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java/com/anindra/messages/$path") }
            .firstOrNull { it.isFile }
            ?.readText()
            ?: error("$path not found")

    @Test
    fun aMutedDuplicateSurvivesInsteadOfTheOlderRow() {
        assertEquals(2L, preferredMergeSurvivor(listOf(1L, 2L), setOf(2L)))
        assertEquals(3L, preferredMergeSurvivor(listOf(1L, 2L, 3L), setOf(3L)))
    }

    @Test
    fun multipleMutedDuplicatesKeepTheOlderMutedRow() {
        assertEquals(1L, preferredMergeSurvivor(listOf(1L, 2L, 3L), setOf(1L, 3L)))
    }

    @Test
    fun withoutAMuteTheOlderOrCanonicalPrimaryStays() {
        assertEquals(1L, preferredMergeSurvivor(listOf(2L, 1L), emptySet()))
        assertEquals(2L, preferredMergeSurvivor(listOf(1L, 2L), emptySet(), 2L))
        assertEquals(2L, preferredMergeSurvivor(listOf(1L, 2L), setOf(3L), 2L))
    }

    @Test
    fun theMergeReadsChannelMuteStateAndPrefersTheMutedSurvivor() {
        assertTrue(
            "the helper must check whether the chat's own channel is off",
            smsSupport.contains("fun conversationChannelMuted(context: Context, conversationId: Long)") &&
                smsSupport.contains("?.importance == NotificationManager.IMPORTANCE_NONE")
        )
        val body = repo.substringAfter("private fun mergeSplitConversations()")
            .substringBefore("private fun migrateParticipants")
        assertTrue(
            "the merge must collect muted conversation channels",
            body.contains("NotificationHelper.conversationChannelMuted(context, it)")
        )
        assertTrue(
            "the merge must choose the muted duplicate as survivor",
            body.contains("preferredMergeSurvivor(ids, mutedIds)")
        )
    }
}
