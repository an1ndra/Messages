package com.anindra.messages.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import com.anindra.messages.MessagesApplication
import com.anindra.messages.data.SimSelection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class QuickReplyReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val address = intent.getStringExtra(EXTRA_ADDRESS) ?: return
        val from = intent.getStringExtra(EXTRA_FROM) ?: address
        if (!com.anindra.messages.data.AddressIdentity.isReplyable(address)) return
        val replyText = extractReplyText(intent) ?: return
        // NotificationHelper passes the exact id it posted under; the hashCode
        // fallback covers stale intents from before the id scheme changed
        val notificationId = intent.getIntExtra(EXTRA_NOTIF_ID, from.hashCode())

        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as MessagesApplication
                val repo = app.repository

                // The notification knows the exact conversation and line;
                // resolving by address alone filed group replies into the
                // sender's private chat on the currently-selected SIM.
                val convoId = com.anindra.messages.data.NotificationActionExtras.resolveConversationId(
                    intent.getLongExtra(EXTRA_CONVERSATION_ID, -1L),
                    repo.conversationIdForAddress(address)
                ) ?: repo.getOrCreateConversationBlocking(address)
                // Validate whichever SIM wins against the ones present: a
                // stale id (SIM swapped out) must fall back to the system
                // default, not reach createForSubscriptionId.
                val subId = SimSelection.effectiveForContext(
                    com.anindra.messages.data.NotificationActionExtras.resolveSubId(
                        intent.getIntExtra(EXTRA_SUBSCRIPTION_ID, -1),
                        repo.settings.simSubscriptionId
                    ), context
                )
                val recipients = repo.conversationRecipients(convoId)
                    .filter { com.anindra.messages.data.AddressIdentity.isReplyable(it) }
                val message = repo.sendText(convoId, replyText, subId)

                if (message != null) {
                    val handedOff = if (recipients.size > 1) {
                        // Group thread: the reply belongs to the group, over
                        // group MMS, not as a private SMS to the sender.
                        SmsSender.sendMms(context, listOf(message.id), recipients, emptyList(), subId, replyText)
                    } else {
                        SmsSender.sendChecked(
                            context, message.id, address, replyText, subId,
                            wantDeliveryReport = repo.settings.deliveryReportsEnabled
                        ) is SmsSender.SendResult.Accepted
                    }
                    if (!handedOff) {
                        repo.markMessageStatusSuspend(message.id, "failed")
                        NotificationHelper.showSendFailed(context, address)
                    } else {
                        try {
                            NotificationManagerCompat.from(context).cancel(notificationId)
                        } catch (_: SecurityException) {
                        }
                        // No writeSentToSystem here: the system Sent box write
                        // belongs to SmsStatusReceiver.sent(), after the radio
                        // confirms. Writing it at hand-off claimed a send the
                        // network could still refuse.
                    }
                }
            } catch (t: Throwable) {
                Log.w("QuickReply", "quick reply failed", t)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun extractReplyText(intent: Intent): String? {
        val results = RemoteInput.getResultsFromIntent(intent)
        return results?.getCharSequence("quick_reply")?.toString()
    }

    companion object {
        const val ACTION_REPLY = "com.anindra.messages.QUICK_REPLY"
        const val EXTRA_ADDRESS = "address"
        const val EXTRA_FROM = "from"
        const val EXTRA_NOTIF_ID = "notif_id"
        const val EXTRA_CONVERSATION_ID = com.anindra.messages.data.NotificationActionExtras.EXTRA_CONVERSATION_ID
        const val EXTRA_SUBSCRIPTION_ID = com.anindra.messages.data.NotificationActionExtras.EXTRA_SUBSCRIPTION_ID
    }
}
