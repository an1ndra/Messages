package com.anindra.messages.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.anindra.messages.R
import com.anindra.messages.data.ConversationAttachment
import com.anindra.messages.data.Message
import com.anindra.messages.data.MessageSearch
import com.anindra.messages.hideUrls
import com.anindra.messages.ui.theme.LocalLargeTouchTargets
import java.net.URLDecoder

/**
 * The categories shown on the 1:1 contact search screen, matching Google
 * Messages' two-column pill grid. The filtering rules live in [ConversationSearch]
 * so they can be unit tested.
 */
internal enum class ConversationSearchCategory(
    val labelRes: Int,
    val icon: ImageVector
) {
    STARRED(R.string.search_scope_starred, Icons.Rounded.Star),
    IMAGES(R.string.contact_media_images, Icons.Rounded.Image),
    VIDEOS(R.string.contact_media_videos, Icons.Rounded.Videocam),
    SOUND(R.string.contact_media_sound, Icons.Rounded.Audiotrack),
    PLACES(R.string.search_category_places, Icons.Rounded.LocationOn),
    LINKS(R.string.search_category_links, Icons.Rounded.Link)
}

/** Pure matching for the conversation search: text plus media/link categories. */
internal object ConversationSearch {
    private val urlPattern = Regex("""(?i)\b(?:https?://|www\.)[^\s]+""")
    private val placePattern = Regex("""(?i)(?:maps\.google\.|goo\.gl/maps|maps\.app\.goo\.gl|geo:)""")
    private val geoPattern = Regex("""(?i)geo:([-0-9.]+),([-0-9.]+)(?:\?q=([^&\s]+))?""")

    fun hasLink(body: String): Boolean = urlPattern.containsMatchIn(body)

    fun hasPlace(body: String): Boolean = placePattern.containsMatchIn(body)

    /**
     * What a user should read (and be able to search) for a location message:
     * the decoded `q=` place from a `geo:` share, the coordinates when it has
     * no label, or the original Maps link.
     */
    fun placeLabel(body: String): String? {
        val geo = geoPattern.find(body)
        if (geo != null) {
            val raw = geo.groupValues[3].takeIf { it.isNotBlank() }
            val decoded = raw?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
            if (!decoded.isNullOrBlank()) return decoded
            val lat = geo.groupValues[1]
            val lng = geo.groupValues[2]
            if (lat != "0" || lng != "0") return "$lat, $lng"
        }
        if (hasPlace(body)) {
            val url = urlPattern.find(body)?.value ?: body
            val q = Regex("""[?&]q=([^&]+)""").find(url)?.groupValues?.get(1)
            val decoded = q?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
            return decoded?.takeIf { it.isNotBlank() } ?: url
        }
        return null
    }

    /** Pure link redaction for the Hide links setting, safe off-device too. */
    fun stripLinks(body: String): String = urlPattern.replace(body, "").trim()

    /** The first link in a message, split into its URL and host for result cards. */
    data class LinkPreview(val url: String, val domain: String)

    fun linkPreview(body: String): LinkPreview? {
        val match = urlPattern.find(body)?.value ?: return null
        val url = match.trimEnd('.', ',', ';', ')', ']', '}', '"', '\'')
        if (url.isBlank()) return null
        val domain = url.substringAfter("://", url)
            .substringBefore('/')
            .substringBefore('?')
            .removePrefix("www.")
        return LinkPreview(url, domain)
    }

    fun results(
        messages: List<Message>,
        query: String,
        category: ConversationSearchCategory?,
        hideLinks: Boolean
    ): List<Message> {
        val q = query.trim()
        if (q.isEmpty() && category == null) return emptyList()
        return messages.filter { msg ->
            if (msg.locked) return@filter false
            val visible = if (hideLinks) stripLinks(msg.body) else msg.body
            val place = placeLabel(msg.body)
            val searchable = if (place != null) "$visible $place" else visible
            val matchedQuery = q.isEmpty() || searchable.contains(q, ignoreCase = true)
            val matchedCategory = when (category) {
                null -> true
                ConversationSearchCategory.STARRED -> msg.starred
                ConversationSearchCategory.IMAGES ->
                    msg.mediaType == "image" && msg.mediaUri.isNotBlank()
                ConversationSearchCategory.VIDEOS ->
                    msg.mediaType == "video" && msg.mediaUri.isNotBlank()
                ConversationSearchCategory.SOUND ->
                    msg.mediaType == "audio" && msg.mediaUri.isNotBlank()
                ConversationSearchCategory.PLACES -> hasPlace(visible)
                ConversationSearchCategory.LINKS -> !hideLinks && hasLink(visible)
            }
            matchedQuery && matchedCategory
        }
    }
}

