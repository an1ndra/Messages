package com.anindra.messages.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import com.anindra.messages.data.SettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Lane 2 (L2-01/L2-02/L2-09/L2-19): the start-chat aliases read scheme
 * roles, the dynamic-AMOLED mode blackens only the page roles, the
 * navigation bar appearance follows the app theme, and bold text steps
 * up instead of flattening to Bold.
 */
class Lane2ThemeTest {

    private val root: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "gradle/libs.versions.toml").isFile }
            ?: error("repo root not found")
    }

    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }

    @Test
    fun pickedRowAndCreateGroupFollowSchemeRoles() {
        val schemes = listOf(LightColors, DarkColors, AmoledColors, LightHighContrastColors, DarkHighContrastColors)
        schemes.forEach { scheme ->
            assertEquals(scheme.secondaryContainer, scheme.groupPickSelected)
            assertEquals(scheme.tertiaryContainer, scheme.startChatAction)
            assertEquals(scheme.onTertiaryContainer, scheme.onStartChatAction)
            assertTrue(
                "picked row text must stay readable",
                contrast(scheme.onSurface, scheme.groupPickSelected) >= 4.5f
            )
            assertTrue(
                "Create group pill must stay readable",
                contrast(scheme.onStartChatAction, scheme.startChatAction) >= 4.5f
            )
        }
    }

    @Test
    fun aliasesFollowAWallpaperSchemeInsteadOfTheSampledHexes() {
        val wallpaper = lightColorScheme(
            secondaryContainer = Color(0xFF112233),
            tertiaryContainer = Color(0xFF445566),
            onTertiaryContainer = Color(0xFF778899),
            background = Color(0xFFFDFBFF),
            surface = Color(0xFFFDFBFF)
        )
        assertEquals(Color(0xFF112233), wallpaper.groupPickSelected)
        assertEquals(Color(0xFF445566), wallpaper.startChatAction)
        assertEquals(Color(0xFF778899), wallpaper.onStartChatAction)
    }

    @Test
    fun dynamicAmoledBlackensOnlyThePageRoles() {
        val wallpaper = darkColorScheme(
            background = Color(0xFF102030),
            surface = Color(0xFF102030),
            surfaceDim = Color(0xFF102030),
            surfaceContainerLowest = Color(0xFF102030),
            surfaceContainer = Color(0xFF405060),
            primary = Color(0xFFA8C7FA)
        )
        val blackened = wallpaper.amoledBlackened()
        assertEquals(Color.Black, blackened.background)
        assertEquals(Color.Black, blackened.surface)
        assertEquals(Color.Black, blackened.surfaceDim)
        assertEquals(Color.Black, blackened.surfaceContainerLowest)
        assertEquals(Color(0xFF405060), blackened.surfaceContainer)
        assertEquals(Color(0xFFA8C7FA), blackened.primary)
    }

    @Test
    fun dynamicAmoledResolvesDarkAndBlackWithoutWallpaper() {
        assertTrue(themeIsDark(THEME_DYNAMIC_AMOLED, systemIsDark = false))
        assertTrue(themeIsDark(THEME_DYNAMIC_AMOLED, systemIsDark = true))
        val wallpaper = darkColorScheme(primary = Color(0xFFA8C7FA))
        val withWallpaper = schemeFor(
            THEME_DYNAMIC_AMOLED, A11yOptions.DISABLED, darkTheme = true, dynamic = wallpaper
        )
        assertEquals(Color.Black, withWallpaper.background)
        assertEquals(Color.Black, withWallpaper.surface)
        assertEquals(wallpaper.primary, withWallpaper.primary)
        // API < 31: no wallpaper scheme, the seeded AMOLED page still wins.
        val without = schemeFor(THEME_DYNAMIC_AMOLED, A11yOptions.DISABLED, darkTheme = true, dynamic = null)
        assertEquals(AmoledColors.background, without.background)
    }

    @Test
    fun highContrastStillOutranksDynamicAmoled() {
        val wallpaper = darkColorScheme(background = Color(0xFF102030))
        val scheme = schemeFor(
            THEME_DYNAMIC_AMOLED,
            A11yOptions(enabled = true, highContrast = true),
            darkTheme = true,
            dynamic = wallpaper
        )
        assertEquals(DarkHighContrastColors.primary, scheme.primary)
        assertEquals(SettingsStore.THEME_DYNAMIC, "dynamic")
    }

    @Test
    fun navigationBarAppearanceIsSetWithTheStatusBar() {
        val theme = File(
            root, "app/src/main/java/com/anindra/messages/ui/theme/Theme.kt"
        ).readText()
        val sideEffect = theme.substringAfter("SideEffect {")
            .substringBefore("val typography")
        assertTrue(sideEffect.contains(".isAppearanceLightStatusBars = !darkTheme"))
        assertTrue(sideEffect.contains(".isAppearanceLightNavigationBars = !darkTheme"))
        assertTrue(theme.contains("shapes = MessagesShapes"))
    }

    @Test
    fun boldStepsUpOneWeightInsteadOfFlattening() {
        assertEquals(FontWeight.Medium, steppedBoldWeight(FontWeight.Normal))
        assertEquals(FontWeight.Medium, steppedBoldWeight(FontWeight.Light))
        assertEquals(FontWeight.SemiBold, steppedBoldWeight(FontWeight.Medium))
        assertEquals(FontWeight.Bold, steppedBoldWeight(FontWeight.SemiBold))
        assertEquals(FontWeight.Bold, steppedBoldWeight(FontWeight.Bold))
        assertEquals(FontWeight.ExtraBold, steppedBoldWeight(FontWeight.ExtraBold))
        assertEquals(FontWeight.Medium, steppedBoldWeight(null))
    }

    @Test
    fun boldTypographyKeepsTheHierarchy() {
        val bold = messagesTypography(bold = true)
        // Body roles step Normal -> Medium; they must not be pinned to Bold.
        assertEquals(FontWeight.Medium, bold.bodyLarge.fontWeight)
        assertEquals(FontWeight.Medium, bold.bodyMedium.fontWeight)
        // Whatever the base weights are, stepping must preserve ordering:
        // a role that started heavier must not end up lighter.
        val plain = messagesTypography(bold = false)
        fun weightOf(w: FontWeight?) = (w ?: FontWeight.Normal).weight
        assertTrue(weightOf(bold.titleMedium.fontWeight) >= weightOf(bold.bodyLarge.fontWeight))
        assertTrue(weightOf(bold.bodyLarge.fontWeight) >= weightOf(plain.bodyLarge.fontWeight))
    }
}
