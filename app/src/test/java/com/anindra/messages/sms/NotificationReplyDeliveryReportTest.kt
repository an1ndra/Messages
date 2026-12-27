package com.anindra.messages.sms

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Replying from a notification uses QuickReplyReceiver, not the chat send
 * path (#736). It must honour the Delivery reports switch the same way, or
 * the reply never receives a delivery PendingIntent and stays "Sent" forever.
 */
class NotificationReplyDeliveryReportTest {

    private val quickReply: String by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java/com/anindra/messages/sms/QuickReplyReceiver.kt") }
            .firstOrNull { it.isFile }
            ?.readText()
            ?: error("QuickReplyReceiver.kt not found")
    }

    @Test
    fun quickReplyPassesTheDeliveryReportsSwitchToSendChecked() {
        val sendCall = Regex("""SmsSender\.sendChecked\([\s\S]*?\)""")
            .findAll(quickReply)
            .map { it.value }
            .firstOrNull { it.contains("message.id") }
            ?: error("QuickReplyReceiver no longer calls SmsSender.sendChecked for 1:1 replies")
        assertTrue(
            "QuickReplyReceiver must pass the Delivery reports setting as wantDeliveryReport",
            Regex("""wantDeliveryReport\s*=\s*repo\.settings\.deliveryReportsEnabled""")
                .containsMatchIn(sendCall)
        )
    }
}
