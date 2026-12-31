package com.anindra.messages.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.anindra.messages.R
import com.anindra.messages.data.CalendarSystem
import com.anindra.messages.ui.theme.LocalReduceMotion
import com.anindra.messages.ui.theme.motionSpring
import com.anindra.messages.ui.theme.motionTween
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Date-only label for the rail bubble: today/yesterday words, otherwise the
 *  full date with year and no weekday or clock time. */
internal fun railDateLabel(
    ts: Long,
    now: Long,
    today: String,
    yesterday: String,
    calendar: CalendarSystem,
    renderDate: (Long, DateStyle, CalendarSystem) -> String = { t, style, cal ->
        formatDate(t, style, cal)
    }
): String {
    if (ts <= 0) return ""
    if (sameDay(ts, now)) return today
    val zone = ZoneId.systemDefault()
    val day = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()
    if (day == Instant.ofEpochMilli(now).atZone(zone).toLocalDate().minusDays(1)) {
        return yesterday
    }
    return renderDate(ts, DateStyle.DayLongWithYear, calendar)
}

internal object FastScrollRailSpec {
    const val MIN_SCROLLABLE_ROWS = 1
    const val ACTIVE_HOLD_MS = 1000L
    const val VISIBILITY_ANIM_MS = 100

    const val ACTIVE_WIDTH_SCALE = 1.5f

    val TOUCH_WIDTH = 28.dp
    val THUMB_WIDTH_IDLE = 4.dp
    val THUMB_WIDTH_ACTIVE = THUMB_WIDTH_IDLE * ACTIVE_WIDTH_SCALE
    val THUMB_HEIGHT = 40.dp
    val THUMB_END_INSET = 4.dp
    val THUMB_CORNER = 2.dp
    val POPUP_GAP = 10.dp
    val BUBBLE_CORNER = 10.dp
    val BUBBLE_PAD_H = 10.dp
    val BUBBLE_PAD_V = 6.dp
    val BUBBLE_EDGE_MARGIN = 12.dp

    fun shouldShow(totalItems: Int, visibleItems: Int): Boolean =
        totalItems - visibleItems >= MIN_SCROLLABLE_ROWS

    fun maxStartIndex(totalItems: Int, visibleItems: Int): Int =
        (totalItems - visibleItems).coerceAtLeast(0)

    fun scrollFraction(
        firstVisibleItemIndex: Int,
        firstVisibleItemScrollOffset: Int,
        firstVisibleItemSize: Int,
        totalItems: Int,
        visibleItems: Int
    ): Float {
        val max = maxStartIndex(totalItems, visibleItems)
        if (max == 0) return 0f
        val within = if (firstVisibleItemSize > 0) {
            (firstVisibleItemScrollOffset.toFloat() / firstVisibleItemSize).coerceIn(0f, 1f)
        } else {
            0f
        }
        return ((firstVisibleItemIndex + within) / max).coerceIn(0f, 1f)
    }

    fun thumbTop(trackHeight: Float, thumbHeight: Float, fraction: Float): Float =
        ((trackHeight - thumbHeight).coerceAtLeast(0f) * fraction.coerceIn(0f, 1f))

    fun fractionAt(y: Float, trackHeight: Float, thumbHeight: Float): Float {
        val travel = (trackHeight - thumbHeight).coerceAtLeast(1f)
        return ((y - thumbHeight / 2f) / travel).coerceIn(0f, 1f)
    }

    fun targetIndex(fraction: Float, totalItems: Int, visibleItems: Int): Int =
        (fraction.coerceIn(0f, 1f) * maxStartIndex(totalItems, visibleItems)).roundToInt()

    /**
     * A horizontal swipe that crossed touch slop is the system back gesture,
     * not a rail scrub. Starting at the screen edge used to move the rail
     * pointer down into a scrub; leaving the list where it was keeps Back
     * from jumping the thread.
     */
    fun isBackGestureSwipe(dx: Float, dy: Float, touchSlop: Float): Boolean =
        abs(dx) > touchSlop && abs(dx) > abs(dy)

    /** A vertical drag long enough to take over the rail and scrub the list. */
    fun startsVerticalScrub(dx: Float, dy: Float, touchSlop: Float): Boolean =
        abs(dy) > touchSlop && abs(dy) >= abs(dx)
}

