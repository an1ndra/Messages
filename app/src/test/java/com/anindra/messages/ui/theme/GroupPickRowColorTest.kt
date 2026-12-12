package com.anindra.messages.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The band behind a picked contact in the group picker. It derives from
 * the scheme's secondaryContainer now (not a hard-coded GM hex), so
 * wallpaper/dynamic schemes recolour it like every other surface.
 */
class GroupPickRowColorTest {

    private fun hex(c: Color) = "#%02X%02X%02X".format(
        (c.red * 255f + 0.5f).toInt(),
        (c.green * 255f + 0.5f).toInt(),
        (c.blue * 255f + 0.5f).toInt()
    )

    @Test
    fun theLightBandMatchesGoogleMessages() {
        assertEquals("#DBE2F9", hex(LightColors.groupPickSelected))
    }

    @Test
    fun theDarkBandMatchesGoogleMessages() {
        assertEquals("#3E4759", hex(DarkColors.groupPickSelected))
        assertEquals("#333A49", hex(AmoledColors.groupPickSelected)) // AMOLED secondaryContainer step
    }
}
