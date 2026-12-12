package com.anindra.messages.mms.fit

import com.anindra.messages.mms.spi.FitOutcome
import com.anindra.messages.mms.spi.FitRequest
import com.anindra.messages.mms.spi.TooLargeReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lane 4 (MMS & Media) in the `:mms` fit layer: TooLarge reason codes
 * (L4-04), EXIF orientation mapping (L4-05) and the GIF/PNG mime decisions
 * (L4-06). The decode itself needs a device; these pin every pure decision
 * the decode path branches on.
 */
class Lane4FitterTest {

    private fun request(bytes: ByteArray, budget: Long, mime: String = "video/mp4") =
        FitRequest(mimeType = mime, bytes = bytes, budgetBytes = budget, maxImageWidth = 0, maxImageHeight = 0)

    // ---- L4-04 reason codes ----

    @Test
    fun anOversizedVideoReportsTheVideoReason() {
        val outcome = RawAttachmentFitter().fit(request(ByteArray(5_000), 1_000, "video/mp4"))
        assertEquals(FitOutcome.TooLarge(TooLargeReason.VIDEO_OVER_BUDGET), outcome)
        assertEquals("video_over_budget", (outcome as FitOutcome.TooLarge).reasonCode)
    }

    @Test
    fun anOversizedNonVideoReportsTheSourceReason() {
        val outcome = RawAttachmentFitter().fit(request(ByteArray(5_000), 1_000, "audio/mp4"))
        assertEquals(FitOutcome.TooLarge(TooLargeReason.SOURCE_OVER_BUDGET), outcome)
    }

    @Test
    fun noBudgetIsItsOwnReasonOnBothFitters() {
        assertEquals(
            FitOutcome.TooLarge(TooLargeReason.NO_BUDGET),
            RawAttachmentFitter().fit(request(ByteArray(1), 0)),
        )
        assertEquals(
            FitOutcome.TooLarge(TooLargeReason.NO_BUDGET),
            ImageAttachmentFitter().fit(request(ByteArray(1), 0, "image/jpeg")),
        )
    }

    @Test
    fun theDefaultTooLargeReasonIsTheGenericCode() {
        assertEquals("too_large", FitOutcome.TooLarge().reasonCode)
        assertEquals(FitOutcome.TooLarge(), FitOutcome.TooLarge(TooLargeReason.UNKNOWN))
    }

    // ---- L4-05 EXIF mapping ----

    @Test
    fun orientationTagsMapToTheirCorrections() {
        assertEquals(ImageSizing.ExifTransform(), ImageSizing.exifTransform(1))
        assertEquals(
            ImageSizing.ExifTransform(flipHorizontal = true),
            ImageSizing.exifTransform(2),
        )
        assertEquals(
            ImageSizing.ExifTransform(degreesClockwise = 180),
            ImageSizing.exifTransform(3),
        )
        assertEquals(
            ImageSizing.ExifTransform(flipVertical = true),
            ImageSizing.exifTransform(4),
        )
        assertEquals(
            ImageSizing.ExifTransform(degreesClockwise = 90, flipHorizontal = true),
            ImageSizing.exifTransform(5),
        )
        assertEquals(
            ImageSizing.ExifTransform(degreesClockwise = 90),
            ImageSizing.exifTransform(6),
        )
        assertEquals(
            ImageSizing.ExifTransform(degreesClockwise = 270, flipHorizontal = true),
            ImageSizing.exifTransform(7),
        )
        assertEquals(
            ImageSizing.ExifTransform(degreesClockwise = 270),
            ImageSizing.exifTransform(8),
        )
    }

    @Test
    fun unknownOrientationIsTheIdentity() {
        assertTrue(ImageSizing.exifTransform(0).isIdentity)
        assertTrue(ImageSizing.exifTransform(-1).isIdentity)
        assertTrue(ImageSizing.exifTransform(99).isIdentity)
    }

    @Test
    fun aQuarterTurnSwapsTheMeasuredShape() {
        val rotated = ImageSizing.exifTransform(6)
        assertTrue(rotated.swapsAxes)
        assertEquals(ImageSizing.Size(480, 640), ImageSizing.orientedSize(640, 480, rotated))
        assertEquals(
            ImageSizing.Size(640, 480),
            ImageSizing.orientedSize(640, 480, ImageSizing.exifTransform(3)),
        )
    }

    // ---- L4-06 GIF passthrough / PNG alpha decisions ----

    @Test
    fun gifMimeIsRecognisedWithParametersAndCase() {
        assertTrue(ImageAttachmentFitter.isGifMime("image/gif"))
        assertTrue(ImageAttachmentFitter.isGifMime("IMAGE/GIF; name=x.gif"))
        assertFalse(ImageAttachmentFitter.isGifMime("image/jpeg"))
        assertFalse(ImageAttachmentFitter.isGifMime(null))
    }

    @Test
    fun pngMimeIsRecognisedForAlphaCompositing() {
        assertTrue(ImageAttachmentFitter.isPngMime("image/png"))
        assertTrue(ImageAttachmentFitter.isPngMime("image/png; name=x.png"))
        assertFalse(ImageAttachmentFitter.isPngMime("image/jpeg"))
        assertFalse(ImageAttachmentFitter.isPngMime(null))
    }

    @Test
    fun aGifPassesThroughOnlyWithinBudgetAndLimits() {
        assertTrue(ImageAttachmentFitter.gifPassesThrough(1_000, 2_000, withinLimits = true))
        assertTrue(ImageAttachmentFitter.gifPassesThrough(2_000, 2_000, withinLimits = true))
        assertFalse(ImageAttachmentFitter.gifPassesThrough(2_001, 2_000, withinLimits = true))
        assertFalse(ImageAttachmentFitter.gifPassesThrough(1_000, 2_000, withinLimits = false))
        assertFalse(ImageAttachmentFitter.gifPassesThrough(0, 2_000, withinLimits = true))
    }
}
