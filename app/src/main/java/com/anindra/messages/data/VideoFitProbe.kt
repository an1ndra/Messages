package com.anindra.messages.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.anindra.messages.sms.MmsTrace
import java.io.File

/**
 * Pre-flight for an outgoing clip: is this video already small enough to send
 * as it is, before anybody reads it whole into memory?
 *
 * There is no transcode path that reliably shrinks a clip under a carrier cap
 * — the raw fitter passes bytes through, so an oversized video can only ever
 * fail at the cap, after the whole file has been read and copied. Probing
 * first turns that into a clear, named refusal up front: the size and
 * duration are measured from the container (and the picker's own size
 * column), and [verdict] says which limit failed instead of a bare "failed".
 *
 * The verdict arithmetic is pure so it is pinned by unit tests; [probe] is
 * the only part that touches the platform.
 */
object VideoFitProbe {
    private const val TAG = "VideoFit"

    /** Why a clip will not go out as-is; [code] is the spelling diagnostics use. */
    enum class Reason(val code: String) {
        OK("ok"),
        UNREADABLE("video_unreadable"),
        NO_BUDGET("no_budget"),

        /** Documented byte size over the carrier budget — the clear-error case. */
        TOO_LARGE_BYTES("video_over_budget"),

        /** Longer than any MMS clip has a right to be, however it is encoded. */
        TOO_LONG("video_too_long"),
    }

    /** What the probe measured. Zeroes mean "the container did not say". */
    data class Facts(
        val sizeBytes: Long = 0L,
        val durationMs: Long = 0L,
        val width: Int = 0,
        val height: Int = 0,
    )

    data class Verdict(val facts: Facts, val reason: Reason) {
        /** True when the clip may be read and handed to the raw fitter. */
        val fits: Boolean get() = reason == Reason.OK

        /** The reason code for logs, with the measured facts beside it. */
        fun describe(): String =
            "${reason.code} size=${facts.sizeBytes}B duration=${facts.durationMs}ms " +
                "${facts.width}x${facts.height}"
    }

    /**
     * The longest clip an unattended send will attempt. A five-minute video
     * that somehow fits a carrier cap byte-for-byte is a slideshow at a
     * handful of bytes per frame, not a video anyone meant to send; the cap
     * is generous for real MMS clips (which are seconds long) and only stops
     * the pathological case.
     */
    const val DEFAULT_MAX_DURATION_MS = 180_000L

    /**
     * Decides [facts] against [budgetBytes]. A clip whose size is unknown
     * (the retriever could not say and the picker gave no column) is not
     * passed on faith: with nothing measured at all it is [Reason.UNREADABLE],
     * and a known duration over [maxDurationMs] is refused even when the
     * bytes fit.
     */
    fun verdict(
        facts: Facts,
        budgetBytes: Long,
        maxDurationMs: Long = DEFAULT_MAX_DURATION_MS,
    ): Reason = when {
        budgetBytes <= 0L -> Reason.NO_BUDGET
        facts.sizeBytes > budgetBytes -> Reason.TOO_LARGE_BYTES
        facts.durationMs > maxDurationMs -> Reason.TOO_LONG
        facts.sizeBytes <= 0L && facts.durationMs <= 0L && facts.width <= 0 -> Reason.UNREADABLE
        else -> Reason.OK
    }

    /**
     * Measures [uri] without reading its bytes: the duration and dimensions
     * from [MediaMetadataRetriever], the byte size from the resolver's size
     * column (or the file itself for a `file:` URI). Never throws — an
     * unmeasurable clip comes back [Reason.UNREADABLE] with zeroed facts.
     */
    fun probe(
        context: Context,
        uri: Uri,
        budgetBytes: Long,
        maxDurationMs: Long = DEFAULT_MAX_DURATION_MS,
    ): Verdict {
        val app = context.applicationContext
        val size = runCatching { declaredSize(app, uri) }.getOrDefault(0L)
        var durationMs = 0L
        var width = 0
        var height = 0
        runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(app, uri)
                durationMs = retriever.extractMetadata(METADATA_DURATION_MS)
                    ?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    ?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            } finally {
                runCatching { retriever.release() }
            }
        }.onFailure { throwable ->
            MmsTrace.w(TAG, "could not probe $uri: ${throwable.message}")
        }
        val facts = Facts(sizeBytes = size, durationMs = durationMs, width = width, height = height)
        val verdict = Verdict(facts, verdict(facts, budgetBytes, maxDurationMs))
        if (!verdict.fits) {
            MmsTrace.w(TAG, "video pre-flight refused $uri: ${verdict.describe()} budget=${budgetBytes}B")
        }
        return verdict
    }

    private fun declaredSize(context: Context, uri: Uri): Long {
        if (uri.scheme == "file") {
            return runCatching { uri.path?.let { File(it).length() } ?: 0L }.getOrDefault(0L)
        }
        var size = 0L
        runCatching {
            context.contentResolver.query(
                uri, arrayOf(OpenableColumns.SIZE), null, null, null,
            )?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) size = cursor.getLong(0)
            }
        }
        return size.coerceAtLeast(0L)
    }

    // METADATA_KEY_DURATION is a duration in milliseconds; spelled via the
    // constant so the call above stays readable next to the width/height keys.
    private const val METADATA_DURATION_MS = MediaMetadataRetriever.METADATA_KEY_DURATION
}
