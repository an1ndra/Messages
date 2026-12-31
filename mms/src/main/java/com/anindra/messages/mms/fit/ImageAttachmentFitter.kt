package com.anindra.messages.mms.fit

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import com.anindra.messages.mms.pdu.ContentTypes
import com.anindra.messages.mms.spi.AttachmentFitter
import com.anindra.messages.mms.spi.FitOutcome
import com.anindra.messages.mms.spi.FitRequest
import com.anindra.messages.mms.spi.TooLargeReason
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.max

/**
 * Fits an image attachment to the carrier's size and dimension limits.
 *
 * Downscale and re-encode happen together because either alone is insufficient:
 * shrinking dimensions does not guarantee the byte count falls under the cap, and
 * lowering quality cannot rescue dimensions the carrier rejects outright.
 *
 * Which of the two binds depends on what the carrier actually said. When it
 * declared image bounds they are a hard limit and the picture is resized to
 * them. When it declared nothing, the 640x480 in [FitRequest] is a guess, and
 * obeying it is what made every photo arrive soft — so the bytes are the only
 * limit and the search spends quality first, resolution last.
 *
 * Two kinds dodge the JPEG re-encode where they can: an animated GIF within
 * budget passes through untouched (decoding it would keep one frame), and a
 * PNG is flattened onto white first (JPEG has no alpha, so transparency would
 * encode black). EXIF orientation is applied to the decode either way, so a
 * sideways phone photo is measured and sent the way it was framed.
 */
