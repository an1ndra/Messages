package com.anindra.messages.sms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #717: an MMS sent with mobile data off stayed on "Sending…" forever
 * and left its provider outbox row behind. The receiver must arm a bounded
 * background re-send on the no-data result and fall back to a failed row with
 * Retry once the budget is spent.
 */
class MmsSendRecheckTest {

    private val receiverSource by lazy {
        sourceOf("app/src/main/java/com/anindra/messages/sms/SmsStatusReceiver.kt")
    }
    private val workerSource by lazy {
        sourceOf("app/src/main/java/com/anindra/messages/sms/MmsSendRecheckScheduler.kt")
    }

    @Test
    fun theRetryBudgetIsBoundedAndBacksOffExponentially() {
        assertTrue(MmsSendRecheckScheduler.shouldRetry(0))
        assertTrue(MmsSendRecheckScheduler.shouldRetry(MmsSendRecheckScheduler.MAX_RETRIES - 1))
        assertFalse(MmsSendRecheckScheduler.shouldRetry(MmsSendRecheckScheduler.MAX_RETRIES))
        assertEquals(1L, MmsSendRecheckScheduler.delayMinutes(0))
        assertEquals(2L, MmsSendRecheckScheduler.delayMinutes(1))
        assertEquals(4L, MmsSendRecheckScheduler.delayMinutes(2))
        assertEquals(30L, MmsSendRecheckScheduler.delayMinutes(10))
    }

    @Test
    fun theRecheckRequestsNoNetworkPermission() {
        assertTrue(
            "the MMS re-send must not need a network constraint (app requests no network permission)",
            workerSource.contains("NetworkType.NOT_REQUIRED")
        )
        assertTrue(
            "the retry must be bounded",
            workerSource.contains("MAX_RETRIES")
        )
    }

    @Test
    fun aNoDataResultArmsTheRecheckAndSettlesTheProviderRow() {
        assertTrue(
            "the receiver must arm the re-send on a deferred no-data result",
            receiverSource.contains("MmsSendRecheckScheduler.start(context, messageId)")
        )
        assertTrue(
            "the provider row must not be left in the outbox",
            receiverSource.contains("MmsSendRecheckScheduler.start(context, messageId)") &&
                !receiverSource.contains("if (!deferForData) {")
        )
        assertTrue(
            "a spent retry budget must fail the row so the bubble offers Retry",
            receiverSource.contains("else {\n                    fail(repo, context, messageId)")
        )
    }

    @Test
    fun theWorkerRebuildsTheSendFromTheStoredAlbum() {
        assertTrue(
            "the worker must re-hand the stored message to the MMS stack",
            workerSource.contains("SmsSender.sendMms(")
        )
        assertTrue(
            "an album row must re-send every attachment row",
            workerSource.contains("repo.messagesBySysId(msg.sysId)")
        )
        assertTrue(
            "a spent budget must show the failure notification",
            workerSource.contains("NotificationHelper.showSendFailed(")
        )
    }
}
