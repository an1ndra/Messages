package com.anindra.messages.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The start-chat surfaces, measured on Google Messages in both schemes: white
 * cards in light; in dark the To field sits on the page colour (#1E1F20), the
 * result rows a step darker (#131314), the group-name field a step lighter
 * (#333537), and the picked-row band is #343A43.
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
        assertEquals("#131314", hex(DarkColors.startChatListRow))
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
        assertEquals("#000000", hex(AmoledColors.startChatListRow))
        assertEquals("#232323", hex(AmoledColors.groupNameField))
    }
}
