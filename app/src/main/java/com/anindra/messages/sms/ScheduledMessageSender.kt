package com.anindra.messages.sms

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.anindra.messages.MessagesApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Sends a queued message when its alarm fires, and answers the two actions the
 * schedule's ongoing card offers (#475): send it now, or drop it.
 */
class ScheduledMessageSender : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(EXTRA_ID, -1)
        val pendingResult = goAsync()
        val wakeLock = ReceiverWakeLock.acquire(context, "scheduled-send")
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as MessagesApplication
                val repo = app.repository
                when (intent.action) {
                    ACTION_CANCEL -> {
                        cancel(context, id)
                        repo.deleteScheduledMessage(id)
                        ScheduledNotifications.cancel(context, id)
                    }
                    ACTION_SEND_NOW -> {
                        // Read the row back: the card can outlive a reschedule,
                        // and the alarm's own extras would then be stale.
                        val row = repo.scheduledMessageById(id)
                        if (row == null) {
                            ScheduledNotifications.cancel(context, id)
                        } else if (row.conversationId > 0 &&
                            repo.conversationByIdSuspend(row.conversationId) == null) {
                            repo.deleteScheduledMessage(row.id)
                            ScheduledNotifications.cancel(context, id)
                        } else {
                            send(context, row.id, row.address, row.body, row.subId)
                            repo.deleteScheduledMessage(row.id)
                        }
                    }
                    else -> {
                        // The row can be gone or its chat deleted after the alarm
                        // was armed; never send a ghost from stale extras.
                        val row = repo.scheduledMessageById(id)
                        if (row != null && row.conversationId > 0 &&
                            repo.conversationByIdSuspend(row.conversationId) == null) {
                            repo.deleteScheduledMessage(row.id)
                            ScheduledNotifications.cancel(context, id)
                            return@launch
                        }
                        val address = row?.address ?: intent.getStringExtra(EXTRA_ADDRESS) ?: return@launch
                        val body = row?.body ?: intent.getStringExtra(EXTRA_BODY) ?: return@launch
                        val subId = row?.subId ?: intent.getIntExtra(EXTRA_SUB_ID, -1)
                        // send() marks the stored row failed and notifies when
                        // the hand-off is refused; the schedule entry is
                        // consumed either way, as before.
                        send(context, id, address, body, subId)
                        repo.deleteScheduledMessage(id)
                    }
                }
            } catch (e: Throwable) {
                Log.w(TAG, "scheduled send failed", e)
            } finally {
                wakeLock.safeRelease()
                pendingResult.finish()
            }
        }
    }

    private fun send(context: Context, id: Long, address: String, body: String, subId: Int): Boolean {
        try {
            return dispatch(context, address, body, subId)
        } finally {
            ScheduledNotifications.cancel(context, id)
        }
    }

    enum class RescheduleAction { SEND_NOW, SCHEDULE_FUTURE }

    companion object {
        private const val TAG = "ScheduledSend"
        const val EXTRA_ID = "scheduled_id"
        const val EXTRA_ADDRESS = "scheduled_address"
        const val EXTRA_BODY = "scheduled_body"
        const val EXTRA_SUB_ID = "scheduled_sub_id"
        private const val ACTION_SEND = "com.anindra.messages.SCHEDULED_SEND"

        /** The card's two actions. Distinct actions keep their PendingIntents
         *  distinct from the alarm's, which shares the request code. */
        const val ACTION_SEND_NOW = "com.anindra.messages.SCHEDULED_SEND_NOW"
        const val ACTION_CANCEL = "com.anindra.messages.SCHEDULED_CANCEL"

        /** A row whose time passed while the device was off is sent now; a
         *  row still in the future is re-armed. Pure so the boot decision
         *  can be unit-tested without a device. */
        fun rescheduleAction(timestamp: Long, now: Long): RescheduleAction =
            if (timestamp <= now) RescheduleAction.SEND_NOW else RescheduleAction.SCHEDULE_FUTURE

        /**
         * The hand-off itself: stores the message, then sends it. A refused
         * hand-off (`sendChecked` Rejected — `SmsSender.send` swallows its
         * exception into `false`, so a bare try/catch here never fired) marks
         * the stored row failed and posts the failure notification, instead
         * of leaving the row in "sending" forever.
         */
        internal fun dispatch(context: Context, address: String, body: String, subId: Int): Boolean {
            val repo = (context.applicationContext as MessagesApplication).repository
            val normalizedSubId = SmsSender.normalizeSubscriptionId(subId)
            var storedId: Long? = null
            var handedOff = false
            try {
                val stored = repo.sendText(
                    repo.getOrCreateConversationBlocking(address), body, normalizedSubId
                ) ?: return false
                storedId = stored.id
                handedOff = SmsSender.sendChecked(
                    context, stored.id, address, body, normalizedSubId,
                    repo.settings.deliveryReportsEnabled
                ) is SmsSender.SendResult.Accepted
                if (!handedOff) {
                    repo.markMessageStatusSuspend(stored.id, "failed")
                    NotificationHelper.showSendFailed(context, address)
                }
            } catch (e: Exception) {
                Log.w(TAG, "scheduled hand-off failed", e)
                storedId?.let { failedId ->
                    repo.markMessageStatusSuspend(failedId, "failed")
                    NotificationHelper.showSendFailed(context, address)
                }
            }
            return handedOff
        }

        /**
         * Re-arms every queued row after a reboot or update (BootReceiver):
         * future rows get a fresh alarm, past-due rows — whose alarm died
         * with the device — are sent now and their schedule entry deleted.
         * A refused past-due hand-off still consumes the entry: [dispatch]
         * has already left a failed message row the user can resend.
         */
        fun rescheduleAll(context: Context) {
            val repo = (context.applicationContext as MessagesApplication).repository
            val now = System.currentTimeMillis()
            repo.scheduledMessagesBlocking().forEach { row ->
                try {
                    when (rescheduleAction(row.timestamp, now)) {
                        RescheduleAction.SEND_NOW -> {
                            dispatch(context, row.address, row.body, row.subId)
                            repo.deleteScheduledMessage(row.id)
                            ScheduledNotifications.cancel(context, row.id)
                        }
                        RescheduleAction.SCHEDULE_FUTURE -> schedule(
                            context, row.id, row.address, row.body, row.subId, row.timestamp
                        )
                    }
                } catch (e: Throwable) {
                    Log.w(TAG, "reschedule of row ${row.id} failed", e)
                }
            }
        }

        fun schedule(context: Context, id: Long, address: String, body: String, subId: Int, triggerAtMillis: Long) {
            val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
            // The wrapped Intent is explicit (component + package) and built with
            // plain statements in the SAME method as the AlarmManager sink, so
            // CodeQL's intra-procedural explicit-intent sanitizer applies.
            val intent = Intent(context, ScheduledMessageSender::class.java)
            intent.setPackage(context.packageName)
            intent.action = ACTION_SEND
            if (address.isNotEmpty()) intent.putExtra(EXTRA_ADDRESS, address)
            if (body.isNotEmpty()) intent.putExtra(EXTRA_BODY, body)
            val normalizedSubId = if (subId > 0) subId else -1
            if (normalizedSubId > 0) intent.putExtra(EXTRA_SUB_ID, normalizedSubId)
            intent.putExtra(EXTRA_ID, id)
            val pendingIntent = PendingIntent.getBroadcast(
                context, id.toInt(), intent,
                PendingIntent.FLAG_IMMUTABLE
            )
            // setAlarmClock on API 31+ requires SCHEDULE_EXACT_ALARM (the
            // earlier assumption that it did not was wrong - device-verified
            // SecurityException at boot re-arm). When the user has not
            // granted it, fall back to an inexact allow-while-idle alarm
            // rather than failing the schedule outright.
            val canExact = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S ||
                alarmManager.canScheduleExactAlarms()
            if (canExact && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
                val showIntent = Intent(context, com.anindra.messages.MainActivity::class.java)
                showIntent.setPackage(context.packageName)
                val showPi = PendingIntent.getActivity(
                    context, id.toInt(), showIntent,
                    PendingIntent.FLAG_IMMUTABLE
                )
                val info = AlarmManager.AlarmClockInfo(triggerAtMillis, showPi)
                alarmManager.setAlarmClock(info, pendingIntent)
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent
                )
            }
        }

        fun cancel(context: Context, id: Long) {
            val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
            val pendingIntent = buildPendingIntent(context, id, "", "", -1)
            alarmManager.cancel(pendingIntent)
        }

        /** PendingIntent equality is based on the Intent's component + action
         *  + data + type (not extras), so [cancel] can pass placeholder extras
         *  and still match the same alarm that [schedule] registered. */
        private fun buildPendingIntent(
            context: Context, id: Long, address: String, body: String, subId: Int
        ): PendingIntent {
            val intent = Intent(context, ScheduledMessageSender::class.java).apply {
                setPackage(context.packageName)
                action = ACTION_SEND
                if (address.isNotEmpty()) putExtra(EXTRA_ADDRESS, address)
                if (body.isNotEmpty()) putExtra(EXTRA_BODY, body)
                if (subId > 0) putExtra(EXTRA_SUB_ID, subId)
                putExtra(EXTRA_ID, id)
            }
            return PendingIntent.getBroadcast(
                context, id.toInt(), intent,
                PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}
