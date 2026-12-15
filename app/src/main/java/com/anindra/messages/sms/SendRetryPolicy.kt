package com.anindra.messages.sms

/**
 * Pure classification of a platform SMS result code, and the bounds for the
 * one automatic re-send a transient radio failure earns.
 *
 * Result codes are [android.telephony.SmsManager] `RESULT_ERROR_*` values (and
 * -1 for `Activity.RESULT_OK`). They are spelled as literals here so the policy
 * can be unit-tested without a device: NO_SERVICE is 2, RADIO_OFF is 4.
 *
 * Only those two are transient. Both mean "the radio could not take the
 * message right now" — no service, or the radio is off — rather than "the
 * network refused this message", so a later hand-off can succeed. Every other
 * error (generic failure, null PDU, limit exceeded, unknown) is permanent for
 * this attempt: re-sending the same words would draw the same answer.
 */
internal object SendRetryPolicy {

    const val RESULT_OK = -1
    const val RESULT_ERROR_NO_SERVICE = 2
    const val RESULT_ERROR_RADIO_OFF = 4

    /** Automatic re-sends after the first hand-off, before the row is failed. */
    const val MAX_RETRIES = 3

    enum class Classification { SUCCESS, TRANSIENT, PERMANENT }

    fun classify(resultCode: Int): Classification = when (resultCode) {
        RESULT_OK -> Classification.SUCCESS
        RESULT_ERROR_NO_SERVICE, RESULT_ERROR_RADIO_OFF -> Classification.TRANSIENT
        else -> Classification.PERMANENT
    }

    /** Whether attempt [attempt] (0-based retries already spent) may retry. */
    fun shouldRetry(attempt: Int): Boolean = attempt in 0 until MAX_RETRIES

    /** Minutes before retry [attempt] (0-based): 1, 2, 4, capped at 15. */
    fun delayMinutes(attempt: Int): Long =
        (1L shl attempt.coerceIn(0, 4)).coerceAtMost(15L)

    /**
     * Whether a whole-message re-send is safe after a multipart send settles.
     *
     * Only when no part succeeded and no part failed permanently: every part
     * failed transiently, so nothing was delivered and re-sending the body
     * cannot duplicate a part the recipient already has. A mixed outcome is
     * left as a plain failure for the user to resend deliberately.
     */
    fun retryableWholeMessage(sentOk: Int, sentTransientFailed: Int, sentPermanentFailed: Int): Boolean =
        sentOk == 0 && sentTransientFailed > 0 && sentPermanentFailed == 0
}
