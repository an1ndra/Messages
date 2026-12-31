package com.anindra.messages.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class AppIconTest {

    private val app: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app") }
            .firstOrNull { File(it, "src").isDirectory }
            ?: error("app/src not found")
    }

    private fun read(rel: String) = File(app, rel).readText()

    @Test
    fun aliasesMapToTheRightLauncherEntry() {
        assertEquals("com.anindra.messages.MainActivityDefault",
            AppIcon.aliasFor(classic = false))
        assertEquals("com.anindra.messages.MainActivityClassic",
            AppIcon.aliasFor(classic = true))
        assertEquals(AppIcon.ALIAS_CLASSIC, AppIcon.otherAlias(false))
        assertEquals(AppIcon.ALIAS_DEFAULT, AppIcon.otherAlias(true))
    }

    @Test
    fun manifestShipsDefaultAliasEnabledAndClassicDisabled() {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File(app, "src/main/AndroidManifest.xml"))
        val aliases = doc.getElementsByTagName("activity-alias")
        val byName = (0 until aliases.length)
            .map { aliases.item(it) as org.w3c.dom.Element }
            .associateBy { it.getAttribute("android:name") }
        val default = byName[".MainActivityDefault"] ?: error("default alias missing")
        val classic = byName[".MainActivityClassic"] ?: error("classic alias missing")
        assertEquals(".MainActivity", default.getAttribute("android:targetActivity"))
        assertEquals(".MainActivity", classic.getAttribute("android:targetActivity"))
        assertEquals("true", default.getAttribute("android:enabled"))
        assertEquals("false", classic.getAttribute("android:enabled"))
        assertEquals("@mipmap/ic_launcher", default.getAttribute("android:icon"))
        assertEquals("@mipmap/ic_launcher_classic", classic.getAttribute("android:icon"))
        assertTrue(default.getElementsByTagName("action").item(0)
            .let { (it as org.w3c.dom.Element).getAttribute("android:name") }
            .contains("android.intent.action.MAIN"))
        assertTrue(classic.getElementsByTagName("category").length > 0)
    }

    @Test
    fun classicIconIsTheFlatBlueIconFrom1038() {
        val bg = read("src/main/res/drawable/ic_launcher_background_classic.xml")
        val fg = read("src/main/res/drawable/ic_launcher_foreground_classic.xml")
        val adaptive = read("src/main/res/mipmap-anydpi-v26/ic_launcher_classic.xml")
        assertTrue("flat blue plate", bg.contains("android:fillColor=\"#0B57D0\""))
        assertTrue("white bubble", fg.contains("android:fillColor=\"#FFFFFF\""))
        assertTrue("blue message lines", fg.contains("android:strokeColor=\"#0B57D0\""))
        assertTrue(adaptive.contains("@drawable/ic_launcher_background_classic"))
        assertTrue(adaptive.contains("@drawable/ic_launcher_foreground_classic"))
        assertTrue(adaptive.contains("@drawable/ic_launcher_monochrome_classic"))
    }

    @Test
    fun aboutIconLongPressSwitchesTheAliasAndRestarts() {
        val about = read("src/main/java/com/anindra/messages/ui/AboutScreen.kt")
        assertTrue("About identity must handle the long press",
            about.contains("onLongClick = {") && about.contains("waveTrigger++"))
        assertTrue("long press plays the water-wave reveal before switching",
            about.contains("repeat(3)") && about.contains("wave.animateTo") &&
                about.contains("drawCircle(") && about.contains("Stroke("))
        val main = read("src/main/java/com/anindra/messages/MainActivity.kt")
        assertTrue("About route wires the switch",
            main.contains("onSwitchIcon = {"))
        assertTrue("switch must restart the app",
            main.contains("restartWithIconChangedNotice()"))
        assertTrue("restart carries the changed notice",
            main.contains("EXTRA_APP_ICON_CHANGED"))
    }
}
