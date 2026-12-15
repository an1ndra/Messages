package com.anindra.messages.ui

/**
 * Whether the chat may chase the newest row again.
 *
 * Tapping a bubble reveals its time and SIM, which changes that row's height.
 * The follow effect reads "the newest row is not fully on screen" as "the user
 * scrolled up", so a reveal made it snap the list to the end in the same frame —
 * on a long chat that is a jump through rows that have not been laid out yet,
 * and the screen reads as blank until the layout catches up.
 *
 * A reveal is not the user leaving the bottom, so the follow waits it out.
 */
object ChatScrollFollow {

    /** How long a reveal keeps the follow effect quiet. */
    const val REVEAL_QUIET_MS = 700L

    fun mayFollowBottom(now: Long, lastRevealAt: Long): Boolean =
        lastRevealAt <= 0L || now - lastRevealAt >= REVEAL_QUIET_MS
}
