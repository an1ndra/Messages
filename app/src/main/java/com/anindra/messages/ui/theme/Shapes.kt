package com.anindra.messages.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * Shape radii measured from the surfaces already in the app, named once:
 * the bubble corner/tail/join are MessageGrouping's 18/4/8dp, and the
 * sheet is Motion's 28dp conversation card. Screens that still spell
 * RoundedCornerShape(16.dp) etc. should move onto these (see the Lane 2
 * integrator notes); the values are pinned first so that move is a rename,
 * not a restyle.
 */
object ShapeTokens {
    val bubbleCorner = 18.dp
    val bubbleTail = 4.dp
    val bubbleJoined = 8.dp
    val sheet = Motion.SHEET_RADIUS
}

/**
 * The shape scheme MessagesTheme publishes. extraSmall/small are the
 * bubble tail/join, large is the bubble's main corner, and extraLarge is
 * the message sheet — the same numbers the hand-rolled shapes already
 * used, so publishing them changes component shapes only where a
 * component was falling back to a default that never matched a bubble.
 */
val MessagesShapes = Shapes(
    extraSmall = RoundedCornerShape(ShapeTokens.bubbleTail),
    small = RoundedCornerShape(ShapeTokens.bubbleJoined),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(ShapeTokens.bubbleCorner),
    extraLarge = RoundedCornerShape(ShapeTokens.sheet)
)
