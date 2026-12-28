package com.anindra.messages.sms

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.util.Log
import com.anindra.messages.MessagesApplication
import com.anindra.messages.data.Repository
import com.anindra.messages.mms.transport.SystemMmsTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/** Confirms SMS/MMS delivery results and updates the stored message row. */
class SmsStatusReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val messageId = intent.getLongExtra(EXTRA_MESSAGE_ID, -1L)
        val action = intent.action
        // getResultCode() is only valid on the receiver thread; snapshot before goAsync().
        val resultCodeSnapshot = resultCode
        MmsTrace.i(
            "MmsSend",
            "receiver fired action=$action messageId=$messageId code=$resultCodeSnapshot " +
                "trId=${intent.getStringExtra(SystemMmsTransport.EXTRA_TRANSACTION_ID)}"
        )

        val app = context.applicationContext as MessagesApplication
        val repo = app.repository
        val pending = goAsync()
        val wakeLock = ReceiverWakeLock.acquire(context, "sms-status")
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                when {
                    action == SystemMmsTransport.ACTION_SEND_SENT -> mms(
                        repo, context, intent, resultCodeSnapshot
                    )
                    action == ACTION_SMS_DELIVERED -> deliveredEvent(
                        repo, context, intent, resultCodeSnapshot
                    )
                    else -> sentEvent(repo, context, intent, resultCodeSnapshot)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "status handling failed action=$action", t)
            } finally {
                wakeLock.safeRelease()
                pending.finish()
            }
        }
    }

    /**
     * MMS result: move the provider outbox row to Sent/Failed and drop the
     * composed PDU file. The app row is updated by status alone — unlike SMS an
     * MMS must never be mirrored into the SMS sent box (#91).
     */
    private suspend fun mms(
        repo: Repository,
        context: Context,
        intent: Intent,
        resultCode: Int
    ) {
        val transactionId = intent.getStringExtra(SystemMmsTransport.EXTRA_TRANSACTION_ID)
        val httpStatus = intent.getIntExtra(android.telephony.SmsManager.EXTRA_MMS_HTTP_STATUS, 0)
        MmsTrace.i("MmsSend", "MMS send finished: code=$resultCode httpStatus=$httpStatus trId=$transactionId")
        // The location is the PDU file's name inside the staging dir; only the
        // name is used, so an extra cannot point outside it.
        intent.getStringExtra(SystemMmsTransport.EXTRA_LOCATION)
            ?.let { File(File(context.cacheDir, "mms-staging"), File(it).name).delete() }
        if (transactionId == null) {
            MmsTrace.w("MmsSend", "MMS result carried no transaction id; row not settled")
            return
        }
        // Classify like the download path does: a send that only failed because
        // there is no data network yet is deferred (row stays in the outbox,
        // app row stays "sending"), not failed permanently.
        val disposition = MmsSender.sendDisposition(resultCode, httpStatus)
        val deferForData = disposition ==
            com.anindra.messages.data.MmsRetry.SendDisposition.RETRY_WAIT_FOR_DATA
        val sent = disposition == com.anindra.messages.data.MmsRetry.SendDisposition.SENT
        // Always take the provider row out of the outbox. A deferred no-data
        // result used to leave it there while the app row stayed "sending"
        // forever (#717); the retry below hands over a fresh row instead.
        MmsPendingSends.rowOf(context, transactionId)?.let { row ->
            runCatching {
                context.contentResolver.update(
                    row,
                    ContentValues().apply {
                        put(
                            Telephony.Mms.MESSAGE_BOX,
                            if (sent) Telephony.Mms.MESSAGE_BOX_SENT
                            else Telephony.Mms.MESSAGE_BOX_FAILED
                        )
                    }, null, null
                )
            }.onFailure { MmsTrace.w("MmsSend", "could not move provider row to its final box", it) }
        } ?: MmsTrace.w("MmsSend", "no provider row for trId=$transactionId")
        val messageId = MmsPendingSends.take(context, transactionId) ?: return
        MmsTrace.i("MmsSend", "MMS result applied id=$messageId disposition=$disposition")
        when {
            sent -> {
                MmsSendRecheckScheduler.clear(context, messageId)
                repo.markMessageStatusSuspend(messageId, "sent")
            }
            deferForData -> {
                // Data is off: arm a bounded background re-send. If the budget
                // is spent, settle as failed so the bubble offers Retry (#717)
                // instead of sitting on "Sending…" forever.
                if (MmsSendRecheckScheduler.start(context, messageId)) {
                    repo.markMessageStatusSuspend(messageId, "sending")
                } else {
                    fail(repo, context, messageId)
                }
            }
            else -> fail(repo, context, messageId)
        }
    }

    private fun eventFor(
        delivered: Boolean,
        classification: SendRetryPolicy.Classification
    ): MultipartAggregation.Event = when {
        delivered -> when (classification) {
            SendRetryPolicy.Classification.SUCCESS -> MultipartAggregation.Event.DELIVERED_OK
            SendRetryPolicy.Classification.TRANSIENT -> MultipartAggregation.Event.DELIVERED_TRANSIENT
            SendRetryPolicy.Classification.PERMANENT -> MultipartAggregation.Event.DELIVERED_PERMANENT
        }
        else -> when (classification) {
            SendRetryPolicy.Classification.SUCCESS -> MultipartAggregation.Event.SENT_OK
            SendRetryPolicy.Classification.TRANSIENT -> MultipartAggregation.Event.SENT_TRANSIENT
            SendRetryPolicy.Classification.PERMANENT -> MultipartAggregation.Event.SENT_PERMANENT
        }
    }

    private fun partExtras(intent: Intent): Pair<Int, Int> =
        intent.getIntExtra(EXTRA_EXPECTED_PARTS, 1).coerceAtLeast(1) to
            intent.getIntExtra(EXTRA_PART_INDEX, 0).coerceAtLeast(0)

    /**
     * One part's sent report. The row settles only when every expected part
     * has reported: all-ok sends it, a permanent (or mixed) failure fails it,
     * and a failure where no part got through and every failure was transient
     * (NO_SERVICE / RADIO_OFF) arms the bounded re-send instead of failing.
     */
    private suspend fun sentEvent(repo: Repository, context: Context, intent: Intent, resultCode: Int) {
        val messageId = intent.getLongExtra(EXTRA_MESSAGE_ID, -1L)
        if (messageId <= 0) return
        val classification = SendRetryPolicy.classify(resultCode)
        val (expected, partIndex) = partExtras(intent)
        val pendingKey = SmsPendingSends.keyFor(
            messageId, intent.getStringExtra(EXTRA_DEST_ADDRESS).orEmpty()
        )
        val state = SmsPendingSends.record(
            context, pendingKey, eventFor(delivered = false, classification = classification),
            partIndex, expectedPartsFallback = expected
        )
        when (MultipartAggregation.sentOutcome(state)) {
            MultipartAggregation.Outcome.PENDING -> Unit
            MultipartAggregation.Outcome.ALL_OK -> {
                if (!state.expectDelivered) SmsPendingSends.clear(context, pendingKey)
                SendRecheckScheduler.clear(context, messageId)
                sent(repo, messageId)
            }
            MultipartAggregation.Outcome.TRANSIENT_FAILURE -> {
                SmsPendingSends.clear(context, pendingKey)
                val retryable = SendRetryPolicy.retryableWholeMessage(
                    state.sentOk, state.sentTransient, state.sentPermanent
                )
                if (retryable && SendRecheckScheduler.start(context, messageId)) {
                    Log.i(TAG, "transient refusal for $messageId; re-send armed")
                } else {
                    fail(repo, context, messageId)
                }
            }
            MultipartAggregation.Outcome.PERMANENT_FAILURE,
            MultipartAggregation.Outcome.MIXED_FAILURE -> {
                SmsPendingSends.clear(context, pendingKey)
                fail(repo, context, messageId)
            }
        }
    }

    /**
     * One part's delivery report. All-ok marks the row delivered; a permanent
     * delivery failure fails it (the previous behaviour); a transient one
     * leaves the row "sent" — the message went out, only its report was lost,
     * and re-sending the body would deliver it twice.
     */
    private suspend fun deliveredEvent(
        repo: Repository, context: Context, intent: Intent, resultCode: Int
    ) {
        val messageId = intent.getLongExtra(EXTRA_MESSAGE_ID, -1L)
        if (messageId <= 0) return
        val classification = SendRetryPolicy.classify(resultCode)
        val (expected, partIndex) = partExtras(intent)
        val pendingKey = SmsPendingSends.keyFor(
            messageId, intent.getStringExtra(EXTRA_DEST_ADDRESS).orEmpty()
        )
        val state = SmsPendingSends.record(
            context, pendingKey, eventFor(delivered = true, classification = classification),
            partIndex, expectedPartsFallback = expected, expectDeliveredFallback = true
        )
        when (MultipartAggregation.deliveredOutcome(state)) {
            MultipartAggregation.Outcome.PENDING -> Unit
            MultipartAggregation.Outcome.ALL_OK -> {
                SmsPendingSends.clear(context, pendingKey)
                SendRecheckScheduler.clear(context, messageId)
                repo.markMessageStatusSuspend(messageId, "delivered")
            }
            MultipartAggregation.Outcome.PERMANENT_FAILURE -> {
                SmsPendingSends.clear(context, pendingKey)
                fail(repo, context, messageId)
            }
            MultipartAggregation.Outcome.TRANSIENT_FAILURE,
            MultipartAggregation.Outcome.MIXED_FAILURE -> {
                SmsPendingSends.clear(context, pendingKey)
                Log.i(TAG, "transient delivery-report loss for $messageId; row stays sent")
            }
        }
    }

    private suspend fun sent(repo: Repository, messageId: Long) {
        // Fetch the row + parent conversation once, then run the two writes and
        // (if applicable) the system provider write inside a single coroutine.
        // Previously each step was its own suspending hop, which could hold
        // the PendingResult across multiple executor round-trips and exceed
        // the ~10s goAsync() timeout, leaving rows stuck in "sending".
        repo.markMessageStatusSuspend(messageId, "sent")
        val msg = repo.messageByIdSuspend(messageId) ?: return
        if (msg.mediaType == "text") {
            val convo = repo.conversationByIdSuspend(msg.conversationId) ?: return
            repo.writeSentToSystem(convo.address, msg.body, msg.subId)
        }
    }

    private suspend fun fail(repo: Repository, context: Context, messageId: Long) {
        SendRecheckScheduler.clear(context, messageId)
        MmsSendRecheckScheduler.clear(context, messageId)
        repo.markMessageStatusSuspend(messageId, "failed")
        val msg = repo.messageByIdSuspend(messageId) ?: return
        val convo = repo.conversationByIdSuspend(msg.conversationId) ?: return
        NotificationHelper.showSendFailed(context, convo.address)
    }

    companion object {
        private const val TAG = "SmsStatus"
        const val ACTION_SMS_SENT = "com.anindra.messages.SMS_SENT"
        const val ACTION_SMS_DELIVERED = "com.anindra.messages.SMS_DELIVERED"
        const val EXTRA_MESSAGE_ID = "mid"
        const val EXTRA_DEST_ADDRESS = "dest_address"
        const val EXTRA_EXPECTED_PARTS = "expected_parts"
        const val EXTRA_PART_INDEX = "part_index"
    }
}
