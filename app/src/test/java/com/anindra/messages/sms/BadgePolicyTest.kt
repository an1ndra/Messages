package com.anindra.messages.sms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BadgePolicyTest {
    @Test
    fun aNotificationCarriesItsOwnUnreadCount() {
        // #345: launchers sum these across the app's live notifications, so the
        // icon badge is the unread *message* total - the number the inbox shows.
        // A flat 1 counted unread conversations instead.
        assertEquals(1, BadgePolicy.PER_NOTIFICATION)
        assertEquals(5, BadgePolicy.badgeCount(5))
        assertEquals(1, BadgePolicy.badgeCount(1))
    }

    @Test
    fun neverPublishesANonPositiveCount() {
        // 0 is read by launchers as "no badge", so it is never published.
        assertEquals(1, BadgePolicy.badgeCount(0))
        assertEquals(1, BadgePolicy.badgeCount(-3))
    }

    @Test
    fun dismissesTheMessageAndFailureNotificationOfOneConversation() {
        // Same id twice: untagged for the message, and under the "failed" tag
        // that showSendFailed posts with.
        assertEquals(31 to 31, BadgePolicy.idsToDismiss(31L, null))
    }

    @Test
    fun fallsBackToTheAddressHashWhenThereIsNoConversationRow() {
        assertEquals(1234 to 1234, BadgePolicy.idsToDismiss(null, 1234))
    }

    @Test
    fun dismissesNothingWithoutAnyIdentifier() {
        assertNull(BadgePolicy.idsToDismiss(null, null))
    }

    @Test
    fun blockingCancelsEveryConversationIdAndTheHashFallback() {
        // #345: the sender may own several conversation rows (both spellings of
        // the address), and a notification may predate its conversation row, so
        // the hash id the show() path fell back to is cancelled alongside.
        assertTrue(
            BadgePolicy.idsToDismissOnBlock(listOf(31L, 64L), "+15557770001")
                .containsAll(listOf(31, 64, "+15557770001".hashCode()))
        )
    }

    @Test
    fun blockingDiscardsDuplicateNotificationIds() {
        // Two conversation rows can round-trip to one notification id (Long ->
        // Int truncation), which would cancel the same live notification twice.
        assertEquals(
            listOf(1),
            BadgePolicy.idsToDismissOnBlock(listOf(1L, (1L shl 32) + 1L), null)
        )
    }

    @Test
    fun blockingWithNoConversationsStillCancelsTheHashId() {
        assertEquals(
            listOf("+15557770001".hashCode()),
            BadgePolicy.idsToDismissOnBlock(emptyList(), "+15557770001")
        )
    }

    @Test
    fun blockingCancelsNothingWithoutAnythingToCancel() {
        assertTrue(BadgePolicy.idsToDismissOnBlock(emptyList(), null).isEmpty())
    }

    @Test
    fun everyUnreadConversationWithoutACardIsReposted() {
        // The launcher badge only counts live notifications, so a thread with
        // unread messages and no card (a restore, a shade the OS emptied) has
        // to be posted on the app-start pass even though it is not new.
        assertTrue(
            BadgePolicy.shouldRepost(
                unread = 3, liveNotification = false, clearedUpTo = 0,
                newest = 1_000, onlyMissing = true
            )
        )
        assertTrue(
            BadgePolicy.shouldRepost(
                unread = 3, liveNotification = false, clearedUpTo = 0,
                newest = 1_000, onlyMissing = false
            )
        )
    }

    @Test
    fun aLiveCardIsNotRePostedOnTheAppStartPass() {
        assertTrue(
            !BadgePolicy.shouldRepost(
                unread = 3, liveNotification = true, clearedUpTo = 0,
                newest = 1_000, onlyMissing = true
            )
        )
        // The boot/update pass posts everything: the shade is empty there.
        assertTrue(
            BadgePolicy.shouldRepost(
                unread = 3, liveNotification = true, clearedUpTo = 0,
                newest = 1_000, onlyMissing = false
            )
        )
    }

    @Test
    fun aDismissedCardStaysDismissed() {
        // The dismissed-at stamp is the newest message the user had seen; the
        // same thread stays gone on every later pass, whatever the mode.
        assertTrue(
            !BadgePolicy.shouldRepost(
                unread = 3, liveNotification = false, clearedUpTo = 1_000,
                newest = 1_000, onlyMissing = false
            )
        )
        // A message newer than the stamp earns a fresh card.
        assertTrue(
            BadgePolicy.shouldRepost(
                unread = 3, liveNotification = false, clearedUpTo = 1_000,
                newest = 1_001, onlyMissing = true
            )
        )
    }

    @Test
    fun aReadConversationIsNeverPosted() {
        assertTrue(
            !BadgePolicy.shouldRepost(
                unread = 0, liveNotification = false, clearedUpTo = 0,
                newest = 1_000, onlyMissing = false
            )
        )
    }
}
