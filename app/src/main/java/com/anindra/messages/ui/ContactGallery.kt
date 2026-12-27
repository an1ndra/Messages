package com.anindra.messages.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.anindra.messages.R
import com.anindra.messages.data.ConversationAttachment
import com.anindra.messages.data.SettingsStore
import com.anindra.messages.voice.VoiceNotePolicy
import com.anindra.messages.voice.VoicePlayback
import com.anindra.messages.voice.VoiceWaveform
import com.anindra.messages.ui.theme.LocalReduceMotion
import com.anindra.messages.ui.theme.Motion
import com.anindra.messages.ui.theme.motionSpring
import com.anindra.messages.ui.theme.motionTween
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * Layout of a chat's attachment gallery (#669): a quiet tonal tab selector and
 * three tiles per row, like the attachment browsers in QKSMS/QUIK. Pure so the
 * shape can be tested without rendering.
 */
internal object ContactGallery {
    const val COLUMNS = 2
    const val TAB_SOUND = 0
    const val TAB_IMAGES = 1
    const val TAB_VIDEOS = 2
    const val VOICE_BARS = 27

    /** Visual order of the Media browser tabs (GM: Video, Photos, Audio). */
    val tabOrder = listOf(TAB_VIDEOS, TAB_IMAGES, TAB_SOUND)

    fun rows(count: Int): Int =
        if (count <= 0) 0 else (count + COLUMNS - 1) / COLUMNS

    fun rowCount(count: Int, row: Int): Int =
        (count - row * COLUMNS).coerceIn(0, COLUMNS)

    fun tabFor(mediaType: String): Int = when (mediaType) {
        "audio" -> TAB_SOUND
        "video" -> TAB_VIDEOS
        else -> TAB_IMAGES
    }

    fun forTab(
        attachments: List<ConversationAttachment>,
        tab: Int
    ): List<ConversationAttachment> = attachments.filter { tabFor(it.mediaType) == tab }

    /** Open on the kind of attachment the chat actually has, preferring Video. */
    fun defaultTab(attachments: List<ConversationAttachment>): Int = when {
        attachments.any { it.mediaType == "video" } -> TAB_VIDEOS
        attachments.any { it.mediaType == "image" } -> TAB_IMAGES
        else -> TAB_SOUND
    }

    fun emptyLabelRes(tab: Int): Int = when (tab) {
        TAB_SOUND -> R.string.contact_media_empty_sound
        TAB_VIDEOS -> R.string.contact_media_empty_videos
        else -> R.string.contact_media_empty_images
    }

    /** One rail label per LazyColumn entry: each date header plus its rows. */
    fun railLabels(
        groups: List<MediaDayGroup>,
        tab: Int,
        labelForDay: (LocalDate) -> String
    ): List<String> = groups.flatMap { group ->
        val contentItems =
            if (tab == TAB_SOUND) group.items.size else rows(group.items.size)
        List(1 + contentItems) { labelForDay(group.day) }
    }
}

/** One local-day section in the media browser (newest first). */
internal data class MediaDayGroup(
    val day: LocalDate,
    val items: List<ConversationAttachment>
)

/** Pure date/time helpers for the date-grouped media browser. */
internal object MediaDateGroups {
    fun group(
        attachments: List<ConversationAttachment>,
        zone: ZoneId = ZoneId.systemDefault()
    ): List<MediaDayGroup> = attachments
        .sortedWith(
            compareByDescending<ConversationAttachment> { it.timestamp }
                .thenByDescending { it.messageId }
        )
        .groupBy { Instant.ofEpochMilli(it.timestamp).atZone(zone).toLocalDate() }
        .map { (day, items) -> MediaDayGroup(day, items) }

    fun label(
        day: LocalDate,
        today: LocalDate,
        yesterday: LocalDate,
        todayText: String,
        yesterdayText: String,
        olderText: (LocalDate) -> String
    ): String = when (day) {
        today -> todayText
        yesterday -> yesterdayText
        else -> olderText(day)
    }

