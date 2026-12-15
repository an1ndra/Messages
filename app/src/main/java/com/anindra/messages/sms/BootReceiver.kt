package com.anindra.messages.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** A boot and an app update wipe the notification shade, and the launcher
 *  badge sums the numbers of the app's live notifications — so unread
 *  messages that survived in the database lost their badge with them (#345,
 *  "the phone turned off and on again; the counter no longer shows any
 *  number"). Re-post one silent notification per unread conversation. */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return

        val pendingResult = goAsync()
        val wakeLock = ReceiverWakeLock.acquire(context, "badge-repost")
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                NotificationHelper.repostUnread(context)
                // Alarms do not survive a reboot either (the shade sync below
                // assumed they did): re-arm future rows and send past-due
                // ones now, before the cards are reconciled against the
                // rows that remain.
                ScheduledMessageSender.rescheduleAll(context)
                // A reboot or an update also wipes the schedule countdown cards (#475).
                ScheduledNotifications.sync(context)
            } catch (t: Throwable) {
                Log.w("BootReceiver", "boot reconciliation failed", t)
            } finally {
                wakeLock.safeRelease()
                pendingResult.finish()
            }
        }
    }
}
