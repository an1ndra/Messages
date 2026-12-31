package com.anindra.messages.ui

import android.content.Context
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BusinessCenter
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.anindra.messages.ui.theme.Motion
import com.anindra.messages.ui.theme.motionTween
import com.anindra.messages.R
import com.anindra.messages.data.CalendarSystem
import com.anindra.messages.data.SettingsStore
import com.anindra.messages.ui.theme.LocalReduceMotion
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

// Google Messages avatar palette
private val avatarColors = listOf(
    Color(0xFFFF63B8), // pink
    Color(0xFFEE675C), // coral red
    Color(0xFFFA903E), // orange
    Color(0xFF4ECDE6), // cyan
    Color(0xFFAF5CF7), // purple
    Color(0xFF4CAF50), // green
    Color(0xFF2196F3), // blue
    Color(0xFFFF9800), // amber
    Color(0xFF9C27B0), // deep purple
    Color(0xFF00BCD4), // teal
    Color(0xFFE91E63), // rose
    Color(0xFF3F51B5), // indigo
    Color(0xFF009688), // mint
    Color(0xFFFF5722), // deep orange
    Color(0xFF795548), // brown
    Color(0xFF607D8B)  // blue grey
)

val GoogleBlue = Color(0xFF1A73E8)

// Google Messages paints the same bright palette on both schemes and only
// flips the silhouette ink: white on the light scheme, a near-black on the dark
// one (measured #FFFFFF and #202124 off the running app). Tinting the fills
// toward the theme — what #347 round 2 did under Dynamic — desaturates them into
// mud on a muted wallpaper palette, so the fills stay fixed.
//
// A contrast floor on the fill was built and then removed on purpose (#347
// review). GM ships these fills against a white page at 1.78–2.98:1 and against
// a dark one at 2.09–2.95:1 for the low-chroma entries; it leans on chromatic
// contrast and the silhouette instead of luminance. Enforcing 3:1 turned every
// light-mode chip into a saturated mid tone, which no longer looked like
// Messages, so matching GM wins over the floor. Do not re-add it without asking:
// the palette, the hash-based choice and the night-mode ink are the contract.
private val avatarGlyphInkDark = Color(0xFF202124)

internal fun avatarGlyphInk(cs: androidx.compose.material3.ColorScheme): Color =
    if (cs.background.luminance() < 0.5f) avatarGlyphInkDark else Color.White

fun avatarColor(key: String): Color {
    var h = 0
    for (c in key) h = h * 31 + c.code
    return avatarColors[Math.abs(h) % avatarColors.size]
}

/**
 * The keyboard's height without the navigation bar it swallows, so a floating
 * pill sits 16dp above the keys like Google Messages' instead of a nav bar
 * higher.
 */
@Composable
fun keyboardClearance(): Dp {
    val ime = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    return (ime - nav).coerceAtLeast(0.dp)
}

/**
 * How Google Messages paints a conversation's avatar: a named group takes the
 * group name's initial, an unnamed group stacks the first two members'
 * initials, a saved contact takes its own initial, and a bare number keeps the
 * silhouette.
 */
data class ConversationAvatarSpec(
    val key: String,
    val initials: List<String>,
    val isGroup: Boolean
)

fun conversationAvatarSpec(
    name: String,
    address: String,
    groupTitle: String,
    isGroup: Boolean = groupTitle.isNotBlank()
): ConversationAvatarSpec {
    if (!isGroup) {
        return if (name != address) {
            ConversationAvatarSpec(address, listOfNotNull(avatarInitials(name)), false)
        } else {
            ConversationAvatarSpec(address, emptyList(), false)
        }
    }
    // A generated group title is the members' names joined with ", "; a title
    // the user typed is a single name.
    val title = groupTitle.ifBlank { name }
    val members = title.split(", ").map { it.trim() }.filter { it.isNotEmpty() }
    return when {
        members.size > 1 ->
            ConversationAvatarSpec(title, members.take(4).mapNotNull { avatarInitials(it) }, true)
        groupTitle.isNotBlank() ->
            ConversationAvatarSpec(groupTitle, listOfNotNull(avatarInitials(groupTitle)), true)
        name != address ->
            ConversationAvatarSpec(address, listOfNotNull(avatarInitials(name)), false)
        else -> ConversationAvatarSpec(address, emptyList(), false)
    }
}

internal fun conversationIsGroup(groupTitle: String, memberAddresses: List<String>): Boolean =
    groupTitle.isNotBlank() || memberAddresses.size > 1

