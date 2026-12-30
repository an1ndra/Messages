package com.anindra.messages.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * #780: SMS Backup & Restore writes incoming MMS with a CC (type 130) entry
 * beside the sender (137) and destination (151). Treating any type outside
 * 137/151 as unverified skipped every incoming MMS from that backup.
 */
class MmsCcAddressTest {

    private fun from(value: String) = MmsSupport.Address(137, value)
    private fun to(value: String) = MmsSupport.Address(151, value)
    private fun cc(value: String) = MmsSupport.Address(130, value)
    private fun bcc(value: String) = MmsSupport.Address(129, value)

    @Test
    fun incomingMmsWithSmsBackupRestoreCcAddressStillTakesTheSender() {
        val peer = MmsSupport.peer(
            1,
            listOf(
                cc("+33661494714"),
                from("+33661494714"),
                to("+33677833582")
            ),
            1
        )
        assertEquals("+33661494714", peer)
    }

    @Test
    fun ccAndBccDoNotReplaceTheFromAsThePeer() {
        val peer = MmsSupport.peer(
            1,
            listOf(
                from("+15558887777"),
                cc("+15551112222"),
                bcc("+15553334444"),
                to("+15559990000")
            ),
            3
        )
        assertEquals("+15558887777", peer)
    }

    @Test
    fun outgoingMmsWithCcStillTakesTheToRecipient() {
        val peer = MmsSupport.peer(
            2,
            listOf(
                from("+15558887777"),
                cc("+15551112222"),
                to("+15550001111")
            ),
            1
        )
        assertEquals("+15550001111", peer)
    }
}
