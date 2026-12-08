package com.anindra.messages.sms

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A download notice cannot outlive the transfer it announces (#641).
 *
 * The notice is cancelled when the platform reports a result, and the platform
 * does not always report one: a message announced with a dead Content-Location
 * simply never answers, and the notice then stayed forever — 18 of them on one
 * phone, none of them removable. The three things pinned here are the ways out:
 * the notice expires, the user can swipe it away, and a row the app has given up
 * on is reported instead of left with a stale spinner.
 */
class MmsDownloadNoticeTimeoutTest {

    private val notice: String by lazy {
        source("app/src/main/java/com/anindra/messages/sms/MmsDownloadNotice.kt")
    }
    private val downloader: String by lazy {
        source("app/src/main/java/com/anindra/messages/sms/MmsDownloader.kt")
    }

    @Test
    fun theNoticeExpiresOnItsOwn() {
        assertTrue(
            "a notice with no cancel has to be given a deadline by the system",
            notice.contains(".setTimeoutAfter(timeoutMs)")
        )
        assertTrue(
            "ten minutes is long enough for a slow carrier and short enough to notice",
            MmsDownloadNotice.TIMEOUT_MS in 60_000L..(30 * 60_000L)
        )
    }

    @Test
    fun theUserCanRemoveIt() {
        val show = notice.substringAfter("fun show(").substringBefore("fun fail(")
        assertFalse("an ongoing notice cannot be swiped, which is what was reported", show.contains(".setOngoing(true)"))
        assertTrue(show.contains(".setOngoing(false)"))
    }

    @Test
    fun aRefusedRequestClearsTheSpinner() {
        val request = downloader.substringAfter("fun request(context: Context")
            .substringBefore("private fun startTransfer(")
        assertTrue(
            "the sweep must not leave a spinner standing for a transfer it did not start",
            request.contains("if (!started) MmsDownloadNotice.finish(context, row.id)")
        )
    }

    @Test
    fun anUnansweredRowIsReportedInsteadOfSpinningForever() {
        val sweep = downloader.substringAfter("fun requestPending(context: Context)")
        assertTrue(
            "a spent budget that never reported has to end in the failure notice",
            sweep.contains("MmsDownloadStatus.shouldReportExhausted(") &&
                sweep.contains("giveUp(")
        )
        assertTrue(
            "and the report must go through the once-only path, not a second copy of it",
            downloader.contains("if (!budget.fail(key))")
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