/**
 * A group paints its members' own pictures when they have one, falling back to
 * their initials: two stacked circles for a pair, a three-circle triangle for a
 * trio (measured on the live list: 26dp circles, top centred, the other two at
 * the bottom corners), and a 2x2 grid from four on. A picture the user chose for
 * the group replaces the whole composite.
 */
@Composable
fun ConversationAvatar(
    name: String,
    address: String,
    groupTitle: String = "",
    size: Dp = 48.dp,
    modifier: Modifier = Modifier,
    photoModel: Any? = null,
    /** The group's members, in the order their names build [name]. */
    memberAddresses: List<String> = emptyList()
) {
    // A 1:1 contact's saved name can contain a comma ("McDonald, Fergus");
    // only a generated group title or more than one member makes it a group.
    val spec = conversationAvatarSpec(
        name,
        address,
        groupTitle,
        isGroup = conversationIsGroup(groupTitle, memberAddresses)
    )
    if (photoModel != null) {
        PersonAvatar(
            spec.key,
            size = size,
            modifier = modifier,
            photoModel = photoModel,
            initials = spec.initials.firstOrNull()
        )
        return
    }
    if (spec.initials.size >= 3) {
        val dot = size * if (spec.initials.size == 3) 0.54f else 0.46f
        val rings = listOf(
            Alignment.TopCenter to 0,
            Alignment.BottomStart to 1,
            Alignment.BottomEnd to 2
        )
        Box(modifier.size(size)) {
            if (spec.initials.size == 3) {
                rings.forEach { (place, index) ->
                    PersonAvatar(
                        groupSlotKey(spec, index, memberAddresses),
                        size = dot,
                        initials = spec.initials[index],
                        modifier = Modifier.align(place)
                    )
                }
            } else {
                listOf(
                    Alignment.TopStart, Alignment.TopEnd,
                    Alignment.BottomStart, Alignment.BottomEnd
                ).forEachIndexed { index, place ->
                    PersonAvatar(
                        groupSlotKey(spec, index, memberAddresses),
                        size = dot,
                        initials = spec.initials[index],
                        modifier = Modifier.align(place)
                    )
                }
            }
        }
    } else if (spec.initials.size == 2) {
        val dot = size * 0.62f
        Box(modifier.size(size)) {
            PersonAvatar(
                groupSlotKey(spec, 0, memberAddresses),
                size = dot,
                initials = spec.initials[0],
                modifier = Modifier.align(Alignment.TopStart)
            )
            PersonAvatar(
                groupSlotKey(spec, 1, memberAddresses),
                size = dot,
                initials = spec.initials[1],
                modifier = Modifier.align(Alignment.BottomEnd)
            )
        }
    } else {
        PersonAvatar(
            spec.key,
            size = size,
            modifier = modifier,
            initials = spec.initials.firstOrNull()
        )
    }
}

/** First letter of a display name, the way Google Messages paints an avatar.
 *  Grapheme-aware: combining marks, ZWJ/flag clusters and supplementary-plane
 *  letters stay whole, and uppercasing uses the caller's locale. */
/**
 * The key one slot of a group's composite avatar draws through: the member's
 * address, so the slot can show that person's own picture and colour.
 *
 * Without a member list it keeps the original name-based keys, so an avatar
 * can never be repainted just because the list was not supplied.
 */
internal fun groupSlotKey(
    spec: ConversationAvatarSpec,
    index: Int,
    memberAddresses: List<String>
): String = memberAddresses.getOrNull(index)
    ?: if (index == 0 && spec.initials.size == 2) spec.key
    else spec.key + spec.initials[index]

/** First letter of a display name, the way Google Messages paints an avatar. */
fun avatarInitials(name: String?): String? =
    BidiText.initials(name)?.takeIf { it.any(Char::isLetter) }

/**
 * The initial's text size for a circle of [size].
 *
 * Built from the circle's pixels rather than its dp value: an avatar is a
 * fixed-size graphic, so raising the system font scale must not grow the letter
 * out of its circle.
 */
internal fun avatarInitialTextSize(size: Dp, density: Density): TextUnit =
    with(density) { (size.toPx() * 0.45f).toSp() }

/**
 * Cap height, in em, above the baseline — about 0.71 for Roboto and the bundled
 * DM Sans/Inter/Figtree/Poppins. Used only by the probe below to turn a baseline
 * into where the letter's ink actually sits.
 */
private const val AVATAR_CAP_HEIGHT_EM = 0.71f

/**
 * Logs where an initial's ink lands inside its circle, in dp from the circle's
 * top.
 *
 * A letter that is vertically off-centre cannot be asserted from a UI dump, and
 * the two-initial group dot is where it used to hide: this is what the avatar
 * regression script reads. The value comes from the measured layout, not from a
 * second copy of the centring rule.
 */
