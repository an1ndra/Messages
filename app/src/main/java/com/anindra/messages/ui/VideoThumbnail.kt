package com.anindra.messages.ui

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.anindra.messages.voice.MediaDuration
import java.util.concurrent.ConcurrentHashMap

/**
 * The first frame of an MMS clip, for the bubble's still (#461), plus its
 * duration for the media browser's video badges.
 *
 * The provider hands a clip out as `content://mms/part/<id>` with no file on
 * disk and no thumbnail column, so the frame is decoded once and cached
 * app-wide by [VideoThumbnailCache] — decoding per composition made a chat
 * of clips re-decode every frame on each pass through the list. A part the
 * decoder cannot open (a codec the device lacks) simply yields null and the
 * bubble draws its play badge on the placeholder.
 */
internal object VideoThumbnail {

    private val durations = ConcurrentHashMap<String, Long>()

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

    /** Clip length in milliseconds, cached by URI; 0 when unreadable. */
    fun durationMs(context: Context, uri: String): Long =
        durations[uri] ?: runCatching {
            val retriever = MediaMetadataRetriever()
            val fromRetriever = try {
                retriever.setDataSource(context, Uri.parse(uri))
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            } finally {
                runCatching { retriever.release() }
            }
            val measured = if (fromRetriever > 0L) fromRetriever else extractorDurationMs(context, uri)
            if (measured > 0L) {
                measured
            } else {
                MediaDuration.measureBlocking(context.applicationContext, uri).toLong()
            }
        }.getOrDefault(0L).also { durations[uri] = it }

    /** Fallback for devices whose MediaMetadataRetriever is stubbed. */
    private fun extractorDurationMs(context: Context, uri: String): Long {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, Uri.parse(uri), null)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                if (format.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true &&
                    format.containsKey(MediaFormat.KEY_DURATION)
                ) {
                    val us = format.getLong(MediaFormat.KEY_DURATION)
                    if (us > 0L) return us / 1000L
                }
            }
            0L
        } catch (_: Throwable) {
            0L
        } finally {
            runCatching { extractor.release() }
        }
    }

    fun cachedDurationMs(uri: String): Long = durations[uri] ?: 0L
}
