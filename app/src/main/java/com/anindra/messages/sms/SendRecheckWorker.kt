package com.anindra.messages.sms

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.anindra.messages.MessagesApplication
import java.util.concurrent.TimeUnit

/**
 * Bounded re-send for an SMS the radio refused transiently (no service, or
 * the radio was off), armed by [SendRecheckScheduler] from `SmsStatusReceiver`.
 *
 * The attempt counter lives in SharedPreferences beside this scheduler — the
 * same disk-first pattern as `MmsPendingSends` — because the process can be
 * gone between the refusal and the re-check. It counts retries already
 * scheduled, so [SendRetryPolicy.MAX_RETRIES] bounds the whole episode even
 * across process deaths. A durable per-row counter in Repository would be
 * sturdier still; see docs/lane8-integrator-patches.md.
 */
internal object SendRecheckScheduler {
    private const val PREFS = "sms_send_retries"
    private const val TAG = "SendRecheck"

    fun workName(messageId: Long): String = "messages-sms-send-recheck-$messageId"

    fun attempts(context: Context, messageId: Long): Int =
        prefs(context).getInt(messageId.toString(), 0)

    fun clear(context: Context, messageId: Long) {
        prefs(context).edit().remove(messageId.toString()).apply()
    }

    /**
     * Arms one re-send of [messageId], or returns false when the retry budget
     * is spent and the caller must settle the row as failed instead.
     */
    fun start(context: Context, messageId: Long): Boolean {
        val attempt = attempts(context, messageId)
        if (!SendRetryPolicy.shouldRetry(attempt)) return false
        // commit(): the count has to survive a process death before the work
        // is enqueued, or the next refusal would spend the same attempt again.
        prefs(context).edit()
            .putInt(messageId.toString(), attempt + 1)
            .commit()
        val request = OneTimeWorkRequestBuilder<SendRecheckWorker>()
            .setInputData(workDataOf(SendRecheckWorker.KEY_MESSAGE_ID to messageId))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(androidx.work.NetworkType.NOT_REQUIRED)
                    .build()
            )
            .setInitialDelay(SendRetryPolicy.delayMinutes(attempt), TimeUnit.MINUTES)
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                SendRetryPolicy.delayMinutes(attempt),
                TimeUnit.MINUTES
            )
            .build()
        return try {
            WorkManager.getInstance(context).enqueueUniqueWork(
                workName(messageId), ExistingWorkPolicy.REPLACE, request
            )
            true
        } catch (t: Throwable) {
            Log.w(TAG, "could not arm re-send for message $messageId", t)
            false
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/**
 * Re-hands one still-"sending" SMS to the radio after a transient refusal.
 * A hand-off the framework accepts settles in `SmsStatusReceiver` as usual;
 * a refusal here arms the next bounded attempt, or fails the row once the
 * budget is spent.
 */
class SendRecheckWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val messageId = inputData.getLong(KEY_MESSAGE_ID, -1L)
        if (messageId <= 0) return Result.failure()
        val app = applicationContext as MessagesApplication
        val repo = app.repository
        val msg = repo.messageByIdSuspend(messageId) ?: run {
            SendRecheckScheduler.clear(applicationContext, messageId)
            return Result.success()
        }
        if (msg.status != "sending") {
            SendRecheckScheduler.clear(applicationContext, messageId)
            return Result.success()
        }
        val convo = repo.conversationByIdSuspend(msg.conversationId) ?: run {
            repo.markMessageStatusSuspend(messageId, "failed")
            SendRecheckScheduler.clear(applicationContext, messageId)
            return Result.failure()
        }
        // One row, one hand-off per recipient — the same shape as the manual
        // send path, so a group re-send reaches everyone it first reached.
        val recipients = repo.conversationRecipients(msg.conversationId)
            .ifEmpty { listOf(convo.address) }
        val handedOff = recipients.map { address ->
            SmsSender.send(
                applicationContext, messageId, address, msg.body,
                msg.subId, repo.settings.deliveryReportsEnabled
            )
        }.any { it }
        if (handedOff) return Result.success()
        Log.w(TAG, "re-send hand-off refused for message $messageId")
        if (!SendRecheckScheduler.start(applicationContext, messageId)) {
            repo.markMessageStatusSuspend(messageId, "failed")
            SendRecheckScheduler.clear(applicationContext, messageId)
            NotificationHelper.showSendFailed(applicationContext, convo.address)
        }
        return Result.success()
    }

    companion object {
        private const val TAG = "SendRecheck"
        const val KEY_MESSAGE_ID = "sms_send_message_id"
    }
}
