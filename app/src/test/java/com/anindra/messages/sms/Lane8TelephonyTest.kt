package com.anindra.messages.sms

import com.anindra.messages.data.SimCard
import com.anindra.messages.data.SimSelection
import com.anindra.messages.data.SimSwitcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Lane 8 (audit L8-01..L8-15): telephony reliability.
 *
 * The platform callbacks cannot be driven from plain JUnit, so the decisions
 * are pinned here as pure logic — multipart aggregation, the boot
 * reschedule decision, subscription extraction, timestamp grouping, and the
 * transient/permanent result-code split — plus source wiring for the
 * receiver hand-offs themselves. The device side is
 * scripts/test-audit-lane8-telephony.sh.
 */
class Lane8TelephonyTest {

    private fun sim(id: Int, slot: Int) = SimCard(id, slot, null, null, null, null, false)

    // ---- Multipart aggregation (L8-01) ----

    private fun state(expected: Int = 3) =
        MultipartAggregation.State(expectedParts = expected, expectDelivered = true)

    @Test
    fun aMultipartSendStaysPendingUntilEveryPartReports() {
        var s = MultipartAggregation.record(state(), MultipartAggregation.Event.SENT_OK, 0)
        assertEquals(MultipartAggregation.Outcome.PENDING, MultipartAggregation.sentOutcome(s))
        s = MultipartAggregation.record(s, MultipartAggregation.Event.SENT_OK, 1)
        assertEquals(MultipartAggregation.Outcome.PENDING, MultipartAggregation.sentOutcome(s))
        s = MultipartAggregation.record(s, MultipartAggregation.Event.SENT_OK, 2)
        assertEquals(MultipartAggregation.Outcome.ALL_OK, MultipartAggregation.sentOutcome(s))
        assertEquals(3, s.sentOk)
    }

    @Test
    fun aDuplicatePartReportCannotDoubleCountOrFlipTheOutcome() {
        var s = MultipartAggregation.record(state(), MultipartAggregation.Event.SENT_OK, 0)
        s = MultipartAggregation.record(s, MultipartAggregation.Event.SENT_PERMANENT, 0)
        assertEquals(1, s.sentOk)
        assertEquals(0, s.sentPermanent)
    }

    @Test
    fun aPermanentPartFailureFailsTheWholeSend() {
        var s = MultipartAggregation.record(state(), MultipartAggregation.Event.SENT_OK, 0)
        s = MultipartAggregation.record(s, MultipartAggregation.Event.SENT_PERMANENT, 1)
        s = MultipartAggregation.record(s, MultipartAggregation.Event.SENT_OK, 2)
        assertEquals(
            MultipartAggregation.Outcome.PERMANENT_FAILURE,
            MultipartAggregation.sentOutcome(s)
        )
    }

    @Test
    fun transientOnlyAndMixedSentOutcomesAreDistinguished() {
        var t = MultipartAggregation.record(state(2), MultipartAggregation.Event.SENT_TRANSIENT, 0)
        t = MultipartAggregation.record(t, MultipartAggregation.Event.SENT_TRANSIENT, 1)
        assertEquals(MultipartAggregation.Outcome.TRANSIENT_FAILURE, MultipartAggregation.sentOutcome(t))

        var m = MultipartAggregation.record(state(2), MultipartAggregation.Event.SENT_OK, 0)
        m = MultipartAggregation.record(m, MultipartAggregation.Event.SENT_TRANSIENT, 1)
        assertEquals(MultipartAggregation.Outcome.MIXED_FAILURE, MultipartAggregation.sentOutcome(m))
    }

