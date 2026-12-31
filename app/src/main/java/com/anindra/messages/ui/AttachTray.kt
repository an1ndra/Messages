package com.anindra.messages.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.anindra.messages.ui.theme.LocalReduceMotion
import com.anindra.messages.ui.theme.motionSpring

/** One action the tray offers, beside the camera item. */
internal data class AttachAction(
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit
)

/**
 * A 3x2 grid of tonal icon badges with labels underneath, in a panel that takes
 * the keyboard's place. Camera, Gallery, Video, Audio, Location and Contact
 * fill the six slots exactly.
 */
internal data class AttachTraySizes(
    val item: Dp,
    val itemHeight: Dp,
    val badge: Dp,
    val badgeRadius: Dp,
    val icon: Dp,
    val columnGap: Dp,
    val rowGap: Dp,
    val pagePad: Dp,
    val verticalPad: Dp,
    val rowHeight: Dp,
    val height: Dp
)

internal object AttachTrayMetrics {

    const val COLUMNS = 3
    const val ROWS = 2
    const val COLUMN_GAP_DP = 12f
    const val ROW_GAP_DP = 16f
    const val PAGE_PAD_DP = 16f
    const val VERTICAL_PAD_DP = 8f
    const val BADGE_DP = 56f
    const val BADGE_RADIUS_DP = 18f
    const val ICON_DP = 26f
    const val LABEL_GAP_DP = 8f
    const val LABEL_HEIGHT_DP = 20f
    const val ITEM_HEIGHT_DP = BADGE_DP + LABEL_GAP_DP + LABEL_HEIGHT_DP
    const val MAX_BADGE_SCALE = 1.2f
    const val MAX_BADGE_SCALE_PCT = 20

    fun sizes(
        contentWidthDp: Float,
        targetHeightDp: Float? = null,
        rows: Int = ROWS
    ): AttachTraySizes {
        val rowCount = rows.coerceAtLeast(1)
        val column = ((contentWidthDp - COLUMN_GAP_DP * (COLUMNS - 1)) / COLUMNS)
            .coerceAtLeast(1f)
        val natural = VERTICAL_PAD_DP * 2 +
            ITEM_HEIGHT_DP * rowCount + ROW_GAP_DP * (rowCount - 1)
        val height = maxOf(targetHeightDp ?: natural, natural)
        val scale = if (height > natural) {
            (height / natural).coerceIn(1f, MAX_BADGE_SCALE)
        } else {
            1f
        }
        val badgeTarget = BADGE_DP * scale
        val iconTarget = ICON_DP * scale
        val badge = minOf(badgeTarget, column)
        val icon = (iconTarget * (badge / badgeTarget)).coerceAtLeast(1f)
        val badgeRadius = BADGE_RADIUS_DP * (badge / BADGE_DP)
        val itemHeight = LABEL_GAP_DP + LABEL_HEIGHT_DP + badge
        return AttachTraySizes(
            item = column.dp,
            itemHeight = itemHeight.dp,
            badge = badge.dp,
            badgeRadius = badgeRadius.dp,
            icon = icon.dp,
            columnGap = COLUMN_GAP_DP.dp,
            rowGap = ROW_GAP_DP.dp,
            pagePad = PAGE_PAD_DP.dp,
            verticalPad = VERTICAL_PAD_DP.dp,
            rowHeight = itemHeight.dp,
            height = height.dp
        )
    }
}

/**
 * The attachment tray that takes the keyboard's place.
 *
 * It is not a sheet: it sits at the bottom of the chat's own column, so the
 * conversation above it stays on screen and undimmed while it is open.
 */