/**
 * Animated fast-scroll rail along the trailing edge of a lazy list.
 *
 * Nothing is drawn and no track line sits behind the list while idle: the
 * invisible touch strip overlays the edge without taking layout space. A slim
 * gray rectangular bar appears while scrolling; only while the user presses or
 * drags the rail does it widen 1.5x and show a compact date-only bubble on its
 * start side. The bar hides 1s after the list settles. The content description
 * carries the label and row position, so scroll state is assertable from a
 * view dump.
 */
@Composable
internal fun FastScrollRail(
    listState: LazyListState,
    labelForIndex: (Int) -> String,
    modifier: Modifier = Modifier,
    reduceMotion: Boolean = LocalReduceMotion.current,
    onScrubStart: () -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val shown by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            FastScrollRailSpec.shouldShow(info.totalItemsCount, info.visibleItemsInfo.size)
        }
    }
    val fraction by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val first = info.visibleItemsInfo.firstOrNull()
            FastScrollRailSpec.scrollFraction(
                firstVisibleItemIndex = first?.index ?: 0,
                firstVisibleItemScrollOffset = first?.offset ?: 0,
                firstVisibleItemSize = first?.size ?: 0,
                totalItems = info.totalItemsCount,
                visibleItems = info.visibleItemsInfo.size
            )
        }
    }
    val currentIndex by remember {
        derivedStateOf { listState.layoutInfo.visibleItemsInfo.firstOrNull()?.index ?: 0 }
    }
    val totalItems by remember {
        derivedStateOf { listState.layoutInfo.totalItemsCount }
    }
    val label = labelForIndex(currentIndex)
    val description = stringResource(
        R.string.fast_scroll_rail_description, label, currentIndex + 1, totalItems
    )
    val bubbleMaxWidth = (
        LocalConfiguration.current.screenWidthDp.dp -
            FastScrollRailSpec.TOUCH_WIDTH -
            FastScrollRailSpec.POPUP_GAP -
            FastScrollRailSpec.THUMB_END_INSET -
            FastScrollRailSpec.BUBBLE_EDGE_MARGIN
        ).coerceAtLeast(120.dp)

    var dragging by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf(false) }
    var rowHeightPx by remember { mutableStateOf(0) }
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
            active = true
        } else if (!dragging) {
            delay(FastScrollRailSpec.ACTIVE_HOLD_MS)
            if (!dragging && !listState.isScrollInProgress) active = false
        }
    }
    LaunchedEffect(dragging) {
        if (dragging) {
            active = true
        } else {
            delay(FastScrollRailSpec.ACTIVE_HOLD_MS)
            if (!dragging && !listState.isScrollInProgress) active = false
        }
    }

    val expanded = active || dragging
    val thumbWidth: Dp by animateDpAsState(
        targetValue = if (dragging) FastScrollRailSpec.THUMB_WIDTH_ACTIVE
        else FastScrollRailSpec.THUMB_WIDTH_IDLE,
        animationSpec = motionTween<Dp>(reduceMotion, FastScrollRailSpec.VISIBILITY_ANIM_MS),
        label = "fastScrollThumbWidth"
    )
    val thumbFraction by animateFloatAsState(
        targetValue = fraction,
        animationSpec = if (dragging || reduceMotion) snap()
        else motionSpring<Float>(reduceMotion),
        label = "fastScrollThumbFraction"
    )

    if (shown) {
        BoxWithConstraints(
            modifier = modifier
                .fillMaxHeight()
                .width(FastScrollRailSpec.TOUCH_WIDTH)
                .semantics { contentDescription = description }
        ) {
            val trackHeight = constraints.maxHeight.toFloat()
            val thumbHeight = with(density) { FastScrollRailSpec.THUMB_HEIGHT.toPx() }
            Box(
                Modifier
                    .matchParentSize()
                    .pointerInput(listState, reduceMotion, trackHeight) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        var scrubJob: Job? = null
                        var lastTarget = -1
                        var started = false
                        var cancelled = false
                        var moved = false
                        var releaseFraction = FastScrollRailSpec.fractionAt(
                            down.position.y, trackHeight, thumbHeight
                        )
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull() ?: break
                                event.changes.forEach { it.consume() }
                                if (cancelled) {
                                    if (!change.pressed) break
                                    continue
                                }
                                if (!started) {
                                    if (!change.pressed) break
                                    val dx = change.position.x - down.position.x
                                    val dy = change.position.y - down.position.y
                                    if (FastScrollRailSpec.isBackGestureSwipe(
                                            dx, dy, viewConfiguration.touchSlop
                                        )
                                    ) {
                                        cancelled = true
                                        continue
                                    }
                                    if (!FastScrollRailSpec.startsVerticalScrub(
                                            dx, dy, viewConfiguration.touchSlop
                                        )
                                    ) continue
                                    started = true
                                    onScrubStart()
                                    dragging = true
                                }
                                val nextFraction = FastScrollRailSpec.fractionAt(
                                    change.position.y, trackHeight, thumbHeight
                                )
                                if (abs(nextFraction - releaseFraction) > 0.001f) moved = true
                                releaseFraction = nextFraction
                                val info = listState.layoutInfo
                                val target = FastScrollRailSpec.targetIndex(
                                    releaseFraction,
                                    info.totalItemsCount,
                                    info.visibleItemsInfo.size
                                )
                                if (target != lastTarget) {
                                    lastTarget = target
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                scrubJob?.cancel()
                                scrubJob = scope.launch { listState.scrollToItem(target) }
                                if (!change.pressed) break
                            }
                        } finally {
                            scrubJob?.cancel()
                            dragging = false
                        }
                        if (!cancelled && !moved) {
                            val info = listState.layoutInfo
                            val target = FastScrollRailSpec.targetIndex(
                                releaseFraction,
                                info.totalItemsCount,
                                info.visibleItemsInfo.size
                            )
                            onScrubStart()
                            scope.launch {
                                if (reduceMotion) listState.scrollToItem(target)
                                else listState.animateScrollToItem(target)
                            }
                        }
                    }
                    }
            )
            val top = FastScrollRailSpec.thumbTop(trackHeight, thumbHeight, thumbFraction)
            val rowTop = if (rowHeightPx > 0) {
                (top + thumbHeight / 2f - rowHeightPx / 2f).roundToInt()
            } else {
                top.roundToInt()
            }

            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn(motionTween<Float>(reduceMotion, FastScrollRailSpec.VISIBILITY_ANIM_MS)) +
                    scaleIn(
                        motionTween<Float>(reduceMotion, FastScrollRailSpec.VISIBILITY_ANIM_MS),
                        initialScale = 0.9f
                    ),
                exit = fadeOut(motionTween<Float>(reduceMotion, FastScrollRailSpec.VISIBILITY_ANIM_MS)) +
                    scaleOut(
                        motionTween<Float>(reduceMotion, FastScrollRailSpec.VISIBILITY_ANIM_MS),
                        targetScale = 0.9f
                    ),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset { IntOffset(0, rowTop) }
                    .wrapContentWidth(align = Alignment.End, unbounded = true)
                    .padding(end = FastScrollRailSpec.THUMB_END_INSET)
            ) {
                Row(
                    modifier = Modifier.onSizeChanged { rowHeightPx = it.height },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End
                ) {
                    AnimatedVisibility(
                        visible = dragging && label.isNotBlank(),
                        enter = fadeIn(motionTween<Float>(reduceMotion, FastScrollRailSpec.VISIBILITY_ANIM_MS)) +
                            scaleIn(
                                motionTween<Float>(reduceMotion, FastScrollRailSpec.VISIBILITY_ANIM_MS),
                                initialScale = 0.9f
                            ),
                        exit = fadeOut(motionTween<Float>(reduceMotion, FastScrollRailSpec.VISIBILITY_ANIM_MS)) +
                            scaleOut(
                                motionTween<Float>(reduceMotion, FastScrollRailSpec.VISIBILITY_ANIM_MS),
                                targetScale = 0.9f
                            )
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                shape = RoundedCornerShape(FastScrollRailSpec.BUBBLE_CORNER),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .widthIn(max = bubbleMaxWidth)
                                        .padding(
                                            horizontal = FastScrollRailSpec.BUBBLE_PAD_H,
                                            vertical = FastScrollRailSpec.BUBBLE_PAD_V
                                        )
                                )
                            }
                            Spacer(Modifier.width(FastScrollRailSpec.POPUP_GAP))
                        }
                    }
                    Box(
                        Modifier
                            .width(thumbWidth)
                            .height(FastScrollRailSpec.THUMB_HEIGHT)
                            .background(
                                MaterialTheme.colorScheme.outline,
                                RoundedCornerShape(FastScrollRailSpec.THUMB_CORNER)
                            )
                    )
                }
            }
        }
    }
}
