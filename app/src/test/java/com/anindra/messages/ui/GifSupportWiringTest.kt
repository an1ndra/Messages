package com.anindra.messages.ui

import com.anindra.messages.data.MmsSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * GIFs are decoded through Coil's animated decoder on the shared app loader,
 * so chat thumbnails, the image preview, the album/gallery and staged tray all
 * animate instead of painting only the first frame.
 */
class GifSupportWiringTest {

    private val root: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "gradle/libs.versions.toml").isFile }
            ?: error("repo root not found")
    }

    private fun file(rel: String): String = File(root, rel).readText()

    @Test
    fun theSharedImageLoaderRegistersAnimatedImageDecoding() {
        val application = file("app/src/main/java/com/anindra/messages/MessagesApplication.kt")
        assertTrue(
            "the shared Coil loader must register the animated decoder",
            application.contains("coil3.gif.AnimatedImageDecoder.Factory()")
        )
        assertTrue(
            "libs.versions.toml must declare coil-gif",
            file("gradle/libs.versions.toml").contains("coil-gif")
        )
        assertTrue(
            "the app must depend on coil-gif",
            file("app/build.gradle.kts").contains("libs.coil.gif")
        )
        assertTrue(
            "decoded animated drawables must be distinguishable in diagnostics/logcat",
            application.contains("GifSupport") &&
                application.contains("AnimatedImageDrawable")
        )
    }

    @Test
    fun gifMimeRemainsAnImageAndKeepsItsExtensionOnSave() {
        assertEquals("image/gif", MmsSupport.canonicalMime("IMAGE/GIF; name=anim.gif"))
        assertEquals("image", MmsSupport.mediaKind("image/gif"))
        assertEquals("image/gif", MmsSupport.defaultAttachmentMime("image/gif", "content://media/1"))
        assertTrue(MmsSupport.isImage("image/gif"))
        assertEquals(
            "gif",
            MmsSupport.mimeForSavedAttachment("content://mms/part/1", "image/gif")
                .substringAfter('/')
        )
    }

    @Test
    fun chatBubbleAndPreviewBothUseTheSharedCoilLoader() {
        val chat = file("app/src/main/java/com/anindra/messages/ui/ChatScreen.kt")
        val bubble = chat.substringAfter("internal fun ImageBubble(")
            .substringBefore("\n}\n")
        assertTrue(bubble.isNotBlank())
        val preview = chat.substringAfter("internal fun ImagePreview(")
            .substringBefore("/** One round control")
        assertTrue(preview.isNotBlank())
        assertTrue(
            "ImageBubble must render through Coil AsyncImage so the animated decoder applies",
            bubble.contains("coil3.compose.AsyncImage(")
        )
        assertTrue(
            "ImagePreview must render through Coil AsyncImage so the animated decoder applies",
            preview.contains("coil3.compose.AsyncImage(")
        )
        assertTrue(
            "staged attachment previews must also render through Coil AsyncImage",
            chat.substringAfter("if (pendingMedia.isNotEmpty())")
                .substringBefore("val chatAddress = convo?.address")
                .contains("coil3.compose.AsyncImage(")
        )
        val gallery = file("app/src/main/java/com/anindra/messages/ui/ContactGallery.kt")
        val tile = gallery.substringAfter("internal fun ContactMediaTile(")
            .substringBefore("internal fun ContactVoiceRow(")
        assertTrue(
            "the contact Media card and Photos tab tile must use the shared Coil loader",
            tile.contains("AsyncImage(")
        )
    }
}