@Composable
internal fun AttachTray(
    onCamera: () -> Unit,
    cameraLabel: String,
    cameraIcon: ImageVector,
    actions: List<AttachAction>,
    modifier: Modifier = Modifier,
    /** The height the keyboard last had, so the tray takes exactly its slot. */
    keyboardHeight: Dp? = null
) {
    val colors = MaterialTheme.colorScheme
    val tiles = listOf(AttachAction(cameraLabel, cameraIcon, onCamera)) + actions
    val rows = (tiles.size + AttachTrayMetrics.COLUMNS - 1) / AttachTrayMetrics.COLUMNS
    Column(
        modifier
            .fillMaxWidth()
            // The page's own colour, which is what the composer already sits
            // on: painting a container role here made the tray a visible band
            // under the chat in the dark scheme.
            .background(colors.background)
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = AttachTrayMetrics.PAGE_PAD_DP.dp)
        ) {
            val sizes = AttachTrayMetrics.sizes(
                maxWidth.value,
                keyboardHeight?.value,
                rows = rows
            )
            android.util.Log.d(
                "AttachTrayHeight",
                "content=${maxWidth.value} target=${keyboardHeight?.value} " +
                    "tray=${sizes.height.value} tile=${sizes.itemHeight.value} rows=$rows"
            )
            android.util.Log.d(
                "AttachTrayStyle",
                "badge=secondaryContainer icon=primary " +
                    "pagePad=${AttachTrayMetrics.PAGE_PAD_DP.toInt()} " +
                    "colGap=${AttachTrayMetrics.COLUMN_GAP_DP.toInt()} " +
                    "rowGap=${AttachTrayMetrics.ROW_GAP_DP.toInt()} " +
                    "badgeDp=${AttachTrayMetrics.BADGE_DP.toInt()} " +
                    "iconDp=${AttachTrayMetrics.ICON_DP.toInt()} " +
                    "maxScalePct=${AttachTrayMetrics.MAX_BADGE_SCALE_PCT}"
            )
            Column(
                Modifier.height(sizes.height),
                verticalArrangement = Arrangement.Center
            ) {
                tiles.chunked(AttachTrayMetrics.COLUMNS)
                    .forEachIndexed { rowIndex, row ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(sizes.columnGap)
                        ) {
                            row.forEachIndexed { column, action ->
                                val index =
                                    rowIndex * AttachTrayMetrics.COLUMNS + column
                                android.util.Log.d(
                                    "AttachTrayItem",
                                    "index=$index label=${action.label} " +
                                        "badge=secondaryContainer icon=primary"
                                )
                                AttachTile(
                                    label = action.label,
                                    icon = action.icon,
                                    width = sizes.item,
                                    height = sizes.itemHeight,
                                    badge = sizes.badge,
                                    badgeRadius = sizes.badgeRadius,
                                    iconSize = sizes.icon,
                                    onClick = action.onClick
                                )
                            }
                            // A final row with fewer tiles keeps their width
                            // rather than stretching them across the panel.
                            repeat(AttachTrayMetrics.COLUMNS - row.size) {
                                Spacer(Modifier.size(width = sizes.item, height = sizes.itemHeight))
                            }
                        }
                        if (rowIndex < rows - 1) {
                            Spacer(Modifier.height(sizes.rowGap))
                        }
                    }
            }
        }
    }
}

/** One attachment item: a tonal rounded-square icon badge over its label. */
@Composable
internal fun AttachTile(
    label: String,
    icon: ImageVector,
    width: Dp,
    height: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: Dp = AttachTrayMetrics.BADGE_DP.dp,
    badgeRadius: Dp = AttachTrayMetrics.BADGE_RADIUS_DP.dp,
    iconSize: Dp = AttachTrayMetrics.ICON_DP.dp
) {
    val colors = MaterialTheme.colorScheme
    val reduceMotion = LocalReduceMotion.current
    // A pressed item gives a little: the ripple alone is easy to miss at this
    // size, and this is what makes a tap feel answered.
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.95f else 1f,
        animationSpec = motionSpring(
            reduceMotion,
            stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
        ),
        label = "attachTilePress"
    )

    Surface(
        onClick = onClick,
        modifier = modifier
            .size(width = width, height = height)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        shape = RoundedCornerShape(20.dp),
        color = Color.Transparent,
        contentColor = colors.onSurface,
        interactionSource = interaction
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Top
        ) {
            Box(
                modifier = Modifier
                    .size(badge)
                    .clip(RoundedCornerShape(badgeRadius))
                    .background(colors.secondaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(iconSize)
                )
            }
            Spacer(Modifier.height(AttachTrayMetrics.LABEL_GAP_DP.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}
