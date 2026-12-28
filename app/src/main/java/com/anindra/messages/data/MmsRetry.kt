package com.anindra.messages.data

import android.app.Activity
import android.telephony.SmsManager

/**
 * Failure classification and backoff for MMS transfers.
 *
 * A single flat cooldown treats a missing data network the same as a 404 from the
 * carrier: one burns retries that would have succeeded, the other retries
 * forever. This mirrors the AUTO_RETRY / MANUAL_RETRY / NO_RETRY split used by
 * GrapheneOS Messages and the platform `MmsService`.
 */
object MmsRetry {
    const val SUCCEEDED = 0
    const val AUTO_RETRY = 1
    const val MANUAL_RETRY = 2
    const val NO_RETRY = 3

    /**
     * The transfer could not run because there is no data network. Not a manual
     * retry (there is no UI to retry one) and not the same as a transient error
     * the carrier reported: this one clears itself the moment the user turns
     * mobile data back on, so it must not spend the automatic budget.
     */
    const val WAIT_FOR_DATA = 4

    const val MAX_AUTO_ATTEMPTS = 3
    const val BASE_DELAY_MS = 30_000L
    const val MAX_DELAY_MS = 15 * 60_000L
    const val HTTP_NOT_FOUND = 404

    fun classify(resultCode: Int, httpStatus: Int = 0): Int = when (resultCode) {
        Activity.RESULT_OK -> SUCCEEDED
        SmsManager.MMS_ERROR_UNABLE_CONNECT_MMS,
        SmsManager.MMS_ERROR_IO_ERROR,
        SmsManager.MMS_ERROR_RETRY -> AUTO_RETRY
        // A 404 means the carrier has already discarded the message; every other
        // HTTP failure is worth another attempt.
        SmsManager.MMS_ERROR_HTTP_FAILURE ->
            if (httpStatus == HTTP_NOT_FOUND) NO_RETRY else AUTO_RETRY
        // Data is off: a message that arrived now is not lost, it is simply not
        // fetchable yet. Treating it as a manual retry dropped the state and
        // left the row to whatever happened to sweep next.
        SmsManager.MMS_ERROR_NO_DATA_NETWORK,
        SmsManager.MMS_ERROR_DATA_DISABLED -> WAIT_FOR_DATA
        SmsManager.MMS_ERROR_MMS_DISABLED_BY_CARRIER,
        SmsManager.MMS_ERROR_INVALID_SUBSCRIPTION_ID,
        SmsManager.MMS_ERROR_INACTIVE_SUBSCRIPTION -> NO_RETRY
        else -> MANUAL_RETRY
    }

    /**
     * What a finished *send* should do to its row, as opposed to a download's
     * backoff decision ([classify] above answers both, this names the send
     * side's states so the receiver does not re-derive them from a result
     * code at the call site):
     *
     * - [SENT] — the carrier took it; settle the row as sent.
     * - [RETRY_WAIT_FOR_DATA] — mobile data is off. Nothing was attempted
     *   against the carrier; `SmsStatusReceiver` settles the provider row out
     *   of the outbox and arms a bounded `MmsSendRecheckWorker` re-send, so the
     *   app row is not failed at the user right away (#717).
     * - [RETRY_AUTO] — a transient carrier/HTTP failure; the row settles as
     *   failed but retryable within the same attempt budget downloads use.
     * - [RETRY_MANUAL] — an unrecognised code. It settles as failed and only
     *   the user's retry asks again, exactly as downloads treat it.
     * - [FAIL_FINAL] — the carrier will never take this one (404 gone, line
     *   disabled, subscription gone); failed, and no retry is offered by
     *   machinery that cannot succeed.
     */
    enum class SendDisposition { SENT, RETRY_AUTO, RETRY_WAIT_FOR_DATA, RETRY_MANUAL, FAIL_FINAL }

    /** The send-side reading of a platform result code; see [SendDisposition]. */
    fun sendDisposition(resultCode: Int, httpStatus: Int = 0): SendDisposition =
        when (classify(resultCode, httpStatus)) {
            SUCCEEDED -> SendDisposition.SENT
            AUTO_RETRY -> SendDisposition.RETRY_AUTO
            WAIT_FOR_DATA -> SendDisposition.RETRY_WAIT_FOR_DATA
            NO_RETRY -> SendDisposition.FAIL_FINAL
            else -> SendDisposition.RETRY_MANUAL
        }

    /** True when no machinery should ever try this send again on its own. */
    fun isTerminalSend(disposition: SendDisposition): Boolean =
        disposition == SendDisposition.FAIL_FINAL