    fun dayStart(day: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Long =
        day.atStartOfDay(zone).toInstant().toEpochMilli()

    /** Older years keep the year in the header so 2024 is unambiguous. */
    fun sectionStyle(day: LocalDate, today: LocalDate): DateStyle =
        if (day.year == today.year) DateStyle.DayLong else DateStyle.DayWithYear

    fun timeLabel(
        ts: Long,
        is24Hour: Boolean,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault()
    ): String = timeOnlyFormatter(is24Hour, locale)
        .format(Instant.ofEpochMilli(ts).atZone(zone))

    fun dateLabel(
        ts: Long,
        calendar: com.anindra.messages.data.CalendarSystem,
        locale: Locale = Locale.getDefault(),
        zone: ZoneId = ZoneId.systemDefault()
    ): String = formatDate(ts, DateStyle.Day, calendar, locale, zone)
}

private data class MediaTab(
    val index: Int,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

private fun mediaTabs(): List<MediaTab> = listOf(
    MediaTab(ContactGallery.TAB_VIDEOS, R.string.contact_gallery_tab_video, Icons.Filled.Videocam, Icons.Outlined.Videocam),
    MediaTab(ContactGallery.TAB_IMAGES, R.string.contact_gallery_tab_photos, Icons.Filled.Image, Icons.Outlined.Image),
    MediaTab(ContactGallery.TAB_SOUND, R.string.contact_gallery_tab_audio, Icons.Filled.Audiotrack, Icons.Outlined.Audiotrack)
)

/**
 * The Media card body: Video / Photos / Audio selector, then the selected
 * tab's content grouped by local date. Images and videos open their viewers
 * through [onOpen]; a voice note plays in place through the shared VoicePlayback.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ContactMediaGrid(
    attachments: List<ConversationAttachment>,
    onOpen: (ConversationAttachment) -> Unit,
    modifier: Modifier = Modifier,
    initialTab: Int? = null,
    onTabSelected: (Int) -> Unit = {}
) {
    val reduceMotion = LocalReduceMotion.current
    val context = LocalContext.current
    val locale = Locale.getDefault()
    val zone = remember { ZoneId.systemDefault() }
    val is24Hour = is24HourFormat(context)
    val calendar = SettingsStore.calendarSystemOf(context, locale)
    val today = LocalDate.now(zone)
    val yesterday = today.minusDays(1)
    val todayText = stringResource(R.string.time_today)
    val yesterdayText = stringResource(R.string.time_yesterday)
    var selectedTab by remember(attachments, initialTab) {
        mutableIntStateOf(initialTab ?: ContactGallery.defaultTab(attachments))
    }
    Column(modifier = modifier.fillMaxWidth()) {
        ContactMediaTabs(
            selected = selectedTab,
            onSelect = {
                selectedTab = it
                onTabSelected(it)
            }
        )
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            AnimatedContent(
                targetState = selectedTab,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    val direction = if (
                        ContactGallery.tabOrder.indexOf(targetState) >
                        ContactGallery.tabOrder.indexOf(initialState)
                    ) 1 else -1
                    val enter = slideInHorizontally(
                        animationSpec = motionTween(reduceMotion, Motion.DURATION_MEDIUM1)
                    ) { width -> width / 4 * direction } +
                        fadeIn(animationSpec = motionTween(reduceMotion, Motion.DURATION_SHORT4))
                    val exit = slideOutHorizontally(
                        animationSpec = motionTween(reduceMotion, Motion.DURATION_SHORT4)
                    ) { width -> -width / 6 * direction } +
                        fadeOut(animationSpec = motionTween(reduceMotion, Motion.DURATION_SHORT4))
                    enter togetherWith exit
                },
                label = "contactMediaTab"
            ) { tab ->
                val visible = remember(attachments, tab) {
                    ContactGallery.forTab(attachments, tab)
                }
                if (visible.isEmpty()) {
                    ContactMediaEmpty(tab)
                } else {
                    val groups = remember(visible, zone) {
                        MediaDateGroups.group(visible, zone)
                    }
                    val dayLabel: (LocalDate) -> String = { day ->
                        MediaDateGroups.label(
                            day, today, yesterday, todayText, yesterdayText
                        ) { older ->
                            formatDate(
                                MediaDateGroups.dayStart(older, zone),
                                MediaDateGroups.sectionStyle(older, today),
                                calendar,
                                locale,
                                zone
                            )
                        }
                    }
                    val railLabels = remember(
                        groups, tab, today, yesterday, todayText, yesterdayText, calendar, locale, zone
                    ) {
                        ContactGallery.railLabels(groups, tab, dayLabel)
                    }
                    // Saveable per tab: closing the viewer and returning to
                    // the browser must land where the reader was (#669),
                    // instead of resetting to the newest attachments.
                    val listState = rememberSaveable(tab, saver = LazyListState.Saver) {
                        LazyListState()
                    }
                    Box(Modifier.fillMaxSize()) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            bottom = 24.dp,
                            start = FastScrollRailSpec.TOUCH_WIDTH,
                            end = FastScrollRailSpec.TOUCH_WIDTH
                        )
                    ) {
                        groups.forEach { group ->
                            stickyHeader(key = "date-$tab-${group.day}") {
                                MediaDateHeader(dayLabel(group.day))
                            }
                            if (tab == ContactGallery.TAB_SOUND) {
                                itemsIndexed(
                                    items = group.items,
                                    key = { _, attachment -> "audio-$tab-${attachment.messageId}" }
                                ) { index, attachment ->
                                    Column(Modifier.padding(horizontal = 16.dp)) {
                                        ContactVoiceRow(attachment)
                                        if (index < group.items.lastIndex) {
                                            Spacer(Modifier.height(8.dp))
                                        }
                                    }
                                }
                            } else {
                                val rows = group.items.chunked(ContactGallery.COLUMNS)
                                itemsIndexed(
                                    items = rows,
                                    key = { index, _ -> "row-$tab-${group.day}-$index" }
                                ) { index, rowItems ->
                                    Column {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 16.dp),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            rowItems.forEach { attachment ->
                                                val badge = if (attachment.mediaType == "video") {
                                                    MediaDateGroups.dateLabel(
                                                        attachment.timestamp, calendar, locale, zone
                                                    )
                                                } else {
                                                    MediaDateGroups.timeLabel(
                                                        attachment.timestamp, is24Hour, zone, locale
                                                    )
                                                }
                                                ContactMediaTile(
                                                    attachment = attachment,
                                                    onOpen = onOpen,
                                                    badgeText = badge,
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                            repeat(ContactGallery.COLUMNS - rowItems.size) {
                                                Spacer(Modifier.weight(1f))
                                            }
                                        }
                                        if (index < rows.lastIndex) {
                                            Spacer(Modifier.height(10.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    FastScrollRail(
                        listState = listState,
                        labelForIndex = { index ->
                            railLabels.getOrElse(index) { "" }
                        },
                        reduceMotion = reduceMotion,
                        modifier = Modifier.align(Alignment.CenterEnd)
                    )
                    }
                }
            }
        }
    }
}

@Composable
internal fun MediaDateHeader(label: String) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(cs.background)
            .padding(top = 16.dp, bottom = 8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = cs.onSurface,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
    }
}

/**
 * The contact-details media preview card (#669), matching Google Messages:
 * an "Images" header with count and chevron, and a horizontal strip of shared
 * photo thumbnails underneath. Tapping a photo opens the viewer; tapping the
 * header opens the full media browser.
 */
@Composable
internal fun ContactImagesCard(
    media: List<ConversationAttachment>,
    onOpen: (ConversationAttachment) -> Unit,
    onOpenAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenAll)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Filled.Image,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(14.dp))
                Text(
                    text = stringResource(R.string.contact_media_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSurface,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = media.size.toString(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.primary
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(22.dp)
                )
            }
            LazyRow(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(media, key = { it.messageId }) { item ->
                    ContactMediaTile(
                        attachment = item,
                        onOpen = onOpen,
                        modifier = Modifier.size(108.dp)
                    )
                }
            }
        }
    }
}

