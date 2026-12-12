package com.anindra.messages.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The start-chat surfaces. The flow opens on the conversation list's page role,
 * so in dark the field and the result rows sit one step above it instead of the
 * rows matching Google Messages' measured page colour; light keeps the white
 * cards, and the group-name field and picked-row band are still the measured
 * ones.
 */
class StartChatSurfaceColorTest {

    private fun hex(c: Color) = "#%02X%02X%02X".format(
        (c.red * 255f + 0.5f).toInt(),
        (c.green * 255f + 0.5f).toInt(),
        (c.blue * 255f + 0.5f).toInt()
    )

    @Test
    fun lightKeepsTheWhiteCards() {
        assertEquals("#FFFFFF", hex(LightColors.startChatField))
        assertEquals("#FFFFFF", hex(LightColors.startChatListRow))
        assertEquals("#FFFFFF", hex(LightColors.groupNameField))
    }

    @Test
    fun darkMatchesTheMeasuredSurfaces() {
        assertEquals("#1E1F20", hex(DarkColors.startChatField))
        assertEquals("#1E1F20", hex(DarkColors.startChatListRow))
        assertEquals("#333537", hex(DarkColors.groupNameField))
        assertEquals("#3E4759", hex(DarkColors.groupPickSelected)) // secondaryContainer-derived (dynamic-safe)
    }

    @Test
    fun theRecipientPillStaysVisibleInBothSchemes() {
        assertEquals("#F0F4F9", hex(LightColors.startChatChip))
        assertEquals("#28292C", hex(DarkColors.startChatChip))
    }

    @Test
    fun theFieldKeepsAnOutlineInDarkOnly() {
        assertEquals(null, LightColors.startChatFieldBorder)
        assertEquals(DarkColors.outlineVariant, DarkColors.startChatFieldBorder)
        assertEquals(AmoledColors.outlineVariant, AmoledColors.startChatFieldBorder)
    }

    @Test
    fun amoledKeepsItsOwnSteps() {
        assertEquals("#111111", hex(AmoledColors.startChatField))
        assertEquals("#111111", hex(AmoledColors.startChatListRow))
        assertEquals("#232323", hex(AmoledColors.groupNameField))
    }
}
