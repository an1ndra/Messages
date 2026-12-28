package com.anindra.messages.sms

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.anindra.messages.MessagesApplication
import com.anindra.messages.data.MmsSupport
import com.anindra.messages.ui.isPhoneNumber
import android.net.Uri
import java.util.concurrent.TimeUnit

/**
 * Bounded re-send for an outgoing MMS the platform could not send because
 * mobile data was off (issue #717).
 *
 * The platform reports `MMS_ERROR_NO_DATA_NETWORK` / `MMS_ERROR_DATA_DISABLED`
 * through the send callback, and the provider service does not try again when
 * data comes back. Without this the app row stays "sending" forever and the
 * provider outbox row is left behind. [SmsStatusReceiver] arms one retry at a
 * time; the prefs counter bounds the episode across process deaths, the same
 * disk-first pattern as [SendRecheckScheduler].
 *
 * `NetworkType.NOT_REQUIRED`, deliberately: the app requests no network
 * permission (see `NoNetworkPermissionTest`), so the worker cannot wait on a
 * network constraint and instead retries on an escalating backoff.
 */
internal object MmsSendRecheckScheduler {
    private const val PREFS = "mms_send_retries"
    private const val TAG = "MmsSendRecheck"

    /** Automatic re-attempts after the original hand-off, before failing the row. */
    const val MAX_RETRIES = 6

    fun workName(messageId: Long): String = "messages-mms-send-recheck-$messageId"

    fun attempts(context: Context, messageId: Long): Int =
        prefs(context).getInt(messageId.toString(), 0)

    /** Whether another automatic attempt may be armed after [attempts] already spent. */
    fun shouldRetry(attempts: Int): Boolean = attempts in 0 until MAX_RETRIES

    /** Minutes before the retry after [attempt] (0-based): 1, 2, 4, 8, 16, 30. */
    fun delayMinutes(attempt: Int): Long =
        (1L shl attempt.coerceIn(0, 5)).coerceAtMost(30L)

    fun clear(context: Context, messageId: Long) {
        prefs(context).edit().remove(messageId.toString()).apply()
        runCatching {
            WorkManager.getInstance(context).cancelUniqueWork(workName(messageId))
        }
    }

    /**
     * Arms one retry of [messageId], or returns false when the budget is spent
     * and the caller must settle the row as failed instead.
     */
    fun start(context: Context, messageId: Long): Boolean {
        val attempt = attempts(context, messageId)
        if (!shouldRetry(attempt)) return false
        // commit(): the count has to survive a process death before the work
        // is enqueued, or the next failure would spend the same attempt again.
        prefs(context).edit()
            .putInt(messageId.toString(), attempt + 1)
            .commit()
        val delay = delayMinutes(attempt)
        val request = OneTimeWorkRequestBuilder<MmsSendRecheckWorker>()
            .setInputData(workDataOf(MmsSendRecheckWorker.KEY_MESSAGE_ID to messageId))
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.NOT_REQUIRED).build()
            )
            .setInitialDelay(delay, TimeUnit.MINUTES)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, delay, TimeUnit.MINUTES)
            .build()
        return try {
            WorkManager.getInstance(context).enqueueUniqueWork(
                workName(messageId), ExistingWorkPolicy.REPLACE, request
            )
            true
        } catch (t: Throwable) {
            Log.w(TAG, "could not arm MMS re-send for message $messageId", t)
            false
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/**
 * Re-hands one still-"sending" MMS to the platform after a no-data refusal.
 * A hand-off the platform accepts settles in [SmsStatusReceiver] as usual; a
 * refusal here arms the next attempt, or fails the row once the budget is
 * spent.
 */
class MmsSendRecheckWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val messageId = inputData.getLong(KEY_MESSAGE_ID, -1L)
        if (messageId <= 0) return Result.failure()
        val app = applicationContext as MessagesApplication
        val repo = app.repository
        val msg = repo.messageByIdSuspend(messageId) ?: run {
            MmsSendRecheckScheduler.clear(applicationContext, messageId)
            return Result.success()
        }
        if (msg.status != "sending") {
            MmsSendRecheckScheduler.clear(applicationContext, messageId)
            return Result.success()
        }
        val convo = repo.conversationByIdSuspend(msg.conversationId) ?: run {
            repo.markMessageStatusSuspend(messageId, "failed")
            MmsSendRecheckScheduler.clear(applicationContext, messageId)
            return Result.failure()
        }
        val recipients = repo.conversationRecipients(msg.conversationId)
            .filter { isPhoneNumber(it) }
            .ifEmpty { listOf(convo.address) }
        val isGroupTextMms = msg.mediaType == "text" &&
            msg.transport == MmsSupport.TRANSPORT_MMS && recipients.size > 1
        val isMedia = msg.mediaType.let { it == "image" || it == "audio" || it == "video" } &&
            msg.mediaUri.isNotBlank()
        val handedOff = when {
            isGroupTextMms || (msg.mediaType == "text" &&
                msg.transport == MmsSupport.TRANSPORT_MMS) -> SmsSender.sendMms(
                applicationContext, listOf(messageId), recipients, emptyList(),
                msg.subId, msg.body
            )
            isMedia -> {
                // A multi-picture message failed as a whole, so retrying one
                // row of it has to resend every row (#364).
                val album = if (msg.sysId > 0) repo.messagesBySysId(msg.sysId) else emptyList()
                val rows = album.filter { it.mediaUri.isNotBlank() }.ifEmpty { listOf(msg) }
                SmsSender.sendMms(
                    applicationContext, rows.map { it.id }, recipients,
                    rows.map { Uri.parse(it.mediaUri) }, msg.subId,
                    rows.firstOrNull { it.body.isNotBlank() }?.body.orEmpty(),
                    rows.map { MmsSupport.outgoingMime(it.mediaType) }
                )
            }
            else -> false
        }
        if (handedOff) return Result.success()
        Log.w(TAG, "MMS re-send refused for message $messageId")
        if (!MmsSendRecheckScheduler.start(applicationContext, messageId)) {
            repo.markMessageStatusSuspend(messageId, "failed")
            MmsSendRecheckScheduler.clear(applicationContext, messageId)
            NotificationHelper.showSendFailed(applicationContext, convo.address)
        }
        return Result.success()
    }

    companion object {
        private const val TAG = "MmsSendRecheck"
        const val KEY_MESSAGE_ID = "mms_send_message_id"
    }
}
