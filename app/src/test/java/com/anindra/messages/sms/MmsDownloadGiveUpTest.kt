package com.anindra.messages.sms

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The give-up path for an MMS the carrier will not serve (#613).
 *
 * The bug was structural: the launch sweep handed every announced row a fresh
 * attempt budget, so a message that could never be fetched was requested — and
 * announced in the shade — on every unlock, with no terminal state anywhere.
 * The budget arithmetic is unit-tested in `MmsDownloadBudgetTest`; these pin the
 * wiring that makes it reachable, which is text-shaped because it is the shape
 * that was wrong.
 */
class MmsDownloadGiveUpTest {

    private val downloader: String by lazy {
        source("app/src/main/java/com/anindra/messages/sms/MmsDownloader.kt")
    }
    private val notice: String by lazy {
        source("app/src/main/java/com/anindra/messages/sms/MmsDownloadNotice.kt")
    }
    private val receiver: String by lazy {
        source("app/src/main/java/com/anindra/messages/sms/MmsDownloadReceiver.kt")
    }

    @Test
    fun theSweepDoesNotHandASpentRowAFreshBudget() {
        assertFalse(
            "clearing the attempt count on every sweep is what re-requested a message " +
                "the carrier had already refused, on every launch",
            downloader.contains("attempts.entries.removeAll")
        )
        assertTrue(
            "the sweep must ask the budget which rows are still eligible",
            downloader.contains("budget.spent(")
        )
    }

    @Test
    fun aDownloadThatHasRunOutIsReportedRatherThanRequestedAgain() {
        assertTrue(
            "the attempt count must be the persisted budget, not a map that dies with the process",
            downloader.contains("MmsDownloadBudget.forContext(")
        )
        assertTrue(
            "a finished attempt must be recorded on the budget",
            downloader.contains("budget.recordAttempt(")
        )
        assertTrue(
            "the loop ends with a report, or the user is never told the message is lost",
            downloader.contains("MmsDownloadNotice.fail(")
        )
        assertTrue(
            "a given-up row must be remembered as failed, so later sweeps skip it",
            downloader.contains("budget.fail(")
        )
    }

    @Test
    fun theFailureNoticeOffersTheOneThingThatRearmsTheRow() {
        assertTrue(
            "the failure notice has to do something when tapped",
            notice.contains("MmsDownloadReceiver.ACTION_RETRY")
        )
        assertTrue(
            "the retry has to clear the budget, or the tap changes nothing",
            downloader.contains("fun retryFailed(") && downloader.contains("budget(context).clear(")
        )
        assertTrue(
            "the receiver has to route the tap to the retry",
            receiver.contains("ACTION_RETRY") && receiver.contains("MmsDownloader.retryFailed(")
        )
    }

    @Test
    fun theFailureNoticeIsNotAnotherOngoingSpinner() {
        val failed = notice.substringAfter("fun fail(context: Context, rowId: Long)")
        assertFalse(
            "a message that will not be fetched must not show an indeterminate progress bar",
            failed.contains("setProgress(")
        )
        assertTrue(
            "an ongoing notice on a message that is not downloading is the loop the report is about",
            failed.contains("setAutoCancel(true)")
        )
    }

    private fun source(relative: String): String {
        val file = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, relative) }
            .firstOrNull { it.isFile }
            ?: error("$relative not found")
        return file.readText()
    }
}
