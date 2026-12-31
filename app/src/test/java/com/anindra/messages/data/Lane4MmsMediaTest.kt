package com.anindra.messages.data

import android.app.Activity
import android.telephony.SmsManager
import com.anindra.messages.ui.ThumbnailLruCache
import com.anindra.messages.voice.VoicePlayback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lane 4 (MMS & Media) audit fixes, app side: audio parts becoming rows
 * (L4-01), video forwards (L4-02), the video pre-flight verdicts (L4-04),
 * the subject fallback (L4-13), the cache-size planner (L4-12), the send
 * classification (L4-10), presence-based carrier dims on the deprecated
 * reader (L4-11), thumbnail eviction (L4-14) and voice rate steps.
 */
class Lane4MmsMediaTest {

    // ---- L4-01: audio is a row, counted like every other media kind ----

    @Test
    fun aVoiceNoteBesideAPictureGetsItsOwnRowAndIsNotOmitted() {
        val content = MmsSupport.content(listOf(
            MmsSupport.Part(4, "image/jpeg"),
            MmsSupport.Part(3, "audio/mp4"),
        ))
        assertEquals("image", content.mediaType)
        assertEquals(4L, content.mediaId)
        assertEquals(listOf("image" to 4L, "audio" to 3L), content.mediaRows())
        assertEquals(0, content.omittedParts)
    }

    @Test
    fun everyVoiceNotePartIsCountedInMediaRows() {
        val content = MmsSupport.content(listOf(
            MmsSupport.Part(3, "audio/mp4"),
            MmsSupport.Part(5, "audio/amr"),
        ))
        assertEquals(listOf(3L, 5L), content.audioIds)
        assertEquals(3L, content.audioId)
        assertEquals(listOf("audio" to 3L, "audio" to 5L), content.mediaRows())
        assertEquals(0, content.omittedParts)
    }

    @Test
    fun aVoiceMmsIsIncompleteUntilItsAudioPartIsStored() {
        // The completeness check counts mediaRows()' URIs; with audio counted
        // as a part (MmsProviderReader), a voice row already stored completes
        // the MMS and one missing it does not — the backfill trigger.
        val parts = mapOf(7L to listOf(3L))
        val stored = mapOf(7L to setOf(MmsSupport.partUri(3L)))
        assertEquals(setOf(7L), MmsSupport.completeMmsIds(stored, parts))
        val missing = mapOf(7L to emptySet<String>())
        assertEquals(emptySet<Long>(), MmsSupport.completeMmsIds(missing, parts))
    }

    @Test
    fun audioAndCardsAreCountedMediaParts() {
        assertTrue(MmsSupport.isMediaPart("audio/mp4"))
        assertTrue(MmsSupport.isMediaPart("text/x-vcard"))
        assertTrue(MmsSupport.isMediaPart("image/png"))
        assertTrue(MmsSupport.isMediaPart("video/3gpp"))
        assertFalse(MmsSupport.isMediaPart("application/pdf"))
        assertFalse(MmsSupport.isMediaPart("text/plain"))
    }

    // ---- L4-13: the provider subject is the body when there is no text part ----

    @Test
    fun theSubjectIsTheBodyWhenNoTextPartExists() {
        val content = MmsSupport.content(
            listOf(MmsSupport.Part(1, "application/smil"), MmsSupport.Part(2, "image/jpeg")),
            subject = "  holiday snaps  ",
        )
        assertEquals("holiday snaps", content.body)
    }

    @Test
    fun aTextPartWinsOverTheSubject() {
        val content = MmsSupport.content(
            listOf(MmsSupport.Part(2, "text/plain", "real body")),
            subject = "same words, wrong home",
        )
        assertEquals("real body", content.body)
    }

    // ---- L4-02: a clip forwards as a clip, not as an empty SMS ----

    @Test
    fun aVideoForwardsAsMmsCarryingTheClip() {
        val plan = ForwardPlan.of(
            Message(1L, 2L, "caption", 3L, false, "received", "video", "content://video/7"),
            "caption",
        )
        assertTrue(plan is ForwardPlan.Mms)
        plan as ForwardPlan.Mms
        assertEquals("video", plan.mediaType)
        assertEquals("content://video/7", plan.mediaUri)
    }

    @Test
    fun aPlainFileStillForwardsAsSms() {
        val plan = ForwardPlan.of(
            Message(1L, 2L, "caption", 3L, false, "received", "file", "content://doc/7"),
            "caption",
        )
        assertTrue(plan is ForwardPlan.Sms)
    }

