package com.anindra.messages.data

import android.telephony.SmsManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The sentence a report prints for an announced MMS (#613).
 *
 * The reporter had to read `result code 4, http status 504` and guess. This text
 * is the guess made for them: it says whether the app is still trying, what the
 * carrier answered, and what to do when it has stopped — without printing the
 * sender's number, because the report is pasted in public.
 */
class MmsDownloadStatusTest {

    private val now = 1_700_000_000_000L

    private fun spend(
        attempts: Int = 1,
        lastAt: Long = now - 30_000L,
        resultCode: Int = SmsManager.MMS_ERROR_HTTP_FAILURE,
        httpStatus: Int = 504,
        failed: Boolean = false,
    ) = MmsDownloadSpend(attempts, lastAt, resultCode, httpStatus, failed)

    @Test
    fun anUntriedMessageSaysItIsWaiting() {
        val text = MmsDownloadStatus.describe(7, null, hasLocation = true, now = now)
        assertEquals("Message #7: waiting for the first download attempt.", text)
    }

    @Test
    fun aMessageWithNoAddressSaysWhyItCannotBeFetched() {
        val text = MmsDownloadStatus.describe(7, spend(), hasLocation = false, now = now)
        assertTrue(
            text,
            text.contains("without a download address") && text.contains("cannot fetch it")
        )
    }

    @Test
    fun aTransferStillRunningSaysSoAndThatItWillContinue() {
        val text = MmsDownloadStatus.describe(7, spend(), hasLocation = true, now = now)
        assertTrue(text, text.contains("still being fetched"))
        assertTrue(text, text.contains("timed out (HTTP 504)"))
        assertTrue(text, text.contains("attempt 1 of ${MmsRetry.MAX_AUTO_ATTEMPTS}"))
        assertTrue(text, text.contains("will try again on its own"))
    }

    @Test
    fun aMessageTheAppGaveUpOnSaysWhatToDo() {
        val text = MmsDownloadStatus.describe(
            7,
            spend(attempts = MmsRetry.MAX_AUTO_ATTEMPTS, failed = true),
            hasLocation = true,
            now = now,
        )
        assertTrue(text, text.contains("could not be fetched"))
        assertTrue(text, text.contains("timed out (HTTP 504)"))
        assertTrue(
            "the user is told nothing is happening in the background any more",
            text.contains("stopped trying")
        )
        assertTrue(
            "and the one thing that restarts it is named",
            text.contains("tap the \"Couldn't download message\" notification")
        )
    }

    @Test
    fun aSpentBudgetReadsAsStoppedEvenWithoutTheFailureFlag() {
        val text = MmsDownloadStatus.describe(
            7,
            spend(attempts = MmsRetry.MAX_AUTO_ATTEMPTS),
            hasLocation = true,
            now = now,
        )
        assertTrue(text, text.contains("stopped trying"))
    }

    @Test
    fun onlyAnUnreportedSpentBudgetNeedsTheFailureNotice() {
        val deadline = 60_000L
        assertTrue(
            "three attempts in with nothing said is the unanswered-transfer case (#641)",
            MmsDownloadStatus.shouldReportExhausted(
                spend(attempts = MmsRetry.MAX_AUTO_ATTEMPTS, lastAt = now - deadline),
                now,
                deadline,
            )
        )
        assertFalse(
            "a row that was already reported or dismissed must not be reported again",
            MmsDownloadStatus.shouldReportExhausted(
                spend(attempts = MmsRetry.MAX_AUTO_ATTEMPTS, failed = true, lastAt = now - deadline),
                now,
                deadline,
            )
        )
        assertFalse(
            "a row still inside its budget is still being fetched",
            MmsDownloadStatus.shouldReportExhausted(spend(attempts = 1, lastAt = now - deadline), now, deadline)
        )
        assertFalse(
            "an attempt requested moments ago may still be running",
            MmsDownloadStatus.shouldReportExhausted(
                spend(attempts = MmsRetry.MAX_AUTO_ATTEMPTS, lastAt = now - 1_000L),
                now,
                deadline,
            )
        )
        assertFalse(
            "a row that was never requested has nothing to report",
            MmsDownloadStatus.shouldReportExhausted(null, now, deadline)
        )
    }

    @Test
    fun theLastAttemptIsDatedCoarsely() {
        val minute = 60_000L
        assertTrue(
            MmsDownloadStatus.describe(
                7, spend(lastAt = now - 10_000L), hasLocation = true, now = now
            ).contains("less than a minute ago")
        )
        assertTrue(
            MmsDownloadStatus.describe(
                7, spend(lastAt = now - 12 * minute), hasLocation = true, now = now
            ).contains("12 minute(s) ago")
        )
        assertTrue(
            MmsDownloadStatus.describe(
                7, spend(lastAt = now - 3 * 60 * minute), hasLocation = true, now = now
            ).contains("3 hour(s) ago")
        )
    }

    @Test
    fun theSentenceNamesNobody() {
        val text = MmsDownloadStatus.describe(
            7, spend(failed = true), hasLocation = true, now = now
        )
        assertFalse("a report is pasted in public, so no address may appear", text.contains("+"))
        assertFalse(text.contains("content://"))
    }
}
