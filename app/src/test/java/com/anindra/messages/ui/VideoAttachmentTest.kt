package com.anindra.messages.ui

import com.anindra.messages.data.MmsSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A clip can be sent, not only received.
 *
 * The transport already had a video kind: receiving stores `video`, the bubble
 * plays it, and saving writes it to Movies. What was missing was the way in —
 * a Video tile in the attach tray and a picker limited to clips — plus a
 * composer thumbnail that does not try to decode a frame.
 */
class VideoAttachmentTest {

    private val chat: String by lazy {
        val app = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app") }
            .firstOrNull { File(it, "src").isDirectory }
            ?: error("app/src not found")
        File(app, "src/main/java/com/anindra/messages/ui/ChatScreen.kt").readText()
    }

    @Test
    fun theTrayOffersVideo() {
        val tray = chat.substringAfter("AttachTray(")
        assertTrue("the tray must offer a Video tile", tray.contains("R.string.chat_media_video"))
        assertTrue("with its own icon", tray.contains("Icons.Rounded.Videocam"))
    }

    @Test
    fun videoIsPickedThroughThePhotoPickerLimitedToClips() {
        assertTrue(
            "the picker has to be limited to video",
            chat.contains("PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)")
        )
    }

    @Test
    fun thePickedClipJoinsTheComposerTray() {
        val launcher = chat.substringAfter("val videoLauncher").substringBefore("val audioLauncher")
        assertTrue(
            "the uri is added to the pending media tray",
            launcher.contains("pendingMedia.add(it)")
        )
        assertTrue(
            "a clip is checked against the tile before it is staged",
            launcher.contains("AttachKind.VIDEO")
        )
        assertTrue(
            "a clip cannot be decoded as a picture, so the tray draws a play tile",
            chat.contains("R.string.chat_media_video") && chat.contains("Icons.Rounded.PlayArrow")
        )
    }

    @Test
    fun theTransportKeepsVideoAsItsOwnKind() {
        assertEquals("video", MmsSupport.mediaKind("video/mp4"))
        assertEquals("video", MmsSupport.mediaKind("video/3gpp"))
        assertEquals("Video", MmsSupport.previewFor("video"))
        // A clip keeps the MIME its part was written with; null means "as-is".
        assertNull(MmsSupport.outgoingMime("video"))
    }
}
