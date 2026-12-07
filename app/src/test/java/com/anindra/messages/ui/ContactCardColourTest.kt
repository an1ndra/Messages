package com.anindra.messages.ui

import androidx.compose.material3.lightColorScheme
import com.anindra.messages.ui.theme.onSelectedBubble
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A selected contact card paints `selectedBubble` behind the text, so the text
 * has to switch to `onSelectedBubble` with it. The card used to keep
 * `onPrimaryContainer`, which put dark ink on the selection blue.
 */
class ContactCardColourTest {

    private val cs = lightColorScheme()

    @Test
    fun selectedCardUsesTheSelectedInkForBothLines() {
        assertEquals(cs.onSelectedBubble, contactCardTextColor(cs, isSelected = true, isMe = true))
        assertEquals(cs.onSelectedBubble, contactCardTextColor(cs, isSelected = true, isMe = false))
        assertEquals(cs.onSelectedBubble, contactCardNumberColor(cs, isSelected = true, isMe = true))
        assertEquals(cs.onSelectedBubble, contactCardNumberColor(cs, isSelected = true, isMe = false))
    }

    @Test
    fun unselectedCardsKeepTheirDirectionalInk() {
        assertEquals(cs.onPrimaryContainer, contactCardTextColor(cs, isSelected = false, isMe = true))
        assertEquals(cs.onSurface, contactCardTextColor(cs, isSelected = false, isMe = false))
        assertEquals(cs.onPrimaryContainer, contactCardNumberColor(cs, isSelected = false, isMe = true))
        assertEquals(cs.onSurfaceVariant, contactCardNumberColor(cs, isSelected = false, isMe = false))
    }
}