private fun avatarGlyphProbe(
    key: String,
    size: Dp,
    density: Density,
    result: TextLayoutResult
) {
    val circlePx = with(density) { size.toPx() }
    val boxPx = result.size.height.toFloat()
    val topPx = (circlePx - boxPx) / 2f
    val baselinePx = topPx + result.firstBaseline
    val glyphPx = with(density) { avatarInitialTextSize(size, density).toPx() }
    val capCenterDp = (baselinePx - glyphPx * (AVATAR_CAP_HEIGHT_EM / 2f)) / density.density
    android.util.Log.d(
        "AvatarGlyph",
        "key=$key circle=${size.value} box=${boxPx / density.density} cap=$capCenterDp"
    )
}

/** Google-Messages style contact avatar: contact photo if available, else silhouette. */
@Composable
fun PersonAvatar(
    key: String,
    size: Dp = 48.dp,
    modifier: Modifier = Modifier,
    backgroundColor: Color? = null,
    tint: Color? = null,
    /** A contact's initial; Google Messages shows it instead of the silhouette. */
    initials: String? = null,
    /**
     * A picture to draw instead of the contact photo — a group's own image.
     * Coil takes the path; the contact lookup is skipped when it is set.
     */
    photoModel: Any? = null
) {
    val fill = backgroundColor ?: avatarColor(key)
    val glyphTint = tint ?: avatarGlyphInk(MaterialTheme.colorScheme)
    val context = LocalContext.current
    // Seeded from the store, not only the in-process cache: a cold start has a
    // photo URI for every row it resolved before, so the image request starts on
    // the first frame instead of waiting for a Contacts query.
    val contactsRevision = com.anindra.messages.data.ContactPhotoStore.revision
    val stored = remember(key, photoModel, contactsRevision) {
        if (photoModel != null) null else com.anindra.messages.data.ContactPhotoStore.get(context, key)
    }
    val photo by produceState<String?>(initialValue = stored, key, photoModel, contactsRevision) {
        if (photoModel != null) {
            value = null
            return@produceState
        }
        val hit = com.anindra.messages.data.ContactPhotoStore.get(context, key)
        if (hit != null) { value = hit; return@produceState }
        val resolved = withContext(Dispatchers.IO) { resolveContactPhoto(context, key) }
        com.anindra.messages.data.ContactPhotoStore.put(context, key, resolved)
        value = resolved
    }
    Box(
        modifier = modifier
            .size(size)
            .background(fill, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        val version = com.anindra.messages.data.ContactPhotoStore.versionOf(photo)
        val photoUri = com.anindra.messages.data.ContactPhotoStore.uriOf(photo)
        val model = contactPhotoModel(photoModel, photoUri, version, contactsRevision)
        if (model != null) {
            coil3.compose.AsyncImage(
                model = model,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(size).clip(CircleShape)
            )
        } else if (initials != null) {
            val density = LocalDensity.current
            Text(
                text = initials,
                color = glyphTint,
                // titleLarge carries a 28sp line height. Overriding only the
                // font size left the glyph at the bottom of that line box, so a
                // letter on a small group dot sat on the circle's lower edge
                // instead of its centre. Unspecified lets the box hug the
                // glyph; the parent Box centres it.
                style = MaterialTheme.typography.titleLarge.copy(
                    fontSize = avatarInitialTextSize(size, density),
                    lineHeight = TextUnit.Unspecified
                ),
                onTextLayout = { result ->
                    avatarGlyphProbe(key, size, density, result)
                }
            )
        } else {
            Icon(
                painter = painterResource(R.drawable.ic_person_placeholder),
                contentDescription = null,
                tint = glyphTint,
                modifier = Modifier.size(size * 0.62f)
            )
        }
    }
}

/**
 * The owner's own contact card photo, if they set one on the device. Android
 * keeps it on the profile row of the contacts provider, which is a different
 * cursor from a phone-number lookup.
 */
internal fun resolveOwnerPhotoUri(context: Context): String? = try {
    context.contentResolver.query(
        android.provider.ContactsContract.Profile.CONTENT_URI,
        arrayOf(android.provider.ContactsContract.CommonDataKinds.Photo.PHOTO_URI),
        null, null, null
    )?.use { c ->
        if (c.moveToFirst()) c.getString(0)?.ifBlank { null } else null
    }
} catch (_: Exception) {
    null
}

/**
 * The signed-in user's avatar: the device profile picture when there is one,
 * otherwise the themed silhouette it always used. Reading the profile needs
 * READ_CONTACTS, which this app already asks for; without it the query returns
 * nothing and the default is drawn.
 */
@Composable
fun OwnerAvatar(
    size: Dp,
    modifier: Modifier = Modifier,
    backgroundColor: Color = MaterialTheme.colorScheme.primary,
    tint: Color = MaterialTheme.colorScheme.onPrimary
) {
    val context = LocalContext.current
    val store = remember { com.anindra.messages.data.OwnerAvatarStore.forContext(context) }
    val revision = store.revision
    val devicePhoto by produceState<String?>(initialValue = null) {
        value = withContext(Dispatchers.IO) { resolveOwnerPhotoUri(context) }
    }
    // The picked photo wins over the device profile; both fall back to the
    // silhouette, through the one precedence the store owns.
    val uri = remember(revision, devicePhoto) {
        com.anindra.messages.data.OwnerAvatarStore.resolve(
            custom = store.custom(),
            deviceProfile = devicePhoto,
        )
    }
    if (uri != null) {
        coil3.compose.AsyncImage(
            model = uri,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier.size(size).clip(CircleShape)
        )
    } else {
        PersonAvatar(
            stringResource(R.string.conversations_me),
            size = size,
            modifier = modifier,
            backgroundColor = backgroundColor,
            tint = tint
        )
    }
}

private fun resolveContactPhoto(context: Context, number: String): String {
    val now = System.currentTimeMillis()
    // One resolver with the repository's batch (ContactLookup.photoFor), so an
    // avatar composed before it and one resolved by it can never disagree.
    val matched = runCatching {
        com.anindra.messages.data.ContactLookup.photoFor(context, number)
    }.getOrNull()
    return com.anindra.messages.data.ContactPhotoStore.encode(matched?.first, matched?.second, now)
}

/** Small briefcase glyph marking a contact that comes from the work profile. */
@Composable
fun WorkProfileBadge(modifier: Modifier = Modifier) {
    Icon(
        Icons.Rounded.BusinessCenter,
        contentDescription = stringResource(R.string.contact_work_profile),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.size(14.dp)
    )
}

private val zone: ZoneId get() = ZoneId.systemDefault()

private fun zoned(ts: Long): ZonedDateTime = Instant.ofEpochMilli(ts).atZone(zone)

/** Ambient "now" (epoch millis) that advances while a screen is visible, so
 *  relative labels ("Now", "5 min") age instead of freezing at composition. */
val LocalNowTick = compositionLocalOf { System.currentTimeMillis() }

/** conversationId -> body of its earliest pending scheduled message, for the
 *  "Scheduled: …" conversation-list preview. Empty when nothing is queued. */
val LocalScheduledPreview = compositionLocalOf<Map<Long, String>> { emptyMap() }

fun formatListTime(
    ts: Long,
    now: Long = System.currentTimeMillis(),
    ctx: android.content.Context,
    calendar: CalendarSystem = SettingsStore.calendarSystemOf(ctx)
): String {
    if (ts <= 0) return ""
    return when {
        now - ts < 60_000L -> ctx.getString(R.string.time_now)
        now - ts < 3_600_000L -> String.format(ctx.getString(R.string.time_minutes), (now - ts) / 60_000)
        sameDay(ts, now) -> timeOnlyFormatter(is24HourFormat(ctx)).format(zoned(ts))
        isYesterday(ts) -> ctx.getString(R.string.time_yesterday)
        else -> formatDate(ts, listDateStyle(ts, now, calendar), calendar)
    }
}

/** The inbox keeps day+month for this year, but adds the year once it differs. */
internal fun listDateStyle(
    ts: Long,
    now: Long,
    calendar: CalendarSystem,
    zone: ZoneId = ZoneId.systemDefault()
): DateStyle = if (
    displayYear(ts, calendar, zone = zone) == displayYear(now, calendar, zone = zone)
) DateStyle.Day else DateStyle.DayWithYear

fun formatDividerTime(
    ts: Long,
    ctx: android.content.Context,
    calendar: CalendarSystem = SettingsStore.calendarSystemOf(ctx)
): String {
    return when {
        sameDay(ts, System.currentTimeMillis()) -> ctx.getString(R.string.time_today)
        isYesterday(ts) -> ctx.getString(R.string.time_yesterday)
        else -> formatDate(ts, DateStyle.DayWithAbbrevWeekday, calendar)
    }
}

fun formatTimeOnly(ts: Long, is24Hour: Boolean): String =
    timeOnlyFormatter(is24Hour).format(zoned(ts))

private fun epochDay(ts: Long): Long {
    val offset = zone.rules.getOffset(Instant.ofEpochMilli(ts))
    return (ts + offset.totalSeconds * 1000L) / 86400000L
}

fun sameDay(a: Long, b: Long): Boolean = epochDay(a) == epochDay(b)

private fun isYesterday(ts: Long): Boolean =
    epochDay(ts) == epochDay(System.currentTimeMillis()) - 1

@Composable
fun UnreadBadge(count: Int, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(20.dp)
            .background(MaterialTheme.colorScheme.primary, CircleShape)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center
    ) {
        androidx.compose.material3.Text(
            text = count.toString(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimary,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
        )
    }
}

@Composable
fun Modifier.shimmer(): Modifier {
    // one transition shared across the screen, not 40 per-row animations
    val translateAnim = LocalShimmerTranslate.current
    return this.background(
        brush = androidx.compose.ui.graphics.Brush.linearGradient(
            colors = listOf(
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.15f),
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            ),
            start = androidx.compose.ui.geometry.Offset(translateAnim - 300f, 0f),
            end = androidx.compose.ui.geometry.Offset(translateAnim, 0f)
        )
    )
}