    @Test
    fun deliveredReportsAggregateSeparatelyFromSentReports() {
        var s = MultipartAggregation.record(state(2), MultipartAggregation.Event.SENT_OK, 0)
        s = MultipartAggregation.record(s, MultipartAggregation.Event.SENT_OK, 1)
        assertEquals(MultipartAggregation.Outcome.ALL_OK, MultipartAggregation.sentOutcome(s))
        assertEquals(
            MultipartAggregation.Outcome.PENDING,
            MultipartAggregation.deliveredOutcome(s)
        )
        s = MultipartAggregation.record(s, MultipartAggregation.Event.DELIVERED_OK, 0)
        s = MultipartAggregation.record(s, MultipartAggregation.Event.DELIVERED_OK, 1)
        assertEquals(
            MultipartAggregation.Outcome.ALL_OK,
            MultipartAggregation.deliveredOutcome(s)
        )
    }

    @Test
    fun outOfRangePartsAreIgnored() {
        val s = MultipartAggregation.record(state(2), MultipartAggregation.Event.SENT_OK, 5)
        assertEquals(0, s.sentOk)
        assertEquals(MultipartAggregation.Outcome.PENDING, MultipartAggregation.sentOutcome(s))
    }

    @Test
    fun everyPartAndKindGetsAUniqueRequestCodeAndDataUri() {
        val dest = "+15551230000"
        val codes = mutableSetOf<Int>()
        val uris = mutableSetOf<String>()
        for (part in 0..5) {
            for (delivered in listOf(false, true)) {
                codes.add(MultipartAggregation.requestCode(42L, dest, part, delivered))
                uris.add(MultipartAggregation.partDataUri(42L, dest, part, delivered))
            }
        }
        assertEquals(12, codes.size)
        assertEquals(12, uris.size)
        assertTrue(
            MultipartAggregation.requestCode(42L, dest, 0, false) !=
                MultipartAggregation.requestCode(43L, dest, 0, false)
        )
        // A group text reuses one message id per recipient; both the persisted
        // counters and the PendingIntent identity must differ across
        // destinations, because PendingIntent equality ignores extras.
        assertTrue(
            SmsPendingSends.keyFor(42L, "+15551230000") !=
                SmsPendingSends.keyFor(42L, "+15551230001")
        )
        assertEquals(
            SmsPendingSends.keyFor(42L, "+15551230000"),
            SmsPendingSends.keyFor(42L, "+15551230000")
        )
        assertTrue(
            MultipartAggregation.requestCode(42L, "+15551230000", 0, false) !=
                MultipartAggregation.requestCode(42L, "+15551230001", 0, false)
        )
        assertTrue(
            MultipartAggregation.partDataUri(42L, "+15551230000", 0, false) !=
                MultipartAggregation.partDataUri(42L, "+15551230001", 0, false)
        )
    }

    // ---- Boot reschedule decision (L8-04) ----

    @Test
    fun pastDueRowsSendNowAndFutureRowsRearm() {
        assertEquals(
            ScheduledMessageSender.RescheduleAction.SEND_NOW,
            ScheduledMessageSender.rescheduleAction(999L, 1_000L)
        )
        assertEquals(
            ScheduledMessageSender.RescheduleAction.SEND_NOW,
            ScheduledMessageSender.rescheduleAction(1_000L, 1_000L)
        )
        assertEquals(
            ScheduledMessageSender.RescheduleAction.SCHEDULE_FUTURE,
            ScheduledMessageSender.rescheduleAction(1_001L, 1_000L)
        )
    }

    // ---- Subscription extraction (L8-11) ----

    @Test
    fun subscriptionExtractionTakesTheFirstPositiveValueInKeyOrder() {
        assertEquals(
            listOf(
                "subscription",
                "android.telephony.extra.SUBSCRIPTION_INDEX",
                "phone",
                "simId"
            ),
            SubscriptionIdExtractor.KEYS
        )
        assertEquals(7, SubscriptionIdExtractor.firstPositive(listOf(-1, 0, 7, 3)))
        assertEquals(-1, SubscriptionIdExtractor.firstPositive(listOf(-1, 0)))
        assertEquals(-1, SubscriptionIdExtractor.firstPositive(emptyList()))
    }

    // ---- Incoming grouping (L8-12) ----

