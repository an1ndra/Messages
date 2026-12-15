package com.anindra.messages.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Picking a picture from '+' -> Gallery sent it the instant the picker closed,
 * so it could not be captioned or dropped (#326). The picture now waits in the
 * composer until Send, and the send button lights up for it.
 */
class PendingMediaWiringTest {
    private val chat: String by lazy { locate("ui/ChatScreen.kt") }

    @Test
    fun pickingMediaStagesItInsteadOfSending() {
        assertTrue(
            "a captured photo must be staged, not sent",
            chat.contains("cameraFileUri?.let { pendingMedia.add(it) }"),
        )
        assertTrue(
            "a gallery pick must be staged, not sent",
            chat.contains("accept(uris, AttachKind.IMAGE)") &&
                chat.contains(".forEach { pendingMedia.add(it) }"),
        )
        assertFalse(
            "picking a picture must not send it immediately",
            chat.contains("vm.sendMediaMessage(conversationId, it)"),
        )
    }

    @Test
    fun theGalleryPickersAllowSeveralPhotosInOnePass() {
        assertTrue(
            "the gallery must use the multi-select picker",
            chat.contains("ActivityResultContracts.PickMultipleVisualMedia("), // capped at 10 staged attachments
        )
        assertTrue(
            "the multi-select picker is limited to pictures",
            chat.contains("PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)"),
        )
        // The one single-select picker is the video tile, which needs VideoOnly.
        assertEquals(
            "exactly one single-select visual picker (video)",
            1,
            Regex("""ActivityResultContracts\.PickVisualMedia\(\)""").findAll(chat).count(),
        )
    }

    @Test
    fun theComposerOffersSendWhenAPictureIsWaiting() {
        assertTrue(
            "the composer must be told an attachment is waiting",
            chat.contains("hasAttachments = pendingMedia.isNotEmpty()"),
        )
        assertTrue(
            "the send button must be live for an attachment with no text",
            chat.contains("val ready = canSend(draft, hasAttachments)"),
        )
    }

    @Test
    fun sendPublishesTheStagedPictures() {
        assertTrue(
            "there must be a function that sends the staged media",
            chat.contains("fun sendPendingMedia()"),
        )
        assertTrue(
            "the staged pictures must leave as one album, in one send",
            chat.contains("vm.sendMediaAlbum(conversationId, awaiting, caption)"),
        )
    }

    @Test
    fun eachPictureCanBeRemovedBeforeSending() {
        assertTrue(
            "each staged picture must offer a remove control",
            Regex("pendingMedia\\.forEach[\\s\\S]{0,6000}?pendingMedia\\.remove\\(uri\\)").containsMatchIn(chat),
        )
    }

    @Test
    fun theStagedTraySurvivesASendThatStoredNothing() {
        assertTrue(
            "the clear decision must wait for the album's outcome",
            chat.contains("if (stored == 0) return@sendMediaAlbum"),
        )
        val activity = locate("MainActivity.kt")
        assertTrue(
            "a send that stops before storing must report that it stored nothing",
            activity.contains("return@launch onStored(0)"),
        )
        assertTrue(
            "the rows' existence is the moment the composer may clear",
            activity.contains("onStored(stored.size)"),
        )
    }

    private fun locate(relative: String): String {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            val candidate = File(dir, "app/src/main/java/com/anindra/messages/$relative")
            if (candidate.isFile) return candidate.readText()
            dir = dir.parentFile
        }
        error("could not locate $relative")
    }
}
