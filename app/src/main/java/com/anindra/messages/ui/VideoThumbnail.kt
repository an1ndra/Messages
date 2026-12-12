package com.anindra.messages.ui

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/**
 * The first frame of an MMS clip, for the bubble's still (#461).
 *
 * The provider hands a clip out as `content://mms/part/<id>` with no file on
 * disk and no thumbnail column, so the frame is decoded once and cached
 * app-wide by [VideoThumbnailCache] — decoding per composition made a chat
 * of clips re-decode every frame on each pass through the list. A part the
 * decoder cannot open (a codec the device lacks) simply yields null and the
 * bubble draws its play badge on the placeholder.
 */
internal object VideoThumbnail {

    /** Cached-by-[VideoThumbnailCache] entry point used by the bubbles. */
    fun frame(context: Context, uri: String): ImageBitmap? =
        VideoThumbnailCache.frame(context, uri)

    /** The actual decode, called at most once per cached URI. */
    fun decode(context: Context, uri: String): ImageBitmap? = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, Uri.parse(uri))
            retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?.asImageBitmap()
        } finally {
            runCatching { retriever.release() }
        }
    }.getOrNull()
}