    @Test
    fun groupingBucketsByAddressAndTimestampMinute() {
        assertEquals(0L, IncomingGrouping.bucket(0L))
        assertEquals(0L, IncomingGrouping.bucket(59_999L))
        assertEquals(1L, IncomingGrouping.bucket(60_000L))
        assertEquals(
            IncomingGrouping.key("+15551230000", 61_000L),
            IncomingGrouping.key("+15551230000", 119_000L)
        )
        assertTrue(
            IncomingGrouping.key("+15551230000", 61_000L) !=
                IncomingGrouping.key("+15551230000", 121_000L)
        )
        assertTrue(
            IncomingGrouping.key("+15551230000", 61_000L) !=
                IncomingGrouping.key("+15551230001", 61_000L)
        )
    }

    // ---- Result-code classification and bounded retry (L8-07) ----

    @Test
    fun onlyNoServiceAndRadioOffAreTransient() {
        assertEquals(
            SendRetryPolicy.Classification.SUCCESS,
            SendRetryPolicy.classify(SendRetryPolicy.RESULT_OK)
        )
        assertEquals(
            SendRetryPolicy.Classification.TRANSIENT,
            SendRetryPolicy.classify(SendRetryPolicy.RESULT_ERROR_NO_SERVICE)
        )
        assertEquals(
            SendRetryPolicy.Classification.TRANSIENT,
            SendRetryPolicy.classify(SendRetryPolicy.RESULT_ERROR_RADIO_OFF)
        )
        for (code in listOf(0, 1, 3, 5, 6, 72)) {
            assertEquals(
                "code $code must be permanent",
                SendRetryPolicy.Classification.PERMANENT,
                SendRetryPolicy.classify(code)
            )
        }
    }

    @Test
    fun retriesAreBoundedAndBackOff() {
        assertTrue(SendRetryPolicy.shouldRetry(0))
        assertTrue(SendRetryPolicy.shouldRetry(SendRetryPolicy.MAX_RETRIES - 1))
        assertFalse(SendRetryPolicy.shouldRetry(SendRetryPolicy.MAX_RETRIES))
        assertFalse(SendRetryPolicy.shouldRetry(-1))
        assertEquals(1L, SendRetryPolicy.delayMinutes(0))
        assertEquals(2L, SendRetryPolicy.delayMinutes(1))
        assertEquals(4L, SendRetryPolicy.delayMinutes(2))
        assertEquals(15L, SendRetryPolicy.delayMinutes(10))
    }

    @Test
    fun onlyAnAllTransientFailureIsRetryableAsAWholeMessage() {
        assertTrue(SendRetryPolicy.retryableWholeMessage(0, 2, 0))
        assertFalse(SendRetryPolicy.retryableWholeMessage(1, 1, 0))
        assertFalse(SendRetryPolicy.retryableWholeMessage(0, 1, 1))
        assertFalse(SendRetryPolicy.retryableWholeMessage(0, 0, 0))
    }

    // ---- SIM normalization (L8-02, L8-15) ----

    @Test
    fun nonPositiveSubscriptionIdsNormalizeToTheDefault() {
        assertEquals(-1, SimSelection.normalize(0))
        assertEquals(-1, SimSelection.normalize(-5))
        assertEquals(3, SimSelection.normalize(3))
        assertEquals(-1, SmsSender.normalizeSubscriptionId(0))
        assertEquals(7, SmsSender.normalizeSubscriptionId(7))
        val sims = listOf(sim(1, 0))
        assertEquals(-1, SimSelection.effective(0, sims))
        assertEquals(sim(1, 0), SimSwitcher.next(0, sims))
        assertEquals(0, SimSwitcher.selectedIndex(0, sims))
    }

    // ---- Receiver wiring ----