class ImageAttachmentFitter(
    private val qualities: IntArray = DEFAULT_QUALITIES,
    private val firstQualities: IntArray = FIRST_QUALITIES,
    private val sizeSteps: DoubleArray = SIZE_STEPS,
) : AttachmentFitter {

    override fun fit(request: FitRequest): FitOutcome {
        if (request.budgetBytes <= 0) return FitOutcome.TooLarge(TooLargeReason.NO_BUDGET)

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(request.bytes, 0, request.bytes.size, bounds)
        val sourceWidth = bounds.outWidth
        val sourceHeight = bounds.outHeight
        if (sourceWidth <= 0 || sourceHeight <= 0) return FitOutcome.Unreadable

        // An animated GIF that already fits the byte budget goes out as itself.
        // Decoding it here kept only the first frame and re-encoded that still
        // as JPEG, so the sender's animation silently became a photograph; a
        // GIF over budget falls through to that still path rather than being
        // sent at a size the carrier will refuse.
        if (isGif(request, bounds.outMimeType) &&
            gifPassesThrough(
                request.bytes.size, request.budgetBytes,
                withinReportedLimits(sourceWidth, sourceHeight, request),
            )
        ) {
            return FitOutcome.Fitted(
                bytes = request.bytes,
                mimeType = GIF,
                width = sourceWidth,
                height = sourceHeight,
            )
        }

        // EXIF orientation describes the stored pixels, not the picture: a
        // portrait phone photo is stored landscape with a rotate tag. Sizing
        // and encoding from the stored shape shipped sideways pictures (and
        // capped the long edge against the wrong axis), so measure the
        // oriented shape and rotate the decode to match before scaling.
        val transform = exifTransformOf(request.bytes)
        val oriented = ImageSizing.orientedSize(sourceWidth, sourceHeight, transform)

        val cap = if (request.dimensionLimitsReported) {
            ImageSizing.fitWithin(
                oriented.width, oriented.height, request.maxImageWidth, request.maxImageHeight,
            )
        } else {
            ImageSizing.fitWithin(oriented.width, oriented.height, MAX_UNREPORTED_EDGE, MAX_UNREPORTED_EDGE)
        }
        val startWidth = cap?.width ?: oriented.width
        val startHeight = cap?.height ?: oriented.height
        // Sampling happens in stored space, so the target is the cap swapped
        // back when the correction is a quarter turn.
        val storedCap = cap?.let {
            if (transform.swapsAxes) ImageSizing.Size(it.height, it.width) else it
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = ImageSizing.sampleSize(sourceWidth, sourceHeight, storedCap)
        }
        val decodedStored = BitmapFactory.decodeByteArray(request.bytes, 0, request.bytes.size, options)
            ?: return FitOutcome.Unreadable
        val orientedBitmap = applyTransform(decodedStored, transform)
        if (orientedBitmap !== decodedStored) decodedStored.recycle()
        // A PNG's transparency has nowhere to go in JPEG: without compositing
        // it encodes black. White is what every gallery shows behind a
        // transparent picture, so flatten onto that.
        val decoded = if (isPng(request, bounds.outMimeType) && orientedBitmap.hasAlpha()) {
            compositeOnWhite(orientedBitmap).also {
                if (it !== orientedBitmap) orientedBitmap.recycle()
            }
        } else {
            orientedBitmap
        }

        var current: Bitmap? = null
        var currentWidth = -1
        var currentHeight = -1
        return try {
            for ((width, height, quality) in searchPlan(startWidth, startHeight, sizeSteps, firstQualities, qualities)) {
                // Consecutive steps usually share a size after rounding; rescaling
                // for each quality would allocate the same bitmap twice.
                val candidate = if (decoded.width == width && decoded.height == height) {
                    decoded
                } else if (currentWidth == width && currentHeight == height && current != null) {
                    current!!
                } else {
                    current?.recycle()
                    Bitmap.createScaledBitmap(decoded, width, height, true).also {
                        current = it
                        currentWidth = width
                        currentHeight = height
                    }
                }
                val out = ByteArrayOutputStream()
                if (!candidate.compress(Bitmap.CompressFormat.JPEG, quality, out)) {
                    return FitOutcome.Unreadable
                }
                if (out.size().toLong() <= request.budgetBytes) {
                    // Downscaling may have turned a PNG or WebP into a JPEG, so the
                    // part has to be typed from the bytes actually being sent.
                    return FitOutcome.Fitted(
                        bytes = out.toByteArray(),
                        mimeType = JPEG,
                        width = candidate.width,
                        height = candidate.height,
                    )
                }
            }
            FitOutcome.TooLarge(TooLargeReason.IMAGE_SEARCH_EXHAUSTED)
        } finally {
            current?.recycle()
            decoded.recycle()
        }
    }

    private fun isGif(request: FitRequest, decodedMime: String?): Boolean =
        isGifMime(request.mimeType) || isGifMime(decodedMime)

    private fun isPng(request: FitRequest, decodedMime: String?): Boolean =
        isPngMime(request.mimeType) || isPngMime(decodedMime)

    /** Reported carrier bounds, when there are any; an unreported cap cannot
     *  be what stops a GIF passing through, only the byte budget can. */
    private fun withinReportedLimits(width: Int, height: Int, request: FitRequest): Boolean {
        if (!request.dimensionLimitsReported) return true
        val maxW = request.maxImageWidth
        val maxH = request.maxImageHeight
        return (maxW <= 0 || width <= maxW) && (maxH <= 0 || height <= maxH)
    }

    private fun exifTransformOf(bytes: ByteArray): ImageSizing.ExifTransform {
        val orientation = runCatching {
            ExifInterface(ByteArrayInputStream(bytes))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        return ImageSizing.exifTransform(orientation)
    }

    private fun applyTransform(source: Bitmap, transform: ImageSizing.ExifTransform): Bitmap {
        if (transform.isIdentity) return source
        val matrix = Matrix()
        if (transform.flipHorizontal) matrix.postScale(-1f, 1f)
        if (transform.flipVertical) matrix.postScale(1f, -1f)
        if (transform.degreesClockwise != 0) {
            matrix.postRotate(transform.degreesClockwise.toFloat())
        }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    /** The same pixels on opaque white, so no transparent texel survives into JPEG. */
    private fun compositeOnWhite(source: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(android.graphics.Color.WHITE)
        canvas.drawBitmap(source, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    companion object {
        const val JPEG = "image/jpeg"
        const val GIF = "image/gif"
        const val PNG = "image/png"

        /** Whether a declared or decoded type is a GIF. Pure, for the tests. */
        fun isGifMime(mimeType: String?): Boolean =
            mimeType?.let(ContentTypes::normalize) == GIF

        /** Whether a declared or decoded type is a PNG (the alpha case). Pure. */
        fun isPngMime(mimeType: String?): Boolean =
            mimeType?.let(ContentTypes::normalize) == PNG

        /**
         * Whether an animated GIF may pass through untouched: it has bytes,
         * they fit the budget, and any reported carrier bounds allow its
         * dimensions. Over budget it falls back to the still-image path.
         */
        fun gifPassesThrough(byteCount: Int, budgetBytes: Long, withinLimits: Boolean): Boolean =
            byteCount > 0 && byteCount.toLong() <= budgetBytes && withinLimits

        /** Descending ladder: the first entry that fits is used. */
        val DEFAULT_QUALITIES = intArrayOf(85, 75, 60, 45)

        /** Shorter ladder tried at every size step but the last. */
        val FIRST_QUALITIES = intArrayOf(85, 75)

        /** Fractions of the start size, largest first. */
        val SIZE_STEPS = doubleArrayOf(1.0, 0.85, 0.7, 0.55, 0.4, 0.3)

        /**
         * Long edge used when the carrier declared no image bounds.
         *
         * Enough to keep a phone photo sharp on any screen, small enough that a
         * modern photo does not spend the whole byte budget on pixels.
         */
        const val MAX_UNREPORTED_EDGE = 1600

        /**
         * The (width, height, quality) candidates to try, sharpest first.
         *
         * Quality is spent before resolution: every size step is tried at high
         * quality before the next, smaller size is considered, so a generous
         * byte budget keeps the pixels and only a tight one costs them. Pure, so
         * the order is pinned by unit tests rather than by a device.
         */
        fun searchPlan(
            startWidth: Int,
            startHeight: Int,
            sizeSteps: DoubleArray = SIZE_STEPS,
            firstQualities: IntArray = FIRST_QUALITIES,
            lastQualities: IntArray = DEFAULT_QUALITIES,
        ): List<Triple<Int, Int, Int>> {
            val plan = mutableListOf<Triple<Int, Int, Int>>()
            sizeSteps.forEachIndexed { index, step ->
                val width = max(1, (startWidth * step).toInt())
                val height = max(1, (startHeight * step).toInt())
                val ladder = if (index == sizeSteps.lastIndex) lastQualities else firstQualities
                ladder.forEach { quality -> plan.add(Triple(width, height, quality)) }
            }
            return plan
        }
    }
}
