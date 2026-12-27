package com.anindra.messages.ui

import com.anindra.messages.data.ConversationAttachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale

/**
 * #669: per-contact attachment gallery. The query carries only images, videos
 * and audio for the conversation, and the card splits them across Sound,
 * Images and Videos tabs with a three-column grid for the visual kinds.
 */
class ContactGalleryTest {

    private val main: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main") }
            .firstOrNull { File(it, "java").isDirectory }
            ?: error("app/src/main not found")
    }

    private fun read(rel: String) = File(main, rel).readText()

    @Test
    fun theGridIsThreeColumnsWide() {
        assertEquals(2, ContactGallery.COLUMNS)
        assertEquals(0, ContactGallery.rows(0))
        assertEquals(1, ContactGallery.rows(1))
        assertEquals(1, ContactGallery.rows(2))
        assertEquals(2, ContactGallery.rows(3))
        assertEquals(4, ContactGallery.rows(7))
        assertEquals(2, ContactGallery.rowCount(7, 0))
        assertEquals(2, ContactGallery.rowCount(7, 1))
        assertEquals(2, ContactGallery.rowCount(7, 2))
        assertEquals(1, ContactGallery.rowCount(7, 3))
        assertEquals(0, ContactGallery.rowCount(7, 4))
        assertEquals(
            listOf(ContactGallery.TAB_VIDEOS, ContactGallery.TAB_IMAGES, ContactGallery.TAB_SOUND),
            ContactGallery.tabOrder
        )
    }

    @Test
    fun theGallerySplitsMediaAcrossSoundImagesAndVideoTabs() {
        val items = listOf(
            ConversationAttachment(1L, "image", "content://1", 10, false),
            ConversationAttachment(2L, "audio", "content://2", 20, false),
            ConversationAttachment(3L, "video", "content://3", 30, true),
            ConversationAttachment(4L, "image", "content://4", 40, false)
        )
        assertEquals(ContactGallery.TAB_SOUND, ContactGallery.tabFor("audio"))
        assertEquals(ContactGallery.TAB_IMAGES, ContactGallery.tabFor("image"))
        assertEquals(ContactGallery.TAB_VIDEOS, ContactGallery.tabFor("video"))
        assertEquals(listOf(2L), ContactGallery.forTab(items, ContactGallery.TAB_SOUND).map { it.messageId })
        assertEquals(listOf(1L, 4L), ContactGallery.forTab(items, ContactGallery.TAB_IMAGES).map { it.messageId })
        assertEquals(listOf(3L), ContactGallery.forTab(items, ContactGallery.TAB_VIDEOS).map { it.messageId })
        assertEquals(
            "a chat with video and pictures opens on Video",
            ContactGallery.TAB_VIDEOS,
            ContactGallery.defaultTab(items)
        )
        assertEquals(
            "an image-only chat opens on Photos",
            ContactGallery.TAB_IMAGES,
            ContactGallery.defaultTab(items.filter { it.mediaType == "image" })
        )
        assertEquals(
            "a video-only chat opens on Videos",
            ContactGallery.TAB_VIDEOS,
            ContactGallery.defaultTab(items.filter { it.mediaType == "video" })
        )
        assertEquals(
            "an audio-only chat opens on Sound",
            ContactGallery.TAB_SOUND,
            ContactGallery.defaultTab(items.filter { it.mediaType == "audio" })
        )
        assertEquals(com.anindra.messages.R.string.contact_media_empty_sound, ContactGallery.emptyLabelRes(ContactGallery.TAB_SOUND))
        assertEquals(com.anindra.messages.R.string.contact_media_empty_images, ContactGallery.emptyLabelRes(ContactGallery.TAB_IMAGES))
        assertEquals(com.anindra.messages.R.string.contact_media_empty_videos, ContactGallery.emptyLabelRes(ContactGallery.TAB_VIDEOS))
    }

    @Test
    fun theRepositoryQueryKeepsMediaOnlyAndSkipsDeletedRows() {
        val repo = read("java/com/anindra/messages/data/Repository.kt")
        val query = repo.substringAfter("fun conversationAttachments(")
            .substringBefore("/** Bookmarks or clears")
        assertTrue(query.contains("deleted_at=0"))
        assertTrue(query.contains("locked=0"))
        assertTrue(query.contains("media_type IN ('image','video','audio')"))
        assertTrue(query.contains("media_uri != ''"))
        assertTrue(query.contains("ORDER BY timestamp DESC, id DESC"))
        val activity = read("java/com/anindra/messages/MainActivity.kt")
        assertTrue(activity.contains("fun conversationAttachments("))
    }

    @Test
    fun contactDetailsShowsTheGalleryAndViewers() {
        val screen = read("java/com/anindra/messages/ui/ContactDetailsScreen.kt")
        assertTrue(screen.contains("vm.conversationAttachments(conversationId)"))
        assertTrue(screen.contains("vm.settings.mmsEnabled"))
        val block = screen.substringAfter("if (mmsEnabled && attachments.isNotEmpty())")
            .substringBefore("Spacer(Modifier.height(32.dp))")
        assertTrue(block.contains("ContactImagesCard("))
        assertTrue(block.contains("onOpenAll = {"))
        assertTrue(block.contains("mediaBrowserTab = null"))
        assertFalse("details should show the GM Images card, not the tabbed grid", block.contains("ContactMediaGrid("))
        assertTrue(screen.contains("contact_media_title"))
        assertTrue(screen.contains("TopAppBar("))
        assertTrue(screen.contains("ContactMediaGrid("))
        assertTrue(screen.contains("ImagePreview("))
        assertTrue(screen.contains("VideoPlayerDialog("))
        assertTrue(
            "media-browser viewers must close the browser dialog first",
            Regex("""showMediaBrowser = false[\s\S]{0,320}?previewAttachment = attachment""")
                .containsMatchIn(screen)
        )
        val grid = read("java/com/anindra/messages/ui/ContactGallery.kt")
        val card = grid.substringAfter("internal fun ContactImagesCard(")
            .substringBefore("internal fun ContactMediaTabs(")
        assertTrue(card.contains("R.string.contact_media_title"))
        assertFalse(card.contains("R.string.contact_media_images"))
        assertTrue(grid.contains("LazyRow("))
        assertTrue(card.contains("ContactMediaTile("))
        assertTrue(grid.contains("RoundedCornerShape(20.dp)"))
        assertTrue(grid.contains("R.string.contact_gallery_tab_video"))
        assertTrue(grid.contains("R.string.contact_gallery_tab_photos"))
        assertTrue(grid.contains("R.string.contact_gallery_tab_audio"))
        assertTrue(grid.contains("Icons.Filled.Videocam"))
        assertTrue(grid.contains("Icons.Outlined.Videocam"))
        assertTrue(grid.contains("selectable("))
        assertTrue(grid.contains("motionSpring("))
        assertTrue(grid.contains("graphicsLayer"))
        assertTrue(grid.contains("RoundedCornerShape(24.dp)"))
        assertTrue(grid.contains("height(42.dp)"))
        assertTrue(grid.contains("modifier = Modifier.size(20.dp)"))
        assertTrue(screen.contains("reopenMediaBrowserAfterPreview = true"))
        assertTrue(
            "closing a viewer from Media returns to the Media browser",
            Regex("""reopenMediaBrowserAfterPreview[\s\S]{0,220}?showMediaBrowser = true""")
                .containsMatchIn(screen)
        )
        assertTrue(grid.contains("initialTab: Int? = null"))
        assertTrue(grid.contains("onTabSelected: (Int) -> Unit = {}"))
        assertTrue(grid.contains("AnimatedContent("))
        assertTrue(grid.contains("slideInHorizontally("))
        assertTrue(grid.contains("LocalReduceMotion"))
        assertTrue(grid.contains("Icons.Filled.Audiotrack"))
        assertTrue(grid.contains("Icons.Filled.Image"))
        assertTrue(grid.contains("Icons.Filled.Videocam"))
        assertTrue(grid.contains("cs.primary"))
        assertTrue(grid.contains("cs.surfaceContainerLow"))
        assertTrue(grid.contains("VoicePlayback.toggle(context, attachment.mediaUri)"))
        assertTrue(grid.contains("VoiceWaveform.peaks("))
        assertTrue(grid.contains("VideoThumbnail.frame(context, attachment.mediaUri)"))
        assertTrue(grid.contains("contact_media_empty_"))
    }

    @Test
    fun everyLocaleHasTheMediaHeadingTabsAndEmptyStates() {
        val base = File(main, "res/values/strings_contact.xml").readText()
        assertTrue(base.contains("<string name=\"contact_media_title\">Media</string>"))
        val keys = listOf(
            "contact_media_title",
            "contact_media_sound",
            "contact_media_images",
            "contact_media_videos",
            "contact_gallery_tab_video",
            "contact_gallery_tab_photos",
            "contact_gallery_tab_audio",
            "contact_media_empty_sound",
            "contact_media_empty_images",
            "contact_media_empty_videos"
        )
        File(main, "res").listFiles { f -> f.isDirectory && f.name.startsWith("values-") }
            .orEmpty()
            .forEach { dir ->
                val file = File(dir, "strings_contact.xml")
                if (!file.isFile) return@forEach
                keys.forEach { key ->
                    assertTrue("${dir.name} is missing $key", file.readText().contains("name=\"$key\""))
                }
            }
    }

    @Test
    fun theMediaBrowserRailLabelsMatchHeadersAndRows() {
        val zone = ZoneId.of("UTC")
        val today = LocalDate.of(2026, 12, 28)
        val yesterday = today.minusDays(1)
        fun item(id: Long, type: String, day: LocalDate, hour: Int) =
            ConversationAttachment(
                id, type, "content://$id",
                day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli(), false
            )
        val images = MediaDateGroups.group(
            listOf(
                item(1L, "image", today, 8),
                item(2L, "image", today, 9),
                item(3L, "image", today, 10),
                item(4L, "image", yesterday, 8)
            ),
            zone
        )
        assertEquals(
            listOf("today", "today", "today", "yesterday", "yesterday"),
            ContactGallery.railLabels(images, ContactGallery.TAB_IMAGES) {
                if (it == today) "today" else "yesterday"
            }
        )
        val audio = MediaDateGroups.group(
            listOf(
                item(5L, "audio", today, 8),
                item(6L, "audio", today, 9),
                item(7L, "audio", yesterday, 8)
            ),
            zone
        )
        assertEquals(
            listOf("today", "today", "today", "yesterday", "yesterday"),
            ContactGallery.railLabels(audio, ContactGallery.TAB_SOUND) {
                if (it == today) "today" else "yesterday"
            }
        )
        val grid = read("java/com/anindra/messages/ui/ContactGallery.kt")
        assertTrue(grid.contains("FastScrollRail("))
        assertTrue(grid.contains("labelForIndex = {"))
        assertTrue(grid.contains("modifier = Modifier.align(Alignment.CenterEnd)"))
        assertTrue(grid.contains("start = FastScrollRailSpec.TOUCH_WIDTH"))
        assertTrue(grid.contains("end = FastScrollRailSpec.TOUCH_WIDTH"))
    }

    @Test
    fun mediaIsGroupedByLocalDayNewestFirstWithPlainDateLabels() {
        val zone = ZoneId.of("UTC")
        val today = LocalDate.of(2024, 12, 18)
        val yesterday = today.minusDays(1)
        val older = today.minusDays(3)
        fun ts(day: LocalDate, hour: Int) =
            day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
        fun item(id: Long, day: LocalDate, hour: Int) =
            ConversationAttachment(id, "image", "content://$id", ts(day, hour), false)

        val groups = MediaDateGroups.group(
            listOf(
                item(4L, older, 9),
                item(1L, today, 8),
                item(2L, today, 12),
                item(3L, yesterday, 18)
            ),
            zone
        )
        assertEquals(listOf(today, yesterday, older), groups.map { it.day })
        assertEquals(listOf(2L, 1L), groups[0].items.map { it.messageId })
        assertEquals(listOf(3L), groups[1].items.map { it.messageId })
        assertEquals(listOf(4L), groups[2].items.map { it.messageId })

        val label: (LocalDate, LocalDate) -> String = { day, todayDay ->
            MediaDateGroups.label(
                day,
                todayDay,
                todayDay.minusDays(1),
                "Today",
                "Yesterday"
            ) { "December ${it.dayOfMonth}" }
        }
        assertEquals("Today", label(today, today))
        assertEquals("Yesterday", label(yesterday, today))
        assertEquals("December 15", label(older, today))
    }

    @Test
    fun mediaTimesFollowTheTwelveOrTwentyFourHourSetting() {
        val zone = ZoneOffset.UTC
        val ts = LocalDate.of(2024, 12, 18)
            .atTime(9, 42)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
        assertEquals("9:42 AM", MediaDateGroups.timeLabel(ts, false, zone, Locale.US))
        assertEquals("09:42", MediaDateGroups.timeLabel(ts, true, zone, Locale.US))
    }

    @Test
    fun theMediaBrowserUsesDateSectionsStickyHeadersAndBadges() {
        val grid = read("java/com/anindra/messages/ui/ContactGallery.kt")
        assertTrue(grid.contains("MediaDayGroup("))
        assertTrue(grid.contains("MediaDateGroups.group("))
        assertTrue(grid.contains("LazyColumn("))
        assertTrue(grid.contains("stickyHeader("))
        assertTrue(grid.contains("MediaDateHeader("))
        assertTrue(grid.contains("MaterialTheme.typography.titleSmall"))
        assertTrue(grid.contains("fontWeight = FontWeight.Bold"))
        assertTrue("sticky date headers share the top bar background", grid.contains("background(cs.background)"))
        assertTrue(grid.contains("DateStyle.DayLong"))
        assertTrue(grid.contains("is24HourFormat(context)"))
        assertTrue(grid.contains("badgeText: String? = null"))
        assertTrue(grid.contains("cs.surfaceContainerHighest.copy(alpha = 0.8f)"))
        assertTrue(grid.contains("RoundedCornerShape(10.dp)"))
        assertTrue(grid.contains("VoiceNotePolicy.label(durationMs)"))
        assertFalse("audio rows keep the original title-less MMS layout", grid.contains("attachment.caption"))
        assertTrue(grid.contains("cs.onSurfaceVariant"))
        assertTrue(grid.contains("height(56.dp)"))
        assertTrue(grid.contains("RoundedCornerShape(24.dp)"))
        val screen = read("java/com/anindra/messages/ui/ContactDetailsScreen.kt")
        assertTrue(screen.contains("TopAppBar("))
        assertTrue(screen.contains("contact_media_title"))
        assertTrue(screen.contains("containerColor = cs.background"))
        val playback = read("java/com/anindra/messages/voice/VoicePlayback.kt")
        assertTrue("audio duration falls back to MediaExtractor when retriever is stubbed", playback.contains("extractorDurationMs"))
        assertTrue(playback.contains("MediaFormat.KEY_DURATION"))
        val thumbnail = read("java/com/anindra/messages/ui/VideoThumbnail.kt")
        assertTrue("video duration falls back to MediaExtractor when retriever is stubbed", thumbnail.contains("extractorDurationMs"))
        assertTrue("video duration falls back to the byte parser when extractors are stubbed", thumbnail.contains("MediaDuration.measureBlocking"))
    }


    @Test
    fun oldMediaKeepsItsYearInTheSectionLabel() {
        val today = LocalDate.of(2026, 12, 23)
        assertEquals(DateStyle.DayLong, MediaDateGroups.sectionStyle(LocalDate.of(2026, 12, 18), today))
        assertEquals(DateStyle.DayWithYear, MediaDateGroups.sectionStyle(LocalDate.of(2024, 12, 18), today))

        val zone = ZoneId.of("UTC")
        val old2024 = ConversationAttachment(
            1L, "image", "content://old", LocalDate.of(2024, 12, 18)
                .atTime(9, 42).atZone(zone).toInstant().toEpochMilli(), false
        )
        val current = ConversationAttachment(2L, "image", "content://new", 0L, false)
        val groups = MediaDateGroups.group(listOf(old2024, current), zone)
        assertEquals(listOf(LocalDate.of(2024, 12, 18), LocalDate.of(1970, 1, 1)), groups.map { it.day })
        assertEquals("9:42 AM", MediaDateGroups.timeLabel(old2024.timestamp, false, zone, Locale.US))
        assertEquals("09:42", MediaDateGroups.timeLabel(old2024.timestamp, true, zone, Locale.US))
    }

}
