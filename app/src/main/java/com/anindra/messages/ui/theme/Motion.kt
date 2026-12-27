package com.anindra.messages.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.DurationBasedAnimationSpec
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp

/** Material 3 motion tokens. */
object Motion {
    const val DURATION_SHORT2 = 100
    const val DURATION_SHORT4 = 200
    const val DURATION_MEDIUM1 = 250
    const val DURATION_MEDIUM2 = 300
    const val DURATION_LONG1 = 450
    const val SHIMMER_DURATION_MS = 1100

    val EMPHASIZED_POINTS = floatArrayOf(0.2f, 0f, 0f, 1f)
    val EMPHASIZED_DECELERATE_POINTS = floatArrayOf(0.05f, 0.7f, 0.1f, 1f)
    val EMPHASIZED_ACCELERATE_POINTS = floatArrayOf(0.3f, 0f, 0.8f, 0.15f)
    val STANDARD_POINTS = floatArrayOf(0.2f, 0f, 0f, 1f)

    const val SPATIAL_STIFFNESS_MEDIUM = Spring.StiffnessMediumLow
    const val SPATIAL_DAMPING_NO_BOUNCY = Spring.DampingRatioNoBouncy
    const val EFFECTIVE_STIFFNESS_MEDIUM = Spring.StiffnessMediumLow

    fun durationMs(reduceMotion: Boolean, token: Int): Int =
        if (reduceMotion) 0 else token

    fun easing(reduceMotion: Boolean, points: FloatArray): Easing =
        if (reduceMotion) LinearEasing else CubicBezierEasing(
            points[0], points[1], points[2], points[3]
        )

    fun animates(reduceMotion: Boolean): Boolean = !reduceMotion

    /** Tween whose alpha the transition clocks on. Exposed by the transition
     *  state so a screen can sequence its own parts behind the container. */
    const val TRANSITION_FADE = "fade"

    /** Tween that carries the container's move: the offset {@code slide} and
     *  the shape {@code corners}. */
    const val TRANSITION_MOVE = "move"

    /** The radius the open conversation's message sheet starts from. It is the
     *  radius the inbox card sits at, so the sheet appears to unroll out of the
     *  card instead of arriving from somewhere else. */
    val SHEET_RADIUS = 28.dp

    /** How far the chat's message list travels up before it settles. */
    val TRANSFORM_RISE = 24.dp

    /** Gap between consecutive rows of a list arriving under a container. */
    const val TRANSFORM_STAGGER_MS = 40

    /** Rows after which the stagger stops adding up, so a long list does not
     *  take a second to appear. */
    const val TRANSFORM_STAGGER_LIMIT = 6

    fun emphasized(reduceMotion: Boolean = false): Easing =
        easing(reduceMotion, EMPHASIZED_POINTS)

    fun emphasizedDecelerate(reduceMotion: Boolean = false): Easing =
        easing(reduceMotion, EMPHASIZED_DECELERATE_POINTS)

    fun emphasizedAccelerate(reduceMotion: Boolean = false): Easing =
        easing(reduceMotion, EMPHASIZED_ACCELERATE_POINTS)
}

fun motionDurationMs(reduceMotion: Boolean, token: Int): Int =
    Motion.durationMs(reduceMotion, token)

/** These collapse to an instant [snap] under reduce-motion, so callers never
 *  have to branch on the accessibility option themselves. */
fun <T> motionTween(
    reduceMotion: Boolean,
    durationMs: Int = Motion.DURATION_MEDIUM2,
    easing: Easing = Motion.emphasized(reduceMotion)
): DurationBasedAnimationSpec<T> =
    if (reduceMotion) snap() else tween(durationMs, easing = easing)

fun <T> motionSpring(
    reduceMotion: Boolean,
    dampingRatio: Float = Motion.SPATIAL_DAMPING_NO_BOUNCY,
    stiffness: Float = Motion.SPATIAL_STIFFNESS_MEDIUM
): FiniteAnimationSpec<T> =
    if (reduceMotion) snap() else spring(dampingRatio = dampingRatio, stiffness = stiffness)

/** The one list-item placement/fade animation every screen uses, so lists
 *  cannot drift onto bare animateItem defaults that ignore Reduce motion. */
fun Modifier.animateListItem(
    scope: LazyItemScope,
    reduceMotion: Boolean,
    fadeInSpec: FiniteAnimationSpec<Float>? = motionTween(reduceMotion, Motion.DURATION_SHORT4),
    placementSpec: FiniteAnimationSpec<IntOffset>? = motionSpring(reduceMotion),
    fadeOutSpec: FiniteAnimationSpec<Float>? = motionTween(reduceMotion, Motion.DURATION_SHORT4)
): Modifier = with(scope) {
    this@animateListItem.animateItem(
        fadeInSpec = fadeInSpec,
        placementSpec = placementSpec,
        fadeOutSpec = fadeOutSpec
    )
}