@Composable
internal fun ContactMediaTabs(selected: Int, onSelect: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val reduceMotion = LocalReduceMotion.current
    val tabs = remember { mediaTabs() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = 16.dp + FastScrollRailSpec.TOUCH_WIDTH,
                end = 16.dp + FastScrollRailSpec.TOUCH_WIDTH,
                top = 4.dp,
                bottom = 4.dp
            ),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        tabs.forEach { tab ->
            val isSelected = selected == tab.index
            val interaction = remember(tab.index) { MutableInteractionSource() }
            val pressed by interaction.collectIsPressedAsState()
            val scale by animateFloatAsState(
                targetValue = when {
                    pressed -> 0.94f
                    isSelected -> 1f
                    else -> 0.97f
                },
                animationSpec = motionSpring(
                    reduceMotion,
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Motion.SPATIAL_STIFFNESS_MEDIUM
                ),
                label = "mediaTabScale"
            )
            val container by animateColorAsState(
                targetValue = if (isSelected) cs.primary else cs.surfaceContainerHigh,
                animationSpec = motionSpring(
                    reduceMotion,
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Motion.SPATIAL_STIFFNESS_MEDIUM
                ),
                label = "mediaTabContainer"
            )
            val content by animateColorAsState(
                targetValue = if (isSelected) cs.onPrimary else cs.onSurfaceVariant,
                animationSpec = motionTween(reduceMotion, Motion.DURATION_SHORT4),
                label = "mediaTabContent"
            )
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .selectable(
                        selected = isSelected,
                        role = Role.Tab,
                        interactionSource = interaction,
                        indication = ripple(),
                        onClick = { onSelect(tab.index) }
                    ),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .height(42.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(21.dp))
                        .background(container)
                        .padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (isSelected) tab.selectedIcon else tab.unselectedIcon,
                        contentDescription = null,
                        tint = content,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(tab.labelRes),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = content,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
internal fun ContactMediaEmpty(tab: Int) {
    val cs = MaterialTheme.colorScheme
    val icon = when (tab) {
        ContactGallery.TAB_SOUND -> Icons.Filled.Audiotrack
        ContactGallery.TAB_VIDEOS -> Icons.Filled.Videocam
        else -> Icons.Filled.Image
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(150.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(cs.secondaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = cs.onSecondaryContainer,
                modifier = Modifier.size(26.dp)
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(ContactGallery.emptyLabelRes(tab)),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = cs.onSurfaceVariant
        )
    }
}

@Composable
internal fun MediaBadge(text: String, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(cs.surfaceContainerHighest.copy(alpha = 0.8f))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurface,
            maxLines = 1
        )
    }
}

@Composable
internal fun ContactMediaTile(
    attachment: ConversationAttachment,
    onOpen: (ConversationAttachment) -> Unit,
    modifier: Modifier = Modifier,
    badgeText: String? = null
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val isVideo = attachment.mediaType == "video"
    val label = stringResource(if (isVideo) R.string.access_video else R.string.access_photo)
    val reduceMotion = LocalReduceMotion.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.95f else 1f,
        animationSpec = motionSpring(
            reduceMotion,
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Motion.SPATIAL_STIFFNESS_MEDIUM
        ),
        label = "mediaTileScale"
    )
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(24.dp))
            .background(cs.surfaceContainerHigh)
            .semantics { contentDescription = label }
            .clickable(
                interactionSource = interaction,
                indication = ripple(),
                onClick = { onOpen(attachment) }
            ),
        contentAlignment = Alignment.Center
    ) {
        if (isVideo) {
            val still by produceState<ImageBitmap?>(
                initialValue = null,
                attachment.mediaUri
            ) {
                value = withContext(Dispatchers.IO) {
                    VideoThumbnail.frame(context, attachment.mediaUri)
                }
            }
            var durationMs by remember(attachment.mediaUri) {
                mutableLongStateOf(VideoThumbnail.cachedDurationMs(attachment.mediaUri))
            }
            LaunchedEffect(attachment.mediaUri, badgeText != null) {
                if (badgeText != null && durationMs <= 0L) {
                    durationMs = withContext(Dispatchers.IO) {
                        VideoThumbnail.durationMs(context, attachment.mediaUri)
                    }
                }
            }
            still?.let { bitmap ->
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(cs.scrim.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(28.dp)
                )
            }
            if (badgeText != null) {
                MediaBadge(
                    badgeText,
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(10.dp)
                )
                if (durationMs > 0L) {
                    MediaBadge(
                        VoiceNotePolicy.label(durationMs),
                        Modifier
                            .align(Alignment.BottomEnd)
                            .padding(10.dp)
                    )
                }
            }
        } else {
            AsyncImage(
                model = attachment.mediaUri,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (badgeText != null) {
                MediaBadge(
                    badgeText,
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(10.dp)
                )
            }
        }
    }
}