/** Provides the single shared shimmer offset for the current composition.
 *  Wrap a screen or list of skeleton rows with this so each row does not start
 *  its own [rememberInfiniteTransition]. */
@Composable
fun ProvideShimmer(content: @Composable () -> Unit) {
    val reduceMotion = LocalReduceMotion.current
    val translateAnim: Float = if (reduceMotion) {
        0f
    } else {
        val transition = androidx.compose.animation.core.rememberInfiniteTransition()
        val anim: Float by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1200f,
            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                animation = motionTween(
                    false,
                    Motion.SHIMMER_DURATION_MS,
                    Motion.emphasized(false)
                ),
                repeatMode = androidx.compose.animation.core.RepeatMode.Restart
            )
        )
        anim
    }
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.runtime.compositionLocalOf { 0f } provides translateAnim,
        content = content
    )
}

private val LocalShimmerTranslate = androidx.compose.runtime.compositionLocalOf { 0f }

@Composable
fun SkeletonConversationRow() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .shimmer()
        )
        Spacer(Modifier.size(14.dp))
        Column(Modifier.weight(1f)) {
            Box(
                Modifier
                    .fillMaxWidth(0.45f)
                    .height(14.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .shimmer()
            )
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier
                    .fillMaxWidth(0.7f)
                    .height(12.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .shimmer()
            )
        }
        Spacer(Modifier.size(12.dp))
        Column(horizontalAlignment = Alignment.End) {
            Box(
                Modifier
                    .width(36.dp)
                    .height(10.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .shimmer()
            )
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .shimmer()
            )
        }
    }
}