    // ---- L4-04: pre-flight verdicts ----

    @Test
    fun aClipWithinBudgetAndDurationFits() {
        val facts = VideoFitProbe.Facts(sizeBytes = 200_000, durationMs = 45_000, width = 640, height = 480)
        assertEquals(VideoFitProbe.Reason.OK, VideoFitProbe.verdict(facts, budgetBytes = 307_200))
    }

    @Test
    fun aClipOverTheByteBudgetIsNamedNotGeneric() {
        val facts = VideoFitProbe.Facts(sizeBytes = 5_000_000, durationMs = 10_000)
        val verdict = VideoFitProbe.verdict(facts, budgetBytes = 307_200)
        assertEquals(VideoFitProbe.Reason.TOO_LARGE_BYTES, verdict)
        assertEquals("video_over_budget", VideoFitProbe.Reason.TOO_LARGE_BYTES.code)
    }

    @Test
    fun anOverlongClipIsRefusedEvenWhenItsBytesFit() {
        val facts = VideoFitProbe.Facts(sizeBytes = 100_000, durationMs = 3_600_000)
        assertEquals(VideoFitProbe.Reason.TOO_LONG, VideoFitProbe.verdict(facts, 307_200))
        // …but a caller that allows the length gets the size verdict instead.
        assertEquals(
            VideoFitProbe.Reason.OK,
            VideoFitProbe.verdict(facts, 307_200, maxDurationMs = 7_200_000),
        )
    }

    @Test
    fun noBudgetAndNothingMeasuredHaveTheirOwnReasons() {
        val small = VideoFitProbe.Facts(sizeBytes = 1)
        assertEquals(VideoFitProbe.Reason.NO_BUDGET, VideoFitProbe.verdict(small, 0))
        assertEquals(
            VideoFitProbe.Reason.UNREADABLE,
            VideoFitProbe.verdict(VideoFitProbe.Facts(), 307_200),
        )
    }

    @Test
    fun anUnknownSizeWithAKnownDurationIsNotRefusedOnFaith() {
        // The picker gave no size column and the retriever read the length:
        // refusing a playable clip for missing metadata would be worse than
        // letting the raw fitter judge the bytes it actually receives.
        val facts = VideoFitProbe.Facts(durationMs = 5_000, width = 320, height = 240)
        assertEquals(VideoFitProbe.Reason.OK, VideoFitProbe.verdict(facts, 307_200))
    }

    // ---- L4-10: send-side classification ----

    @Test
    fun aSuccessfulSendIsSent() {
        assertEquals(MmsRetry.SendDisposition.SENT, MmsRetry.sendDisposition(Activity.RESULT_OK))
    }

    @Test
    fun aSendWithNoDataNetworkWaitsRatherThanFails() {
        assertEquals(
            MmsRetry.SendDisposition.RETRY_WAIT_FOR_DATA,
            MmsRetry.sendDisposition(SmsManager.MMS_ERROR_NO_DATA_NETWORK),
        )
        assertEquals(
            MmsRetry.SendDisposition.RETRY_WAIT_FOR_DATA,
            MmsRetry.sendDisposition(SmsManager.MMS_ERROR_DATA_DISABLED),
        )
    }

    @Test
    fun goneAndLineDisabledSendsAreTerminal() {
        assertEquals(
            MmsRetry.SendDisposition.FAIL_FINAL,
            MmsRetry.sendDisposition(SmsManager.MMS_ERROR_HTTP_FAILURE, 404),
        )
        assertEquals(
            MmsRetry.SendDisposition.FAIL_FINAL,
            MmsRetry.sendDisposition(SmsManager.MMS_ERROR_MMS_DISABLED_BY_CARRIER),
        )
        assertTrue(MmsRetry.isTerminalSend(MmsRetry.SendDisposition.FAIL_FINAL))
        assertFalse(MmsRetry.isTerminalSend(MmsRetry.SendDisposition.RETRY_WAIT_FOR_DATA))
    }

    @Test
    fun transientAndUnknownSendsAreRetryableNotTerminal() {
        assertEquals(
            MmsRetry.SendDisposition.RETRY_AUTO,
            MmsRetry.sendDisposition(SmsManager.MMS_ERROR_IO_ERROR),
        )
        assertEquals(
            MmsRetry.SendDisposition.RETRY_MANUAL,
            MmsRetry.sendDisposition(SmsManager.MMS_ERROR_UNSPECIFIED),
        )
    }

    // ---- L4-11: presence, not values, on the (deprecated) app reader ----

