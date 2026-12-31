package com.anindra.messages.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The glossy gradient launcher icon style.
 *
 * The design stays the original bubble with three message lines and the same
 * tail; only the rendering changed to the Material-You reference look: a
 * periwinkle-to-deep-blue plate with a soft top-left glow, and a white bubble
 * fading to pale blue with blue gradient lines. The monochrome layer and both
 * adaptive-icon manifests must keep pointing at the same three layers.
 */
class LauncherIconStyleTest {

    private val app: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app") }
            .firstOrNull { File(it, "src").isDirectory }
            ?: error("app/src not found")
    }

    private fun read(rel: String) = File(app, rel).readText()

    private val background by lazy { read("src/main/res/drawable/ic_launcher_background.xml") }
    private val foreground by lazy { read("src/main/res/drawable/ic_launcher_foreground.xml") }

    @Test
    fun bothAdaptiveMipmapsUseTheRestyledLayers() {
        listOf(
            "src/main/res/mipmap-anydpi-v26/ic_launcher.xml",
            "src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml"
        ).forEach { path ->
            val xml = read(path)
            assertTrue("$path background", xml.contains("@drawable/ic_launcher_background"))
            assertTrue("$path foreground", xml.contains("@drawable/ic_launcher_foreground"))
            assertTrue("$path monochrome", xml.contains("@drawable/ic_launcher_monochrome"))
        }
    }

    @Test
    fun thePlateIsThePeriwinkleToDeepBlueGradientWithGlow() {
        assertTrue("linear gradient", background.contains("android:type=\"linear\""))
        assertTrue("periwinkle start", background.contains("#FF5B7BFF"))
        assertTrue("deep blue end", background.contains("#FF1B46E0"))
        assertTrue("soft glow uses a radial gradient", background.contains("android:type=\"radial\""))
        assertTrue("glow fades out to transparent", background.contains("#33FFFFFF") &&
            background.contains("#00FFFFFF"))
        assertFalse("flat old plate is replaced", background.contains("#0B57D0"))
    }

    @Test
    fun theBubbleKeepsItsOriginalOutlineAndNewGradient() {
        assertTrue(
            "same bubble path as the notification icon's cut-out artwork",
            foreground.contains(
                "M36,12C22.745,12 12,21.4 12,33C12,39.3 15.2,44.9 20.2,48.8V60L31.2,53.6" +
                    "C32.75,53.86 34.35,54 36,54C49.255,54 60,44.6 60,33C60,21.4 49.255,12 36,12Z"
            )
        )
        assertTrue("bubble fades white to pale blue", foreground.contains("#FFFFFFFF") &&
            foreground.contains("#FFE6EEFF"))
        // The white fill and the three blue lines are gradients, not flat paints.
        assertEquals(
            "one bubble fill + three line strokes = four gradients in the foreground",
            4,
            Regex("""<gradient""").findAll(foreground).count()
        )
        assertFalse("no flat old blue strokes remain", foreground.contains("#0B57D0"))
    }

    @Test
    fun theThreeLinesSitInTheSamePlaceAsTheThemedCutOuts() {
        val lines = Regex("""android:pathData="(M24,\d+L\d+,\d+)"""").findAll(foreground)
            .map { it.groupValues[1] }.toList()
        assertEquals(
            "line geometry must line up with ic_launcher_monochrome capsules",
            listOf("M24,28L48,28", "M24,34L44,34", "M24,40L38,40"),
            lines
        )
    }
}