    /**
     * What went wrong, in words a user reading their own report can follow.
     *
     * The report is pasted into an issue by the person who saw the failure, so
     * "result code 4, http status 504" has to come with the sentence that says
     * what it means. The numbers stay in the line beside this text: they are
     * what a maintainer greps for.
     */
    fun describeFailure(resultCode: Int, httpStatus: Int = 0): String = when (resultCode) {
        SmsManager.MMS_ERROR_UNABLE_CONNECT_MMS ->
            "could not reach the carrier's MMS server"
        SmsManager.MMS_ERROR_IO_ERROR ->
            "the transfer broke part-way"
        SmsManager.MMS_ERROR_RETRY ->
            "the carrier asked the phone to try again"
        SmsManager.MMS_ERROR_HTTP_FAILURE -> when (httpStatus) {
            HTTP_NOT_FOUND -> "the carrier no longer has this message (HTTP 404)"
            503 -> "the carrier's server is busy (HTTP 503)"
            504 -> "the carrier's server timed out (HTTP 504)"
            0 -> "the carrier's server answered with an error and no status"
            else -> "the carrier's server answered HTTP $httpStatus"
        }
        SmsManager.MMS_ERROR_NO_DATA_NETWORK ->
            "the phone had no mobile data"
        SmsManager.MMS_ERROR_DATA_DISABLED ->
            "mobile data is turned off"
        SmsManager.MMS_ERROR_MMS_DISABLED_BY_CARRIER ->
            "the carrier has MMS turned off for this line"
        SmsManager.MMS_ERROR_INVALID_SUBSCRIPTION_ID,
        SmsManager.MMS_ERROR_INACTIVE_SUBSCRIPTION ->
            "the line this message arrived on is no longer active"
        SmsManager.MMS_ERROR_UNSPECIFIED ->
            "the phone reported an unspecified error"
        else -> "the phone reported an error the app does not recognise (code $resultCode)"
    }

    /**
     * A delay in words: a line that says "retrying in 30000ms" makes the reader
     * do arithmetic the report should have done.
     */
    fun describeDelay(delayMs: Long): String {
        if (delayMs <= 0L) return "right away"
        val seconds = delayMs / 1_000L
        return when {
            seconds < 60L -> "$seconds second(s)"
            seconds < 3_600L -> "${seconds / 60L} minute(s)"
            else -> "${seconds / 3_600L} hour(s)"
        }
    }

    /**
     * What the app is doing about [outcome], in the same plain words.
     *
     * Kotlin's constants are not a report: "AUTO_RETRY" means nothing to the
     * person attaching it, while "worth another try" does.
     */
    fun describeOutcome(outcome: Int): String = when (outcome) {
        SUCCEEDED -> "downloaded"
        AUTO_RETRY -> "a temporary problem, worth trying again"
        WAIT_FOR_DATA -> "waiting for mobile data"
        NO_RETRY -> "no point trying again"
        MANUAL_RETRY -> "needs a manual retry"
        else -> "unclassified"
    }

    /** Backoff for [attempts] already made, doubling and capped at [MAX_DELAY_MS]. */
    fun delayFor(attempts: Int): Long {
        if (attempts <= 0) return 0L
        val shift = (attempts - 1).coerceAtMost(16)
        return (BASE_DELAY_MS shl shift).coerceAtMost(MAX_DELAY_MS)
    }

    /**
     * Only transient failures and the no-data case are retried, and a transient
     * failure is retried only while the budget lasts.
     *
     * The budget used to be a cooldown instead: past [MAX_AUTO_ATTEMPTS] the row
     * was retried on the longest delay for as long as the process lived, and a
     * carrier answering 504 is not the transient case that cooldown was sized
     * for. A message that failed every attempt is given up on and reported,
     * rather than re-requested — and re-announced — forever (#613).
     *
     * WAIT_FOR_DATA is deliberately outside the budget: nothing was attempted,
     * the message is simply not fetchable until the user turns data back on.
     */
    fun shouldRetryNow(outcome: Int, attempts: Int, lastAttemptAt: Long, now: Long): Boolean {
        if (outcome != AUTO_RETRY && outcome != WAIT_FOR_DATA) return false
        if (outcome == AUTO_RETRY && attempts >= MAX_AUTO_ATTEMPTS) return false
        if (lastAttemptAt <= 0L) return true
        return now - lastAttemptAt >= delayFor(attempts)
    }
}
