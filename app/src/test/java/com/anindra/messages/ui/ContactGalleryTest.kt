package com.anindra.messages.ui

import com.anindra.messages.data.ConversationAttachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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
}
