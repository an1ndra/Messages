package com.anindra.messages.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tapping a bubble reveals its time and SIM by growing that row. The chat's
 * follow-the-bottom effect read the growth as "the newest row went off screen"
 * and snapped the list to the end, which on a long chat is a jump through rows
 * that have not been laid out yet — the blank screen the report describes.
 */
class ChatScrollFollowTest {

    @Test
    fun aChatThatNeverRevealedFollowsTheBottom() {
        assertTrue(ChatScrollFollow.mayFollowBottom(now = 1_000L, lastRevealAt = 0L))
    }

    @Test
    fun theFollowIsHeldBackWhileTheRevealSettles() {
        val revealedAt = 1_000L
        assertFalse(
            "a reveal must not be read as the user scrolling up",
            ChatScrollFollow.mayFollowBottom(now = revealedAt + 1L, lastRevealAt = revealedAt)
        )
        assertFalse(
            ChatScrollFollow.mayFollowBottom(
                now = revealedAt + ChatScrollFollow.REVEAL_QUIET_MS - 1L,
                lastRevealAt = revealedAt
            )
        )
    }

    @Test
    fun theFollowReturnsOnceTheWindowHasPassed() {
        val revealedAt = 1_000L
        assertTrue(
            ChatScrollFollow.mayFollowBottom(
                now = revealedAt + ChatScrollFollow.REVEAL_QUIET_MS,
                lastRevealAt = revealedAt
            )
        )
    }

    @Test
    fun aNewMessageAfterARevealStillReachesTheBottom() {
        // The window is short on purpose: a message arriving a second later has
        // to scroll into view as it always did.
        val revealedAt = 1_000L
        assertTrue(
            ChatScrollFollow.mayFollowBottom(now = revealedAt + 2_000L, lastRevealAt = revealedAt)
        )
    }

    @Test
    fun aJumpedSearchHitHoldsTheBottomFollow() {
        assertFalse(
            "a chat opened or jumped to a search hit must not snap back to the newest row",
            ChatScrollFollow.shouldFollowBottom(
                focusedSearchId = null,
                jumpedSearchId = 42L,
                userDragged = false,
                mayFollowReveal = true
            )
        )
    }

    @Test
    fun aFocusedHomeSearchHitHoldsTheBottomFollow() {
        assertFalse(
            ChatScrollFollow.shouldFollowBottom(
                focusedSearchId = 42L,
                jumpedSearchId = null,
                userDragged = false,
                mayFollowReveal = true
            )
        )
    }

    @Test
    fun theBottomFollowResumesWithoutASearchPin() {
        assertTrue(
            ChatScrollFollow.shouldFollowBottom(
                focusedSearchId = null,
                jumpedSearchId = null,
                userDragged = false,
                mayFollowReveal = true
            )
        )
    }

    @Test
    fun aUserDragStillHoldsTheBottomFollow() {
        assertFalse(
            ChatScrollFollow.shouldFollowBottom(
                focusedSearchId = null,
                jumpedSearchId = null,
                userDragged = true,
                mayFollowReveal = true
            )
        )
    }

    @Test
    fun aRevealWindowStillHoldsTheBottomFollow() {
        assertFalse(
            ChatScrollFollow.shouldFollowBottom(
                focusedSearchId = null,
                jumpedSearchId = null,
                userDragged = false,
                mayFollowReveal = false
            )
        )
    }
}
