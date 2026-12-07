package com.anindra.messages.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The band behind a picked contact in the group picker, measured off Google
 * Messages: #CBDBF2 in the light theme. Dark keeps the palette's
 * #343A43 in the dark one.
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
    fun theDarkBandMatchesGoogleMessages() {
        assertEquals("#343A43", hex(DarkColors.groupPickSelected))
        assertEquals("#343A43", hex(AmoledColors.groupPickSelected))
    }
}
