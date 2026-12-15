package com.anindra.messages.data

/**
 * One announced MMS, in a sentence.
 *
 * The trace says what each transfer reported; this says what it means for the
 * person whose phone it is: is the app still trying, what did the carrier say,
 * and what can they do about it. It reads the same budget the downloader decides
 * with, so the sentence cannot claim the app is retrying a message it has already
 * given up on — and it carries no address, because it is printed in a report that
 * gets pasted into public issues.
 */
object MmsDownloadStatus {

    /**
     * True when the automatic loop has ended without ever reaching the carrier's
     * answer: the budget is spent, nothing was reported, and the last request is
     * older than [deadlineMs] — the point at which the app stops believing a
     * completion is still coming. A transfer whose result never arrives leaves
     * exactly this state, and without a report the message would stop being
     * fetched with nothing said about it (#641).
     */
    fun shouldReportExhausted(
        spend: MmsDownloadSpend?,
        now: Long,
        deadlineMs: Long,
    ): Boolean =
        spend != null && !spend.failed &&
            spend.attempts >= MmsRetry.MAX_AUTO_ATTEMPTS &&
            now - spend.lastAt >= deadlineMs

    fun describe(
        rowId: Long,
        spend: MmsDownloadSpend?,
        hasLocation: Boolean,
        now: Long = System.currentTimeMillis(),
    ): String {
        val head = "Message #$rowId: "
        if (!hasLocation) {
            return head + "the carrier announced it without a download address, " +
                "so the app cannot fetch it."
        }
        if (spend == null || spend.attempts <= 0) {
            return head + "waiting for the first download attempt."
        }
        val tried = "attempt ${spend.attempts} of ${MmsRetry.MAX_AUTO_ATTEMPTS}"
        val reason = MmsRetry.describeFailure(spend.resultCode, spend.httpStatus)
            .replaceFirstChar { it.uppercase() }
        val whenTried = ago(spend.lastAt, now)?.let { ", $it" }.orEmpty()
        if (spend.failed || spend.attempts >= MmsRetry.MAX_AUTO_ATTEMPTS) {
            return head + "could not be fetched. $reason, on $tried$whenTried. " +
                "The app has stopped trying; tap the \"Couldn't download message\" " +
                "notification to try again."
        }
        return head + "still being fetched. $reason, on $tried$whenTried; " +
            "the app will try again on its own."
    }

    /**
     * How long ago the last attempt was, or null when there was none.
     *
     * Deliberately coarse: a report is read minutes or days later, and a second
     * count adds nothing but noise — and a value that moves between two reports
     * of the same state.
     */
    private fun ago(lastAt: Long, now: Long): String? {
        if (lastAt <= 0L) return null
        val minutes = (now - lastAt).coerceAtLeast(0L) / 60_000L
        return when {
            minutes < 1L -> "less than a minute ago"
            minutes < 60L -> "$minutes minute(s) ago"
            else -> "${minutes / 60L} hour(s) ago"
        }
    }
}
