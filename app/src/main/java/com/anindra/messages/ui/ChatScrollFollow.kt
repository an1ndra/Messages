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

    /**
     * Whether the list is parked on its newest row.
     *
     * [bottomEdge] is the bottom of the last laid-out row in viewport pixels and
     * [viewportEnd] is the bottom of the list's viewport minus its trailing
     * content padding. A row that sticks past the fold is not at the bottom,
     * even when its bottom equals the fold because the row is clipped.
     */
    fun isAtBottom(
        totalItems: Int,
        lastRowShown: Boolean,
        bottomEdge: Int,
        viewportEnd: Int
    ): Boolean = totalItems > 0 && lastRowShown && bottomEdge <= viewportEnd + 1

    /**
     * Whether a keyboard inset should pin the thread back to the bottom (#707).
     *
     * Only a thread the user was already viewing at the very bottom follows the
     * keyboard up; one scrolled into history stays where the user left it.
     */
    fun shouldPinToKeyboardBottom(atBottomBeforeIme: Boolean, imeHeightPx: Int): Boolean =
        atBottomBeforeIme && imeHeightPx > 0

    /**
     * Whether chat rows may run their placement animation.
     *
     * Opening the keyboard shrinks the list viewport and moves every row; a
     * placement animation starts them from their old offsets, which are now
     * clipped below the shortened viewport, so the chat looks blank or faded
     * for the spring's duration. Snap while the keyboard is up and while it
     * is settling after closing, keeping placement motion for actual message
     * arrivals.
     */
    fun shouldAnimateItemPlacement(imeOpen: Boolean, imeRecentlyOpen: Boolean): Boolean =
        !imeOpen && !imeRecentlyOpen

    /** How far the chat list settles into its keyboard-opened position. */
    const val KEYBOARD_SETTLE_DP = 16f

    /** Settle direction: opening starts below the final position, closing above. */
    fun keyboardSettleStartProgress(imeOpen: Boolean): Float = if (imeOpen) 1f else -1f

    /**
     * The row a newly opened chat must measure at, or null while data is not
     * ready. Requesting this before the first layout avoids painting row 0 (the
     * oldest history) for a frame or more before the post-layout scroll.
     */
    fun initialScrollTarget(
        rowCount: Int,
        focusedSearchId: Long?,
        focusedRowIndex: Int,
        jumpedRowIndex: Int,
        newestId: Long?
    ): Int? = when {
        rowCount <= 0 -> null
        focusedSearchId != null -> focusedRowIndex.takeIf { it >= 0 }
        jumpedRowIndex >= 0 -> jumpedRowIndex
        newestId != null -> rowCount - 1
        else -> null
    }

    /**
     * Whether the bottom-follow effect may move the list to the newest row.
     *
     * A search hit the chat has jumped to is a deliberate place to read, not
     * the user scrolling up: the follow must stay off until the jump pin is
     * cleared by a drag or by returning to the newest message.
     */
    fun shouldFollowBottom(
        focusedSearchId: Long?,
        jumpedSearchId: Long?,
        userDragged: Boolean,
        mayFollowReveal: Boolean
    ): Boolean = focusedSearchId == null && jumpedSearchId == null && !userDragged && mayFollowReveal
}
