package com.anindra.messages.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The attach tray is built from Material 3 roles rather than picked colours:
 * a surfaceContainer panel, cards one tonal step above it, onSurfaceVariant
 * icons and labels, and the M3 large corner / 24dp icon sizes.
 */
class AttachTrayMaterialTest {

    private val source: String by lazy {
        val app = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app") }
            .firstOrNull { File(it, "src").isDirectory }
            ?: error("app/src not found")
        File(app, "src/main/java/com/anindra/messages/ui/AttachTray.kt").readText()
    }

    @Test
    fun noHardColoursInTheTray() {
        assertFalse(
            "the tray must use scheme roles, not a colour literal",
            Regex("""Color\(0x""").containsMatchIn(source)
        )
    }

    @Test
    fun theTonalLadderIsTheMaterialOne() {
        // Panel and cards both use the composer pill's colour.
        assertTrue(".background(colors.inputPill)" in source)
        assertTrue("color = colors.inputPill" in source)
        assertTrue("tint = colors.onSurfaceVariant" in source)
        assertTrue("color = colors.onSurfaceVariant" in source)
    }

    @Test
    fun theShapesAreTheMaterialOnes() {
        assertTrue("RoundedCornerShape(AttachTrayMetrics.CORNER_DP.dp)" in source)
        assertTrue(".size(AttachTrayMetrics.ICON_DP.dp)" in source)
        assertTrue("const val ICON_DP = 24f" in source)
        assertTrue("const val CORNER_DP = 16f" in source)
    }
}