@Composable
internal fun ContactVoiceRow(attachment: ConversationAttachment) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val state by VoicePlayback.state.collectAsStateWithLifecycle()
    val mine = state.uri == attachment.mediaUri
    val playing = mine && state.playing
    var durationMs by remember(attachment.mediaUri) {
        mutableIntStateOf(VoicePlayback.cachedDuration(attachment.mediaUri))
    }
    var peaks by remember(attachment.mediaUri) {
        mutableStateOf(VoiceWaveform.cached(attachment.mediaUri))
    }
    LaunchedEffect(attachment.mediaUri) {
        if (durationMs <= 0) durationMs = VoicePlayback.measureDuration(context, attachment.mediaUri)
        if (peaks == null) peaks = VoiceWaveform.peaks(context, attachment.mediaUri, ContactGallery.VOICE_BARS)
    }
    val total = if (mine && state.durationMs > 0) state.durationMs else durationMs
    val position = if (mine && (playing || state.positionMs > 0)) state.positionMs else 0
    val progress = if (total > 0) (position.toFloat() / total).coerceIn(0f, 1f) else 0f
    val bars = peaks ?: VoiceWaveform.placeholder(attachment.mediaUri, ContactGallery.VOICE_BARS)
    val audioLabel = stringResource(R.string.access_voice)
    val playLabel = stringResource(if (playing) R.string.access_voice_pause else R.string.access_voice_play)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(cs.surfaceContainerHigh)
            .semantics { contentDescription = audioLabel }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(cs.primaryContainer)
                .clickable { VoicePlayback.toggle(context, attachment.mediaUri) }
                .semantics { contentDescription = playLabel },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = cs.onPrimaryContainer,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(Modifier.width(10.dp))
        Canvas(
            Modifier
                .weight(1f)
                .height(28.dp)
        ) {
            val gap = size.width / (bars.size * 2f - 1f)
            val barWidth = gap.coerceAtLeast(1f)
            val played = progress * bars.size
            bars.forEachIndexed { index, value ->
                val height = (value * size.height).coerceAtLeast(2.dp.toPx())
                val x = index * gap * 2f
                drawRoundRect(
                    color = if (index < played) cs.primary else cs.outlineVariant,
                    topLeft = Offset(x, (size.height - height) / 2f),
                    size = Size(barWidth, height),
                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (total > 0) VoiceNotePolicy.label(total.toLong()) else "",
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.width(40.dp)
        )
    }
}
