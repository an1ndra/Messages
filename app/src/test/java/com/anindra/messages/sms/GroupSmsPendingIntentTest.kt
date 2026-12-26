package com.anindra.messages.sms

import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GroupSmsPendingIntentTest {

    @Test
    fun pendingIntentIdentityDistinguishesGroupRecipients() {
        val a = "+15551230000"
        val b = "+15551230001"
        assertNotEquals(
            MultipartAggregation.requestCode(42L, a, 0, false),
            MultipartAggregation.requestCode(42L, b, 0, false)
        )
        assertNotEquals(
            MultipartAggregation.partDataUri(42L, a, 0, false),
            MultipartAggregation.partDataUri(42L, b, 0, false)
        )
    }

    @Test
    fun everyPartAndKindGetsAUniqueIdentityForOneRecipient() {
        val dest = "+15551230000"
        val codes = mutableSetOf<Int>()
        val uris = mutableSetOf<String>()
        for (part in 0..5) {
            for (delivered in listOf(false, true)) {
                codes.add(MultipartAggregation.requestCode(42L, dest, part, delivered))
                uris.add(MultipartAggregation.partDataUri(42L, dest, part, delivered))
            }
        }
        assertTrue(codes.size == 12)
        assertTrue(uris.size == 12)
    }

    @Test
    fun senderPassesDestinationIntoBothPartsOfThePendingIntentIdentity() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "app/src/main").isDirectory }
            ?: error("repository root not found")
        val sms = File(root, "app/src/main/java/com/anindra/messages/sms/SmsSupport.kt")
            .readText()
        assertTrue(sms.contains("partDataUri(messageId, dest, partIndex, delivered)"))
        assertTrue(sms.contains("requestCode(messageId, dest, partIndex, delivered)"))
    }
}
