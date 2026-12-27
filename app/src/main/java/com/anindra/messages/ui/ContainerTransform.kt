package com.anindra.messages.ui

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.with
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.anindra.messages.ui.theme.Motion
import com.anindra.messages.ui.theme.motionTween

/**
 * The move Google Messages makes when a conversation opens, and the shorter
 * page push that settings use.
 *
 * A conversation is a container: the title bar and the composer are already in
 * place on the first frame, the message sheet unrolls its corners and rises
 * between them, and the bubbles appear inside it one stagger step at a time.
 * The inbox underneath stays readable instead of being cut off in one frame.
 *
 * The numbers live here, outside the composables, so they can be checked
 * without rendering anything.
 */
internal object ContainerTransform {

    /** Fraction of the push the fade takes. The remainder is the rows
     *  finishing their travel over a screen that is already solid. */
    const val FADE_SHARE = 0.7f

    /** Where the first row starts moving, as a fraction of the push. */
    const val ROWS_START = 0.35f

    /** Extra delay for each row after the first, as a fraction of the push. */
    const val ROW_STEP = 0.035f

    /** Rows past this index all travel together, so a long list still lands as
     *  one instead of taking a second to fill. */
    const val ROW_LIMIT = 4

    /** Milliseconds the whole push takes. */
    fun durationMs(reduceMotion: Boolean): Int =
        if (reduceMotion) 0 else Motion.DURATION_MEDIUM2

    /** How far a row still has to travel at [progress], in dp. Rows rise into
     *  place while a conversation opens and sink away while it closes. */
    fun rowOffsetDp(index: Int, progress: Float, open: Boolean): Float {
        val steps = index.coerceIn(0, ROW_LIMIT)
        val start = (ROWS_START + steps * ROW_STEP).coerceAtMost(0.9f)
        val local = ((progress - start) / (1f - start)).coerceIn(0f, 1f)
        val remaining = if (open) 1f - local else local
        return Motion.TRANSFORM_RISE.value * remaining
    }

    /** Where a conversation list row sits while a container covers the inbox.
     *  The row the chat opened on is fixed; the rows after it start a little
     *  lower and close the gap, so the chat appears to be spreading out over
     *  the list instead of the list vanishing at once. */
    fun listRowOffsetDp(index: Int, progress: Float, openedFrom: Int): Float {
        if (index <= openedFrom) return 0f
        val steps = (index - openedFrom).coerceAtMost(ROW_LIMIT)
        val start = (ROWS_START + steps * ROW_STEP).coerceAtMost(0.9f)
        val local = ((progress - start) / (1f - start)).coerceIn(0f, 1f)
        return Motion.TRANSFORM_RISE.value * (1f - local)
    }

    /** The sheet's corner radius at [progress]: [from] until it opens, square
     *  once it is open, and back again as it closes. */
    fun radius(progress: Float, from: Dp, open: Boolean): Dp {
        val p = progress.coerceIn(0f, 1f)
        return if (open) lerp(from, 0.dp, p) else lerp(0.dp, from, p)
    }

    /** How far the incoming page travels, as a fraction of the width. Google
     *  Messages does not carry a whole page across the screen for a settings
     *  screen; a short push reads as a stack rather than as a carousel. */
    const val PAGE_SLIDE_FRACTION = 0.045f

    /** How far the page underneath steps the other way while the new one
     *  arrives. */
    const val PAGE_UNDER_FRACTION = 0.02f

    /** How much of the page underneath is left showing when a conversation
     *  covers it. It stays legible rather than being hidden at once. */
    const val UNDER_PAGE_ALPHA = 0.6f

    /**
     * Physical pixel offset for a page's short push. slideIn/Out
     * Horizontally offsets are physical, so in RTL a forward push enters
     * from the left (the End side) instead of the right.
     */
    fun pageSlidePx(
        widthPx: Int,
        fraction: Float,
        forward: Boolean,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr
    ): Int {
        val sign = if (forward) 1 else -1
        val mirrored = if (layoutDirection == LayoutDirection.Rtl) -1 else 1
        return (widthPx * fraction * sign * mirrored).toInt()
    }