/**
 * The Google Messages-style conversation search: a floating white search pill
 * at the top, a horizontally scrolling row of category chips with icons, and result cards
 * after selecting a chip or typing. Media categories reuse the existing tiles
 * and voice rows so viewing/playback works in place.
 */
@Composable
internal fun ConversationSearchScreen(
    attachments: List<ConversationAttachment>,
    messages: List<Message>,
    contactName: String,
    hideLinks: Boolean,
    onOpenAttachment: (ConversationAttachment) -> Unit,
    onOpenMessage: (Message, String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<ConversationSearchCategory?>(null) }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    val images = remember(attachments) { attachments.filter { it.mediaType == "image" } }
    val videos = remember(attachments) { attachments.filter { it.mediaType == "video" } }
    val sound = remember(attachments) { attachments.filter { it.mediaType == "audio" } }
    val trimmed = query.trim()
    val results = remember(messages, trimmed, category, hideLinks) {
        ConversationSearch.results(messages, trimmed, category, hideLinks)
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = cs.surfaceContainer
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = cs.surfaceContainerLowest,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .height(56.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            stringResource(R.string.icon_close_search)
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = cs.onSurface),
                        cursorBrush = SolidColor(cs.primary),
                        decorationBox = { inner ->
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (query.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.chat_search_hint),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = cs.onSurfaceVariant,
                                        modifier = Modifier.padding(start = 6.dp)
                                    )
                                }
                                inner()
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(focusRequester)
                    )
                    if (query.isNotBlank()) {
                        IconButton(
                            onClick = { query = "" },
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(Icons.Rounded.Close, stringResource(R.string.chat_close))
                        }
                    }
                }
            }

            if (trimmed.isEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ConversationSearchCategory.entries.forEach { item ->
                        val isSelected = category == item
                        FilterChip(
                            selected = isSelected,
                            onClick = { category = if (isSelected) null else item },
                            label = {
                                Text(
                                    text = stringResource(item.labelRes),
                                    maxLines = 1
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    item.icon,
                                    contentDescription = null,
                                    tint = if (isSelected) cs.onSecondaryContainer else cs.onSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            shape = RoundedCornerShape(8.dp),
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = cs.surfaceContainerLowest,
                                labelColor = cs.onSurface,
                                selectedContainerColor = cs.secondaryContainer,
                                selectedLabelColor = cs.onSecondaryContainer
                            ),
                            border = if (isSelected) null else BorderStroke(1.dp, cs.outlineVariant)
                        )
                    }
                }
            }

            if (trimmed.isNotEmpty() || category != null) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 24.dp)
                ) {
                    when {
                        trimmed.isEmpty() && category == ConversationSearchCategory.IMAGES -> {
                            if (images.isEmpty()) {
                                SearchEmptyState()
                            } else {
                                SearchMediaGrid(images, onOpenAttachment)
                            }
                        }
                        trimmed.isEmpty() && category == ConversationSearchCategory.VIDEOS -> {
                            if (videos.isEmpty()) {
                                SearchEmptyState()
                            } else {
                                SearchMediaGrid(videos, onOpenAttachment)
                            }
                        }
                        trimmed.isEmpty() && category == ConversationSearchCategory.SOUND -> {
                            if (sound.isEmpty()) {
                                SearchEmptyState()
                            } else {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    sound.forEach { attachment -> ContactVoiceRow(attachment) }
                                }
                            }
                        }
                        results.isEmpty() -> SearchEmptyState()
                        else -> {
                            val rowMinHeight = SettingsLayout.rowMinHeight(
                                hasSubtitle = true,
                                largeTouchTargets = LocalLargeTouchTargets.current
                            )
                            SettingsGroup(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = SettingsLayout.SCREEN_PADDING, vertical = 8.dp)
                            ) {
                                results.forEachIndexed { index, message ->
                                    val position = when {
                                        results.size == 1 -> RowPosition.SINGLE
                                        index == 0 -> RowPosition.FIRST
                                        index == results.lastIndex -> RowPosition.LAST
                                        else -> RowPosition.MIDDLE
                                    }
                                    val place = ConversationSearch.placeLabel(message.body)
                                    val body = when {
                                        message.locked -> "\u2022\u2022\u2022\u2022"
                                        place != null -> place
                                        message.body.isNotBlank() ->
                                            if (hideLinks) hideUrls(message.body) else message.body
                                        message.mediaType == "image" -> stringResource(R.string.access_photo)
                                        message.mediaType == "video" -> stringResource(R.string.access_video)
                                        message.mediaType == "audio" -> stringResource(R.string.access_voice)
                                        else -> message.body
                                    }
                                    val link = if (!message.locked && !hideLinks && place == null &&
                                        message.body.isNotBlank()
                                    ) ConversationSearch.linkPreview(body) else null
                                    GroupedRowCard(position, containerColor = cs.background) {
                                        if (link != null) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(min = rowMinHeight)
                                                    .clickable { onOpenMessage(message, trimmed) }
                                                    .padding(SettingsLayout.ROW_CONTENT_PADDING),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(Modifier.weight(1f)) {
                                                    Text(
                                                        text = highlightBody(
                                                            link.url, trimmed,
                                                            cs.primaryContainer, cs.onPrimaryContainer
                                                        ),
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = cs.onSurface,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Spacer(Modifier.height(2.dp))
                                                    Text(
                                                        text = link.domain,
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        color = cs.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Spacer(Modifier.height(12.dp))
                                                    Text(
                                                        text = (if (message.isMe) {
                                                            stringResource(R.string.notif_you)
                                                        } else contactName) +
                                                            " \u00b7 " +
                                                            formatListTime(message.timestamp, ctx = context),
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = cs.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                Spacer(Modifier.width(12.dp))
                                                Surface(
                                                    shape = CircleShape,
                                                    color = cs.surfaceContainerHigh,
                                                    modifier = Modifier.size(48.dp)
                                                ) {
                                                    Box(
                                                        contentAlignment = Alignment.Center,
                                                        modifier = Modifier.fillMaxSize()
                                                    ) {
                                                        Icon(
                                                            Icons.Rounded.Link,
                                                            contentDescription = null,
                                                            tint = cs.onSurfaceVariant,
                                                            modifier = Modifier.size(24.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        } else {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(min = rowMinHeight)
                                                    .clickable { onOpenMessage(message, trimmed) }
                                                    .padding(SettingsLayout.ROW_CONTENT_PADDING)
                                            ) {
                                                Text(
                                                    text = highlightBody(
                                                        body, trimmed,
                                                        cs.primaryContainer, cs.onPrimaryContainer
                                                    ),
                                                    style = MaterialTheme.typography.bodyLarge,
                                                    color = cs.onSurface,
                                                    maxLines = 4,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Spacer(Modifier.height(2.dp))
                                                Text(
                                                    text = (if (message.isMe) {
                                                        stringResource(R.string.notif_you)
                                                    } else contactName) +
                                                        " \u00b7 " +
                                                        formatListTime(message.timestamp, ctx = context),
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = cs.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SearchEmptyState() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 40.dp, vertical = 96.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = stringResource(R.string.search_scope_no_results),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
internal fun SearchMediaGrid(
    items: List<ConversationAttachment>,
    onOpen: (ConversationAttachment) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        items.chunked(ContactGallery.COLUMNS).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                rowItems.forEach { attachment ->
                    ContactMediaTile(
                        attachment = attachment,
                        onOpen = onOpen,
                        modifier = Modifier.weight(1f)
                    )
                }
                repeat(ContactGallery.COLUMNS - rowItems.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

private fun highlightBody(
    body: String,
    query: String,
    highlight: Color,
    onHighlight: Color
): AnnotatedString {
    if (query.isEmpty()) return AnnotatedString(body)
    val ranges = MessageSearch.ranges(body, query)
    if (ranges.isEmpty()) return AnnotatedString(body)
    return buildAnnotatedString {
        var cursor = 0
        ranges.forEach { range ->
            if (range.first > cursor) append(body.substring(cursor, range.first))
            withStyle(SpanStyle(background = highlight, color = onHighlight)) {
                append(body.substring(range.first, range.last + 1))
            }
            cursor = range.last + 1
        }
        if (cursor < body.length) append(body.substring(cursor))
    }
}
