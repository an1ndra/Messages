package com.anindra.messages.ui

import androidx.compose.ui.unit.LayoutDirection

/** Pure math + gating for the chat bubble entrance animation, kept out of the
 *  composable so it can be unit tested. */
object BubbleEntrance {
    const val DURATION_MS = 260
    const val INITIAL_SCALE = 0.86f
    const val SLIDE_DP = 22f

    /** A bubble animates only when it arrives after the screen's baseline and
     *  has not already played its entrance (LazyColumn disposes off-screen rows
     *  and would otherwise replay on every scroll-back). Accessibility mode's
     *  reduce-motion option suppresses it entirely. */
    fun shouldAnimate(
        messageId: Long,
        baselineId: Long,
        alreadyAnimated: Boolean,
        reduceMotion: Boolean = false
    ): Boolean = !reduceMotion && baselineId > 0 && messageId > baselineId && !alreadyAnimated

    /**
     * Physical slide sign. In LTR outgoing bubbles arrive from the right
     * and incoming from the left; bubbles align by logical Start/End, so
     * in RTL "mine" sits on the physical left and the signs mirror.
     * graphicsLayer translationX is physical, never mirrored for us.
     */
    fun direction(
        isMe: Boolean,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr
    ): Float {
        val ltr = if (isMe) 1f else -1f
        return if (layoutDirection == LayoutDirection.Rtl) -ltr else ltr
    }

    fun translationX(
        progress: Float,
        isMe: Boolean,
        slidePx: Float,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr
    ): Float =
        direction(isMe, layoutDirection) * slidePx * (1f - progress)

    /** Physical transform-origin x for the scale: the bubble's outer
     *  (screen-edge) side, mirrored with the layout direction. */
    fun pivotFractionX(
        isMe: Boolean,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr
    ): Float {
        val ltr = if (isMe) 1f else 0f
        return if (layoutDirection == LayoutDirection.Rtl) 1f - ltr else ltr
    }

    fun scale(progress: Float): Float =
        INITIAL_SCALE + (1f - INITIAL_SCALE) * progress.coerceIn(0f, 1f)

    fun alpha(progress: Float): Float = progress.coerceIn(0f, 1f)
}
