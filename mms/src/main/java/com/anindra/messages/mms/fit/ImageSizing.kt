package com.anindra.messages.mms.fit

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Scales an attachment down to the dimensions the carrier advertises.
 *
 * Carriers reject an image wider or taller than their configured maximum, and
 * doing nothing produces a send failure the user cannot act on. A non-positive
 * bound means "unbounded", matching a carrier that omits the key.
 */
object ImageSizing {
    data class Size(val width: Int, val height: Int)

    /**
     * @return the resized dimensions, or null when the image already fits, cannot
     *   be measured, or both bounds are unbounded.
     */
    fun fitWithin(width: Int, height: Int, maxWidth: Int, maxHeight: Int): Size? {
        if (width <= 0 || height <= 0) return null
        val boundedWidth = maxWidth > 0
        val boundedHeight = maxHeight > 0
        if (!boundedWidth && !boundedHeight) return null

        var scale = 1.0
        if (boundedWidth) scale = min(scale, maxWidth.toDouble() / width)
        if (boundedHeight) scale = min(scale, maxHeight.toDouble() / height)
        if (scale >= 1.0) return null

        // Rounding an extreme aspect ratio can reach 0 on one axis, which yields an
        // undecodable bitmap, so clamp to at least one pixel.
        return Size(
            max(1, (width * scale).roundToInt()),
            max(1, (height * scale).roundToInt()),
        )
    }

    /**
     * Power-of-two subsampling that still leaves the decode at or above [target],
     * so the final resize is a cheap scale rather than a full-size realloc. Purely
     * a decode optimisation — the caller scales to [target] either way.
     */
    fun sampleSize(width: Int, height: Int, target: Size?): Int {
        if (target == null || width <= 0 || height <= 0) return 1
        var sample = 1
        while (width / (sample * 2) >= target.width && height / (sample * 2) >= target.height) {
            sample *= 2
        }
        return sample
    }

    /**
     * The correction an EXIF orientation asks for, as rotation plus flips.
     *
     * [orientation] is the raw `EXIF` value (1..8, mirroring
     * `android.media.ExifInterface.ORIENTATION_*`): 1 normal, 2 flip
     * horizontal, 3 rotate 180, 4 flip vertical, 5 transpose, 6 rotate 90 CW,
     * 7 transverse, 8 rotate 270 CW. Anything else — including a missing tag —
     * is the identity. Pure so the mapping is pinned without a decoder.
     */
    data class ExifTransform(
        val degreesClockwise: Int = 0,
        val flipHorizontal: Boolean = false,
        val flipVertical: Boolean = false,
    ) {
        val isIdentity: Boolean
            get() = degreesClockwise == 0 && !flipHorizontal && !flipVertical

        /** A quarter turn swaps the axes, so the effective dimensions swap too. */
        val swapsAxes: Boolean get() = degreesClockwise % 180 != 0
    }

    fun exifTransform(orientation: Int): ExifTransform = when (orientation) {
        2 -> ExifTransform(flipHorizontal = true)
        3 -> ExifTransform(degreesClockwise = 180)
        4 -> ExifTransform(flipVertical = true)
        5 -> ExifTransform(degreesClockwise = 90, flipHorizontal = true)
        6 -> ExifTransform(degreesClockwise = 90)
        7 -> ExifTransform(degreesClockwise = 270, flipHorizontal = true)
        8 -> ExifTransform(degreesClockwise = 270)
        else -> ExifTransform()
    }

    /** [width]x[height] as the picture is meant to be seen, EXIF applied. */
    fun orientedSize(width: Int, height: Int, transform: ExifTransform): Size =
        if (transform.swapsAxes) Size(height, width) else Size(width, height)
}
