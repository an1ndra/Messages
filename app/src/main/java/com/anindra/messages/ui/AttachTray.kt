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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.anindra.messages.ui.theme.LocalReduceMotion
import com.anindra.messages.ui.theme.inputPill
import com.anindra.messages.ui.theme.motionSpring

/** One action the tray offers. */
internal data class AttachAction(
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit
)

/**
 * A 3x2 grid of rounded tiles, each with its icon above its label, in a panel
 * that takes the keyboard's place. Six actions fill the grid exactly — no
 * oversized camera column and no tile left alone on a final row.
 */
internal data class AttachTraySizes(
    val tile: Dp,
    val tileHeight: Dp,
    val gap: Dp,
    val pagePad: Dp,
    val verticalPad: Dp,
    val rowHeight: Dp,
    val height: Dp
)

internal object AttachTrayMetrics {

    const val COLUMNS = 3
    const val GAP_DP = 8f
    const val PAGE_PAD_DP = 16f
    const val VERTICAL_PAD_DP = 12f
    const val ROWS = 2

    /** A tile is a little wider than it is tall, keeping the tray short. */
    const val TILE_ASPECT = 0.9f
    const val ICON_LIFT = 0.07f
    const val LABEL_INSET_FRACTION = 0.08f
    // Material 3: a 24dp icon in a large (16dp) cornered card.
    const val ICON_DP = 24f
    const val CORNER_DP = 16f

    /** Tiles stop growing past this, so a tablet keyboard is not a wall of cards. */
    const val MAX_TILE_ASPECT = 1.35f

    fun sizes(
        contentWidthDp: Float,
        targetHeightDp: Float? = null,
        rows: Int = ROWS
    ): AttachTraySizes {
        val column = (contentWidthDp - GAP_DP * (COLUMNS - 1)) / COLUMNS
        val tile = column.coerceAtLeast(1f)
        var tileHeight = tile * TILE_ASPECT
        val natural = VERTICAL_PAD_DP * 2 + tileHeight * rows + GAP_DP * (rows - 1)
        // The tray replaces the keyboard, so a taller slot grows the tiles to
        // fill it. The cap keeps a tablet keyboard from turning them into
        // portraits; the panel still fills the slot below them.
        val target = targetHeightDp ?: natural
        if (target > natural) {
            val roomForRow = (target - VERTICAL_PAD_DP * 2 - GAP_DP * (rows - 1)) / rows
            tileHeight = roomForRow.coerceAtMost(tile * MAX_TILE_ASPECT)
        }
        return AttachTraySizes(
            tile = tile.dp,
            tileHeight = tileHeight.dp,
            gap = GAP_DP.dp,
            pagePad = PAGE_PAD_DP.dp,
            verticalPad = VERTICAL_PAD_DP.dp,
            rowHeight = tileHeight.dp,
            height = target.coerceAtLeast(
                VERTICAL_PAD_DP * 2 + tileHeight * rows + GAP_DP * (rows - 1)
            ).dp
        )
    }
}

/** A grid of tiles in the chat's own column, with the conversation still on screen above. */
@Composable
internal fun AttachTray(
    onCamera: () -> Unit,
    cameraLabel: String,
    cameraIcon: ImageVector,
    actions: List<AttachAction>,
    modifier: Modifier = Modifier,
    keyboardHeight: Dp? = null
) {
    val colors = MaterialTheme.colorScheme
    val tiles = listOf(AttachAction(cameraLabel, cameraIcon, onCamera)) + actions
    Column(
        modifier
            .fillMaxWidth()
            // The page's own colour: a container role made the tray a visible
            // band under the chat in the dark scheme.
            .background(colors.inputPill)
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = AttachTrayMetrics.PAGE_PAD_DP.dp)
        ) {
            val sizes = AttachTrayMetrics.sizes(
                maxWidth.value,
                keyboardHeight?.value,
                rows = (tiles.size + AttachTrayMetrics.COLUMNS - 1) / AttachTrayMetrics.COLUMNS
            )
            Column(Modifier.height(sizes.height)) {
                tiles.chunked(AttachTrayMetrics.COLUMNS)
                    .forEachIndexed { rowIndex, row ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(sizes.gap)
                        ) {
                            row.forEach { action ->
                                AttachTile(
                                    label = action.label,
                                    icon = action.icon,
                                    width = sizes.tile,
                                    height = sizes.tileHeight,
                                    onClick = action.onClick
                                )
                            }
                        }
                        if (rowIndex < tiles.size / AttachTrayMetrics.COLUMNS - 1) {
                            Spacer(Modifier.height(sizes.gap))
                        }
                    }
            }
        }
    }
}

/** One tile: a rounded surface with its icon above its label. */
@Composable
internal fun AttachTile(
    label: String,
    icon: ImageVector,
    width: Dp,
    height: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val reduceMotion = LocalReduceMotion.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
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
        shape = RoundedCornerShape(AttachTrayMetrics.CORNER_DP.dp),
        color = colors.inputPill,
        contentColor = colors.onSurface,
        interactionSource = interaction
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                icon,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier
                    .size(AttachTrayMetrics.ICON_DP.dp)
                    .offset(y = -(height * AttachTrayMetrics.ICON_LIFT))
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSurfaceVariant,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = width * AttachTrayMetrics.LABEL_INSET_FRACTION)
            )
        }
    }
}