    /**
     * The enter and exit a route pair gets.
     *
     * A conversation is a container: it is solid from the first frame and the
     * sheet inside it does the moving, so neither screen is ever seen through
     * the other. Everything else is a page push, played short.
     *
     * Predictive-back note: an AnimatedContent transitionSpec is not
     * gesture-scrubbed. The system back gesture reaches the app's
     * BackHandlers, which pop instantly, so the push plays after the commit
     * instead of following the finger. Scrubbing needs the gesture progress
     * fed into the transition (predictiveBackStack / a progress source the
     * sheet offsets already read via LocalContainerProgress); until
     * MainActivity wires that, do not expect this spec to track a swipe.
     */
    fun routeTransition(
        reduceMotion: Boolean,
        containerIn: Boolean,
        containerOut: Boolean,
        forward: Boolean,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr
    ): ContentTransform {
        if (reduceMotion) return EnterTransition.None togetherWith ExitTransition.None
        val total = durationMs(false)
        val fade = motionTween<Float>(false, total, LinearEasing)
        // A conversation is solid from the first frame: it is the sheet and
        // its rows that travel. A screen-wide fade over the page below it let
        // that page be read through the chat's bubbles.
        val enter: EnterTransition = if (containerIn) {
            EnterTransition.None
        } else {
            // A page travels and the page under it steps back, but neither may
            // be seen through the other: the incoming page stays solid and the
            // outgoing one dims as it goes. Mixing the two alpha ramps across
            // each other is what drew one screen's rows over the other's.
            slideInHorizontally(motionTween(false, total, Motion.emphasizedDecelerate(false))) { w ->
                pageSlidePx(w, PAGE_SLIDE_FRACTION, forward, layoutDirection)
            }
        }
        val exit: ExitTransition = if (containerOut) {
            ExitTransition.None
        } else {
            slideOutHorizontally(motionTween(false, total, Motion.emphasizedAccelerate(false))) { w ->
                pageSlidePx(w, PAGE_UNDER_FRACTION, !forward, layoutDirection)
            } + fadeOut(fade, targetAlpha = if (containerIn) UNDER_PAGE_ALPHA else 0f)
        }
        return enter togetherWith exit
    }
}

/**
 * 0..1 through a container push. Content inside a container reads this so it
 * travels with the container instead of animating on its own schedule. A
 * screen with no container around it reports 1, which draws it exactly as it
 * would look with no animation at all.
 */
internal val LocalContainerProgress = compositionLocalOf { 1f }

/** The row an opening chat spreads out from, and the row index each list row
 *  should ask for. -1 means no container is open and the list stands still. */
internal data class ListRowSpread(val openedFrom: Int, val reduceMotion: Boolean)

internal val LocalListRowSpread = compositionLocalOf { ListRowSpread(-1, true) }

/** Moves one list row by its share of the spread. The row the chat opened on
 *  stays put, the rows after it close their gaps, and rows that land back on
 *  the identity do not pay for a layout node. */
@Composable
internal fun Modifier.spreadRow(index: Int): Modifier {
    val spread = LocalListRowSpread.current
    if (spread.reduceMotion || spread.openedFrom < 0 || index <= spread.openedFrom) return this
    val progress = LocalContainerProgress.current
    val density = LocalDensity.current
    val shift = with(density) {
        ContainerTransform.listRowOffsetDp(index, progress, spread.openedFrom).dp.roundToPx()
    }
    if (shift == 0) return this
    return this.layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height) {
            placeable.placeRelative(0, shift)
        }
    }
}

/**
 * Lifts the chat's message sheet into place as the conversation opens, and lets
 * it sink away as the conversation closes. The bar and the composer sit outside
 * this, so they stay in their own places while the sheet moves between them.
 *
 * With no transition around the screen the progress is 1 and this is the
 * identity modifier, which is what a first composition gets and what a
 * preview gets.
 */
@Composable
internal fun Modifier.containerRise(): Modifier {
    val progress = LocalContainerProgress.current
    val density = LocalDensity.current
    return this
        .then(
            Modifier.layout { measurable, constraints ->
                val rise = with(density) {
                    ContainerTransform.rowOffsetDp(0, progress, true).dp.roundToPx()
                }
                // The bar sits above this sheet and must not be travelled
                // over, so the sheet is measured shorter by exactly the
                // distance it still has to rise and never draws under it.
                val height = (constraints.maxHeight - rise).coerceAtLeast(0)
                val placeable = measurable.measure(
                    androidx.compose.ui.unit.Constraints(
                        minWidth = constraints.minWidth,
                        maxWidth = constraints.maxWidth,
                        minHeight = 0,
                        maxHeight = height
                    )
                )
                layout(placeable.width, placeable.height) {
                    placeable.placeRelative(0, rise)
                }
            }
        )
}

/** The sheet's corner radius right now: the card's radius until the push
 *  lands, square afterwards. Under reduce-motion it is always square, because
 *  there is no push. */
@Composable
internal fun containerRadius(reduceMotion: Boolean): Dp =
    if (reduceMotion) 0.dp
    else ContainerTransform.radius(LocalContainerProgress.current, Motion.SHEET_RADIUS, true)