/** The style dialog copy paints with: the string's own strong direction on top
 *  of the slot's provided style. A Persian-locale device runs every window RTL
 *  while this app's strings are English (no values-fa yet), and an English
 *  sentence in an RTL paragraph parks its trailing "?" or "." at the visual
 *  start (#345). Logs DialogBidi so the regression scripts can assert the
 *  direction — the paint order itself is invisible to a uiautomator dump. */
internal fun directionalStyle(base: TextStyle, text: String): TextStyle {
    val direction = BidiText.firstStrongDirection(text)
    android.util.Log.d("DialogBidi", "dir=${direction.toTextDirection()} len=${text.length}")
    return base.copy(textDirection = direction.toTextDirection())
}

/** [androidx.compose.material3.Text] for a dialog's title or body: the copy is
 *  painted in its own strong direction, whatever direction the window runs in.
 *  The dialogs whose sentence copy ends in "?", "." or ":" all use this, so a
 *  new dialog has one obvious thing to reach for (#405). */
@Composable
internal fun DialogText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = androidx.compose.material3.LocalTextStyle.current,
    textAlign: androidx.compose.ui.text.style.TextAlign? = null
) {
    androidx.compose.material3.Text(
        text = text,
        modifier = modifier,
        color = color,
        style = directionalStyle(style, text),
        textAlign = textAlign
    )
}

/**
 * The Coil model for an avatar. The fragment carries both the provider's photo
 * id and the store revision, so a contact edit is a new cache key even when the
 * provider keeps the same photo id.
 */
internal fun contactPhotoModel(
    photoModel: Any?,
    uri: String?,
    version: String?,
    revision: Int
): Any? = photoModel ?: uri?.let {
    if (version != null) "$it#v=$version-r$revision" else it
}