    @Test
    fun multipartSendsBuildOnePendingIntentPerPart() {
        val sms = src("sms/SmsSupport.kt")
        assertTrue(sms.contains("ArrayList<PendingIntent>(parts.size)"))
        assertTrue(sms.contains("SmsStatusReceiver.EXTRA_EXPECTED_PARTS"))
        assertTrue(sms.contains("SmsStatusReceiver.EXTRA_PART_INDEX"))
        assertTrue(sms.contains("SmsPendingSends.remember(context, pendingKey, parts.size"))
        assertTrue(sms.contains("SmsPendingSends.keyFor(messageId, dest)"))
        assertTrue(sms.contains("partDataUri(messageId, dest, partIndex, delivered)"))
        assertTrue(sms.contains("requestCode(messageId, dest, partIndex, delivered)"))
        assertFalse("the single shared sent PendingIntent is gone", sms.contains("ArrayList(listOf(sent))"))
    }

    @Test
    fun scheduledSendsSurfaceRefusedHandOffsAndBootReschedules() {
        val sender = src("sms/ScheduledMessageSender.kt")
        assertTrue(sender.contains("SmsSender.SendResult.Accepted"))
        assertTrue(sender.contains("NotificationHelper.showSendFailed(context, address)"))
        assertTrue(sender.contains("fun rescheduleAll(context: Context)"))
        assertTrue(sender.contains("RescheduleAction.SEND_NOW ->"))
        val boot = src("sms/BootReceiver.kt")
        assertTrue(boot.contains("ScheduledMessageSender.rescheduleAll(context)"))
        // reschedule first, then reconcile the cards against what remains
        assertTrue(
            boot.indexOf("rescheduleAll") < boot.indexOf("ScheduledNotifications.sync")
        )
    }

    @Test
    fun quickReplyValidatesTheSimAndNeverWritesTheSentBoxEarly() {
        val quick = src("sms/QuickReplyReceiver.kt")
        assertTrue(quick.contains("SimSelection.effectiveForContext"))
        assertTrue(quick.contains("NotificationHelper.showSendFailed(context, address)"))
        assertFalse(
            "the pre-confirmation system write is deleted; SmsStatusReceiver.sent() owns it",
            quick.contains("repo.writeSentToSystem(")
        )
    }

    @Test
    fun statusHandlingCatchesThrowableClassifiesAndArmsTheBoundedRecheck() {
        val status = src("sms/SmsStatusReceiver.kt")
        assertTrue(status.contains("catch (t: Throwable)"))
        assertTrue(status.contains("SendRetryPolicy.classify(resultCode)"))
        assertTrue(status.contains("MultipartAggregation.sentOutcome(state)"))
        assertTrue(status.contains("SendRecheckScheduler.start(context, messageId)"))
        val worker = src("sms/SendRecheckWorker.kt")
        assertTrue(worker.contains("NetworkType.NOT_REQUIRED"))
        assertTrue(worker.contains("SendRetryPolicy.shouldRetry(attempt)"))
        assertTrue(worker.contains("class SendRecheckWorker"))
    }

    @Test
    fun markReadAndWakeLockSurviveTheReceiverWindow() {
        val markRead = src("sms/MarkReadReceiver.kt")
        assertTrue(markRead.contains("goAsync()"))
        assertTrue(markRead.contains("pendingResult.finish()"))
        assertTrue(src("sms/ReceiverWakeLock.kt").contains("Chunk note"))
    }

    @Test
    fun incomingReceiversShareExtractionAndSafeGrouping() {
        val mms = src("sms/MmsReceiver.kt")
        assertTrue(mms.contains("SubscriptionIdExtractor.fromIntent(intent)"))
        assertFalse(mms.contains("getIntExtra(\"subscription\""))
        val smsRecv = src("sms/SmsReceiver.kt")
        assertTrue(smsRecv.contains("SubscriptionIdExtractor.fromIntent(intent)"))
        assertTrue(smsRecv.contains("IncomingGrouping.key(it.first, it.third)"))
        assertTrue(smsRecv.contains("mapNotNull"))
        assertTrue(smsRecv.contains("dropped"))
        assertFalse("no force-unwrap of PDU fields", smsRecv.contains("!!"))
    }

    private fun src(path: String): String {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "app/src/main").isDirectory }
            ?: error("repository root not found")
        return File(root, "app/src/main/java/com/anindra/messages/$path").readText()
    }
}
