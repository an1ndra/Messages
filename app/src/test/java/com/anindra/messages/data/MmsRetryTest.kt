package com.anindra.messages.data

import android.app.Activity
import android.telephony.SmsManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MmsRetryTest {
    @Test
    fun classifiesTransientFailuresAsAutoRetry() {
        assertEquals(
            MmsRetry.AUTO_RETRY, MmsRetry.classify(SmsManager.MMS_ERROR_UNABLE_CONNECT_MMS)
        )
        assertEquals(MmsRetry.AUTO_RETRY, MmsRetry.classify(SmsManager.MMS_ERROR_IO_ERROR))
        assertEquals(MmsRetry.AUTO_RETRY, MmsRetry.classify(SmsManager.MMS_ERROR_RETRY))
    }

    @Test
    fun classifiesPermanentFailuresAsNoRetry() {
        assertEquals(
            MmsRetry.NO_RETRY, MmsRetry.classify(SmsManager.MMS_ERROR_MMS_DISABLED_BY_CARRIER)
        )
        assertEquals(
            MmsRetry.NO_RETRY, MmsRetry.classify(SmsManager.MMS_ERROR_INVALID_SUBSCRIPTION_ID)
        )
        assertEquals(
            MmsRetry.NO_RETRY, MmsRetry.classify(SmsManager.MMS_ERROR_INACTIVE_SUBSCRIPTION)
        )
    }

    @Test
    fun treatsHttp404AsGoneButOtherHttpErrorsAsTransient() {
        assertEquals(
            MmsRetry.NO_RETRY, MmsRetry.classify(SmsManager.MMS_ERROR_HTTP_FAILURE, 404)
        )
        assertEquals(
            MmsRetry.AUTO_RETRY, MmsRetry.classify(SmsManager.MMS_ERROR_HTTP_FAILURE, 503)
        )
        assertEquals(
            MmsRetry.AUTO_RETRY, MmsRetry.classify(SmsManager.MMS_ERROR_HTTP_FAILURE, 0)
        )
    }

    @Test
    fun classifiesAMissingDataNetworkAsWaitForData() {
        assertEquals(
            MmsRetry.WAIT_FOR_DATA, MmsRetry.classify(SmsManager.MMS_ERROR_NO_DATA_NETWORK)
        )
        assertEquals(
            MmsRetry.WAIT_FOR_DATA, MmsRetry.classify(SmsManager.MMS_ERROR_DATA_DISABLED)
        )
    }

    @Test
    fun reportsSuccessOnlyForResultOk() {
        assertEquals(MmsRetry.SUCCEEDED, MmsRetry.classify(Activity.RESULT_OK))
        // An unknown code must not be optimistically retried forever.
        assertEquals(MmsRetry.MANUAL_RETRY, MmsRetry.classify(SmsManager.MMS_ERROR_UNSPECIFIED))
        assertEquals(MmsRetry.MANUAL_RETRY, MmsRetry.classify(-12345))
    }

    @Test
    fun backsOffExponentiallyAndCaps() {
        assertEquals(0L, MmsRetry.delayFor(0))
        assertEquals(30_000L, MmsRetry.delayFor(1))
        assertEquals(60_000L, MmsRetry.delayFor(2))
        assertEquals(120_000L, MmsRetry.delayFor(3))
        assertEquals(MmsRetry.MAX_DELAY_MS, MmsRetry.delayFor(50))
    }

    @Test
    fun firstAttemptAlwaysRuns() {
        assertTrue(
            MmsRetry.shouldRetryNow(
                MmsRetry.AUTO_RETRY, attempts = 0, lastAttemptAt = 0L, now = 1_000L
            )
        )
    }

    @Test
    fun waitsOutTheBackoffBeforeRetrying() {
        val now = 1_700_000_000_000L
        assertFalse(
            MmsRetry.shouldRetryNow(MmsRetry.AUTO_RETRY, 1, now - 1_000L, now)
        )
        assertTrue(
            MmsRetry.shouldRetryNow(
                MmsRetry.AUTO_RETRY, 1, now - MmsRetry.delayFor(1), now
            )
        )
    }

    @Test
    fun pastTheBudgetATransientFailureIsNotRetriedAnymore() {
        val now = 1_700_000_000_000L
        // Whatever the cooldown, a row that used its whole budget is given up on
        // rather than retried forever: a carrier answering 504 is not the
        // transient case the budget was sized for (#613).
        assertFalse(
            MmsRetry.shouldRetryNow(
                MmsRetry.AUTO_RETRY, MmsRetry.MAX_AUTO_ATTEMPTS, now - MmsRetry.MAX_DELAY_MS, now
            )
        )
        assertFalse(
            MmsRetry.shouldRetryNow(
                MmsRetry.AUTO_RETRY, MmsRetry.MAX_AUTO_ATTEMPTS, now - 1_000L, now
            )
        )
    }

    @Test
    fun waitForDataIsRetriedAndIsNotGatedByTheAttemptBudget() {
        val now = 1_700_000_000_000L
        assertTrue(MmsRetry.shouldRetryNow(MmsRetry.WAIT_FOR_DATA, 0, now - 1L, now))
        // Even at the limit the no-data outcome is not abandoned: the user can
        // still turn data back on.
        assertTrue(
            MmsRetry.shouldRetryNow(
                MmsRetry.WAIT_FOR_DATA, MmsRetry.MAX_AUTO_ATTEMPTS, now - MmsRetry.MAX_DELAY_MS, now
            )
        )
    }

    @Test
    fun aFailureIsDescribedInWordsAPersonCanFollow() {
        // The reporter of #613 had `code 4, http status 504` and had to guess.
        assertEquals(
            "the carrier's server timed out (HTTP 504)",
            MmsRetry.describeFailure(SmsManager.MMS_ERROR_HTTP_FAILURE, 504)
        )
        assertEquals(
            "the carrier no longer has this message (HTTP 404)",
            MmsRetry.describeFailure(SmsManager.MMS_ERROR_HTTP_FAILURE, 404)
        )
        assertEquals(
            "the phone had no mobile data",
            MmsRetry.describeFailure(SmsManager.MMS_ERROR_NO_DATA_NETWORK)
        )
        assertEquals(
            "the carrier has MMS turned off for this line",
            MmsRetry.describeFailure(SmsManager.MMS_ERROR_MMS_DISABLED_BY_CARRIER)
        )
        assertEquals(
            "the phone reported an unspecified error",
            MmsRetry.describeFailure(SmsManager.MMS_ERROR_UNSPECIFIED)
        )
    }

    @Test
    fun anUnrecognisedFailureStillSaysItIsOne() {
        val text = MmsRetry.describeFailure(-12345, 0)
        assertTrue(text, text.contains("does not recognise"))
        assertTrue("the number is what a maintainer greps for", text.contains("-12345"))
    }

    @Test
    fun aDelayIsSpokenRatherThanCountedInMilliseconds() {
        assertEquals("right away", MmsRetry.describeDelay(0))
        assertEquals("30 second(s)", MmsRetry.describeDelay(30_000))
        assertEquals("2 minute(s)", MmsRetry.describeDelay(120_000))
        assertEquals("15 minute(s)", MmsRetry.describeDelay(MmsRetry.MAX_DELAY_MS))
        assertEquals("1 hour(s)", MmsRetry.describeDelay(3_600_000))
    }

    @Test
    fun anOutcomeIsDescribedAsWhatItMeansNotAsItsName() {
        assertEquals("downloaded", MmsRetry.describeOutcome(MmsRetry.SUCCEEDED))
        assertEquals(
            "a temporary problem, worth trying again",
            MmsRetry.describeOutcome(MmsRetry.AUTO_RETRY)
        )
        assertEquals("waiting for mobile data", MmsRetry.describeOutcome(MmsRetry.WAIT_FOR_DATA))
        assertEquals("no point trying again", MmsRetry.describeOutcome(MmsRetry.NO_RETRY))
        assertEquals("needs a manual retry", MmsRetry.describeOutcome(MmsRetry.MANUAL_RETRY))
    }

    @Test
    fun neverRetriesNonTransientOutcomes() {
        val now = 1_700_000_000_000L
        assertFalse(MmsRetry.shouldRetryNow(MmsRetry.NO_RETRY, 0, 0L, now))
        assertFalse(MmsRetry.shouldRetryNow(MmsRetry.MANUAL_RETRY, 0, 0L, now))
        assertFalse(MmsRetry.shouldRetryNow(MmsRetry.SUCCEEDED, 0, 0L, now))
    }
}
