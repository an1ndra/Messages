package com.anindra.messages.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The band behind a picked contact in the group picker, measured off Google
 * Messages: #CBDBF2 in the light theme. Dark keeps the palette's
 * secondaryContainer until it is measured.
 */
class GroupPickRowColorTest {

    private fun hex(c: Color) = "#%02X%02X%02X".format(
        (c.red * 255f + 0.5f).toInt(),
        (c.green * 255f + 0.5f).toInt(),
        (c.blue * 255f + 0.5f).toInt()
    )

    @Test
    fun theLightBandMatchesGoogleMessages() {
        assertEquals("#CBDBF2", hex(LightColors.groupPickSelected))
    }

    @Test
    fun darkFallsBackToThePalette() {
        assertEquals(DarkColors.secondaryContainer, DarkColors.groupPickSelected)
        assertEquals(AmoledColors.secondaryContainer, AmoledColors.groupPickSelected)
    }
}
