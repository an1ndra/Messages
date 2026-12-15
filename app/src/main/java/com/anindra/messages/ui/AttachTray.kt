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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.anindra.messages.ui.theme.LocalReduceMotion
import com.anindra.messages.ui.theme.motionSpring

/**
 * The tint for the tile at [index].
 *
 * Only the scheme's two chromatic accents are used. The cycle used to include
 * `secondary`, which is the *muted* role — `#BFC6DC` in dark and AMOLED,
 * `#575E71` in light — so the third and sixth tiles (Video and Contact) came
 * out looking uncoloured beside the rest.
 */
internal fun attachAccent(index: Int, colors: androidx.compose.material3.ColorScheme) =
    if (index % 2 == 0) colors.primary else colors.tertiary

/** Which role [attachAccent] picked, for the tray's debug line and its tests. */
internal fun attachAccentName(index: Int): String = if (index % 2 == 0) "primary" else "tertiary"

/** One action the tray offers, beside the camera tile. */
internal data class AttachAction(
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit
)

/**
 * A 3x2 grid of rounded tiles, each with its icon above its label, in a panel
 * that takes the keyboard's place. Camera, Gallery, Video, Audio, Location and
 * Contact fill the six slots exactly.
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
    const val ROWS = 2
    const val GAP_DP = 8f
    const val PAGE_PAD_DP = 8f
    const val VERTICAL_PAD_DP = 8f

    /** A tile is slightly wider than it is tall, keeping the tray short. */
    const val TILE_ASPECT = 0.9f

    /** Tiles stop growing past this, so a tablet keyboard is not a wall of cards. */
    const val MAX_TILE_ASPECT = 1.35f

    /** Fraction of a tile's height the icon sits above its centre. */
    const val ICON_LIFT = 0.07f

    /** The label's distance from the tile's bottom edge, as a fraction of it. */
    const val LABEL_INSET_FRACTION = 0.08f

    /** Icon size and corner radius, as fractions of the tile they sit in. */
    const val ICON_FRACTION = 0.24f
    const val RADIUS_FRACTION = 0.107f

    fun sizes(
        contentWidthDp: Float,
        targetHeightDp: Float? = null,
        rows: Int = ROWS
    ): AttachTraySizes {
        val rowCount = rows.coerceAtLeast(1)
        val column = (contentWidthDp - GAP_DP * (COLUMNS - 1)) / COLUMNS
        val tile = column.coerceAtLeast(1f)
        var tileHeight = tile * TILE_ASPECT
        val natural = VERTICAL_PAD_DP * 2 +
            tileHeight * rowCount + GAP_DP * (rowCount - 1)
        // The tray replaces the keyboard, so a taller slot grows the tiles to
        // fill it. The cap keeps a tablet keyboard from turning them into
        // portraits; the panel still fills the slot below them.
        val target = targetHeightDp ?: natural
        if (target > natural) {
            val roomForRow =
                (target - VERTICAL_PAD_DP * 2 - GAP_DP * (rowCount - 1)) / rowCount
            tileHeight = roomForRow.coerceAtMost(tile * MAX_TILE_ASPECT)
        }
        return AttachTraySizes(
            tile = tile.dp,
            tileHeight = tileHeight.dp,
            gap = GAP_DP.dp,
            pagePad = PAGE_PAD_DP.dp,
            verticalPad = VERTICAL_PAD_DP.dp,
            rowHeight = tileHeight.dp,
            height = maxOf(
                target,
                VERTICAL_PAD_DP * 2 + tileHeight * rowCount + GAP_DP * (rowCount - 1)
            ).dp
        )
    }
}

/**
 * The attachment tray that takes the keyboard's place.
 *
 * It is not a sheet: it sits at the bottom of the chat's own column, so the
 * conversation above it stays on screen and undimmed while it is open. The
 * tiles carry the approved design's one accent each, cycled from the scheme.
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
                    "tray=${sizes.height.value} tile=${sizes.tileHeight.value} rows=$rows"
            )
            Column(Modifier.height(sizes.height)) {
                tiles.chunked(AttachTrayMetrics.COLUMNS)
                    .forEachIndexed { rowIndex, row ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(sizes.gap)
                        ) {
                            row.forEachIndexed { column, action ->
                                val index =
                                    rowIndex * AttachTrayMetrics.COLUMNS + column
                                android.util.Log.d(
                                    "AttachTrayTint",
                                    "index=$index label=${action.label}" +
                                        " accent=${attachAccentName(index)}"
                                )
                                AttachTile(
                                    label = action.label,
                                    icon = action.icon,
                                    width = sizes.tile,
                                    height = sizes.tileHeight,
                                    onClick = action.onClick,
                                    iconTint = attachAccent(index, colors)
                                )
                            }
                            // A final row with fewer tiles keeps their width
                            // rather than stretching them across the panel.
                            repeat(AttachTrayMetrics.COLUMNS - row.size) {
                                Spacer(Modifier.size(width = sizes.tile, height = sizes.tileHeight))
                            }
                        }
                        if (rowIndex < rows - 1) {
                            Spacer(Modifier.height(sizes.gap))
                        }
                    }
            }
        }
    }
}

/** One tile: a Material surface with its icon above the label. */
@Composable
internal fun AttachTile(
    label: String,
    icon: ImageVector,
    width: Dp,
    height: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconTint: Color = Color.Unspecified
) {
    val colors = MaterialTheme.colorScheme
    val reduceMotion = LocalReduceMotion.current
    // A pressed tile gives a little: the ripple alone is easy to miss on a
    // surface this size, and this is what makes a tap feel answered.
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
        shape = RoundedCornerShape(width * AttachTrayMetrics.RADIUS_FRACTION),
        color = colors.surfaceContainerHighest,
        contentColor = colors.onSurface,
        interactionSource = interaction
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (iconTint == Color.Unspecified) colors.onSurface else iconTint,
                modifier = Modifier
                    .size(minOf(width, height) * AttachTrayMetrics.ICON_FRACTION)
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