    private class PresenceFake(private val values: Map<String, Any>) : CarrierValues {
        override fun boolean(key: String, fallback: Boolean): Boolean =
            values[key] as? Boolean ?: fallback

        override fun integer(key: String, fallback: Int): Int =
            values[key] as? Int ?: fallback

        override fun containsKey(key: String): Boolean = values.containsKey(key)
    }

    @Suppress("DEPRECATION")
    @Test
    fun aDeclaredBaselineCapIsStillADeclaration() {
        val config = MmsConfig.from(
            PresenceFake(
                mapOf(
                    MmsConfig.KEY_MAX_IMAGE_WIDTH to 640,
                    MmsConfig.KEY_MAX_IMAGE_HEIGHT to 480,
                )
            )
        )
        assertTrue(config.imageLimitsReported)
    }

    @Suppress("DEPRECATION")
    @Test
    fun absentOrHalfDeclaredCapsAreNotReported() {
        assertFalse(MmsConfig.from(PresenceFake(emptyMap())).imageLimitsReported)
        assertFalse(
            MmsConfig.from(PresenceFake(mapOf(MmsConfig.KEY_MAX_IMAGE_WIDTH to 640)))
                .imageLimitsReported
        )
    }

    // ---- L4-12: the prune planner ----

    private fun entry(name: String, ageMs: Long, size: Long = 1L) =
        MediaCachePrune.Entry(name, lastModified = NOW - ageMs, sizeBytes = size)

    private val NOW = 10_000_000L

    @Test
    fun oldUnkeptFilesAreStaleAndKeptOnesNeverAre() {
        val stale = MediaCachePrune.staleNames(
            entries = listOf(
                entry("old.dat", ageMs = 48 * HOUR),
                entry("kept.dat", ageMs = 48 * HOUR),
                entry("fresh.dat", ageMs = 1_000),
            ),
            keepNames = setOf("kept.dat"),
            now = NOW,
            maxAgeMs = 24 * HOUR,
            maxTotalBytes = 0,
        )
        assertEquals(setOf("old.dat"), stale)
    }

    @Test
    fun theSizeCapEvictsOldestFirstAndSparesKeptNames() {
        val stale = MediaCachePrune.staleNames(
            entries = listOf(
                entry("kept.dat", ageMs = 0, size = 100),
                entry("oldest.dat", ageMs = 3_000, size = 100),
                entry("newer.dat", ageMs = 2_000, size = 100),
            ),
            keepNames = setOf("kept.dat"),
            now = NOW,
            maxAgeMs = 0,
            maxTotalBytes = 150,
        )
        // 300 total, cap 150: evicting oldest.dat alone lands at 200 (still
        // over), so newer.dat goes too; the kept 100 bytes are untouchable.
        assertEquals(setOf("oldest.dat", "newer.dat"), stale)
    }

    @Test
    fun disabledPassesPruneNothing() {
        val stale = MediaCachePrune.staleNames(
            entries = listOf(entry("ancient-huge.dat", ageMs = 365 * DAY, size = 1_000_000)),
            keepNames = emptySet(),
            now = NOW,
            maxAgeMs = 0,
            maxTotalBytes = 0,
        )
        assertTrue(stale.isEmpty())
    }

    // ---- L4-14: thumbnail LRU ----

    @Test
    fun theThumbnailCacheEvictsTheLeastRecentlyUsedFrame() {
        val cache = ThumbnailLruCache<String>(2)
        cache.put("a", "A")
        cache.put("b", "B")
        assertEquals("A", cache.get("a")) // refresh a; b is now eldest
        cache.put("c", "C")
        assertEquals(null, cache.get("b"))
        assertEquals("A", cache.get("a"))
        assertEquals("C", cache.get("c"))
        assertEquals(2, cache.size())
    }

    // ---- Voice rate steps (L12–14 assist) ----

    @Test
    fun speedStepsCycleAndWrap() {
        assertEquals(1.25f, VoicePlayback.nextSpeed(1f), 0.0001f)
        assertEquals(1.5f, VoicePlayback.nextSpeed(1.25f), 0.0001f)
        assertEquals(1f, VoicePlayback.nextSpeed(2f), 0.0001f)
    }

    @Test
    fun speedLabelsTrimTrailingZeros() {
        assertEquals("1×", VoicePlayback.formatSpeed(1f))
        assertEquals("1.25×", VoicePlayback.formatSpeed(1.25f))
        assertEquals("2×", VoicePlayback.formatSpeed(2f))
    }

    private companion object {
        const val HOUR = 3_600_000L
        const val DAY = 24 * HOUR
    }
}
