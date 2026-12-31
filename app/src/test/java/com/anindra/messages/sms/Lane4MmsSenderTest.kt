package com.anindra.messages.sms

import android.app.Activity
import android.telephony.SmsManager
import com.anindra.messages.data.MmsRetry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lane 4 (MMS & Media) audit fixes, sender/downloader side: the cumulative
 * staged-read cap (L4-08), the send-result helper the status receiver asks
 * (L4-10), and the roaming/size gate on unattended downloads (L4-07).
 */
class Lane4MmsSenderTest {

    // ---- L4-08 ----

    @Test
    fun theCumulativeCapBoundsTheWholeAlbumNotEachPart() {
        assertTrue(MmsSender.MAX_CUMULATIVE_READ_BYTES >= 32L * 1024 * 1024)
        assertTrue(MmsSender.withinCumulativeCap(0, 1_000))
        assertFalse(
            MmsSender.withinCumulativeCap(
                MmsSender.MAX_CUMULATIVE_READ_BYTES - 10, 100,
            )
        )
        assertTrue(
            MmsSender.withinCumulativeCap(
                MmsSender.MAX_CUMULATIVE_READ_BYTES - 10, 10,
            )
        )
    }

    @Test
    fun aNegativeTotalOrNextChunkIsNeverWithinTheCap() {
        assertFalse(MmsSender.withinCumulativeCap(-1, 0))
        assertFalse(MmsSender.withinCumulativeCap(0, -1))
    }

    @Test
    fun anExplicitSmallerCapIsHonoured() {
        assertTrue(MmsSender.withinCumulativeCap(90, 10, cap = 100))
        assertFalse(MmsSender.withinCumulativeCap(90, 11, cap = 100))
    }

    // ---- L4-10 (sender-side helper) ----

    @Test
    fun theSenderHelperClassifiesSendResults() {
        assertEquals(
            MmsRetry.SendDisposition.SENT,
            MmsSender.sendDisposition(Activity.RESULT_OK),
        )
        assertEquals(
            MmsRetry.SendDisposition.RETRY_WAIT_FOR_DATA,
            MmsSender.sendDisposition(SmsManager.MMS_ERROR_NO_DATA_NETWORK),
        )
        assertEquals(
            MmsRetry.SendDisposition.FAIL_FINAL,
            MmsSender.sendDisposition(SmsManager.MMS_ERROR_HTTP_FAILURE, 404),
        )
    }

    // ---- L4-07 ----

    @Test
    fun unattendedDownloadsAreDeferredWhileRoaming() {
        assertFalse(MmsDownloader.autoRequestAllowed(roaming = true, announcedSizeBytes = 1_000, userInitiated = false))
        assertFalse(MmsDownloader.autoRequestAllowed(roaming = true, announcedSizeBytes = -1, userInitiated = false))
    }

    @Test
    fun unattendedDownloadsAreDeferredForOversizedAnnouncements() {
        assertFalse(
            MmsDownloader.autoRequestAllowed(
                roaming = false,
                announcedSizeBytes = MmsDownloader.MAX_AUTO_DOWNLOAD_BYTES + 1,
                userInitiated = false,
            )
        )
    }

    @Test
    fun ordinaryAndUnknownSizeAnnouncementsPassAtHome() {
        assertTrue(MmsDownloader.autoRequestAllowed(roaming = false, announcedSizeBytes = 200_000, userInitiated = false))
        // -1: the provider carries no size; roaming alone gates those.
        assertTrue(MmsDownloader.autoRequestAllowed(roaming = false, announcedSizeBytes = -1, userInitiated = false))
        assertTrue(
            MmsDownloader.autoRequestAllowed(
                roaming = false,
                announcedSizeBytes = MmsDownloader.MAX_AUTO_DOWNLOAD_BYTES,
                userInitiated = false,
            )
        )
    }

    @Test
    fun aUserInitiatedRetryIsNeverGated() {
        assertTrue(MmsDownloader.autoRequestAllowed(roaming = true, announcedSizeBytes = 50_000_000, userInitiated = true))
    }

    @Test
    fun theSenderWiresTheGateAndTheProbe() {
        // Text tripwires: the gate must sit in request() before the attempt is
        // recorded, and video must be probed before it is read whole.
        val downloader = sourceOf(
            "app/src/main/java/com/anindra/messages/sms/MmsDownloader.kt",
        )
        val gate = downloader.indexOf("autoRequestAllowed(")
        val recorded = downloader.indexOf("budget.recordAttempt(")
        assertTrue("the roaming/size gate must exist", gate > 0)
        assertTrue(
            "the gate must run before an attempt is spent, or deferring burns budget",
            gate < recorded,
        )

        val sender = sourceOf("app/src/main/java/com/anindra/messages/sms/MmsSender.kt")
        assertTrue("video pre-flight must be wired into the send", sender.contains("VideoFitProbe.probe("))
        assertTrue(
            "the cumulative cap must bound the read, not just the bookkeeping",
            sender.contains("MAX_CUMULATIVE_READ_BYTES - stagedBytes"),
        )
    }
}
