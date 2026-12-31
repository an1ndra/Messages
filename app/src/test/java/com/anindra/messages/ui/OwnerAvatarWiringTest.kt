package com.anindra.messages.ui

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import com.anindra.messages.data.SettingsStore
import com.anindra.messages.ui.theme.A11yOptions
import com.anindra.messages.ui.theme.schemeFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The owner's avatar and the sheet behind a long press on it.
 *
 * The store is unit-tested in `OwnerAvatarStoreTest`; these pin the wiring that
 * unit tests cannot reach — that the gesture opens the sheet without stealing
 * the tap, that the avatar draws through the one precedence, and that removing
 * the photo is only offered when this app owns one (a device profile photo is
 * not something it can erase).
 */
class OwnerAvatarWiringTest {

    private fun source(relative: String): String {
        val file = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, relative) }
            .firstOrNull { it.isFile }
            ?: error("$relative not found")
        return file.readText()
    }

    private val screen: String by lazy {
        source("app/src/main/java/com/anindra/messages/ui/ConversationsScreen.kt")
    }
    private val sheet: String by lazy {
        source("app/src/main/java/com/anindra/messages/ui/OwnerProfileSheet.kt")
    }
    private val components: String by lazy {
        source("app/src/main/java/com/anindra/messages/ui/Components.kt")
    }

    @Test
    fun aLongPressOpensTheSheetAndATapStillOpensSettings() {
        assertTrue(
            "the avatar is not a long-press target, so the sheet has no way in",
            screen.contains("combinedClickable(") && screen.contains("onLongClick = {")
        )
        assertTrue(
            "the tap must keep doing what it did before this feature",
            screen.contains("onClick = onOpenSettings")
        )
        assertTrue(
            "the long press has to give the same tick the rest of the app does",
            screen.contains("HapticFeedbackType.LongPress")
        )
        assertTrue(
            "the sheet is never composed",
            screen.contains("OwnerProfileSheet(onDismiss")
        )
    }

    @Test
    fun theAvatarDrawsThroughOnePrecedence() {
        assertTrue(
            "the avatar resolves its own picture instead of asking the store",
            components.contains("OwnerAvatarStore.resolve(")
        )
        assertTrue(
            "a pick would not repaint the top bar until the next launch",
            components.contains("val revision = store.revision")
        )
    }

    @Test
    fun thePickerWritesThePickedImageIntoTheAppsOwnStorage() {
        assertTrue(
            "the picked URI is never stored, so the avatar would fall back after a restart",
            screen.contains("OwnerAvatarImage.readContent(context, picked)") &&
                screen.contains("ownerStore.put(it)")
        )
        assertTrue(
            "the picker must be the system photo picker, which needs no storage permission",
            screen.contains("PickVisualMedia.ImageOnly")
        )
    }

    @Test
    fun removingIsOnlyOfferedWhenTheAppOwnsThePhoto() {
        assertTrue(sheet.contains("if (hasCustom) {"))
        assertTrue(
            "the sheet decides from the stored photo, not from what is on screen",
            screen.contains("hasCustom = ownerPhoto != null")
        )
        assertTrue(
            "removing must clear the stored photo rather than hide it",
            screen.contains("ownerStore.clear()")
        )
    }

    @Test
    fun theSheetNamesItsActions() {
        assertTrue(sheet.contains("R.string.owner_avatar_title"))
        assertTrue(sheet.contains("R.string.owner_avatar_add"))
        assertTrue(sheet.contains("R.string.owner_avatar_remove"))
        assertFalse(
            "the actions must not be hardcoded English",
            sheet.contains("\"Add photo\"")
        )
    }

    @Test
    fun theSheetFollowsEveryThemeThroughThemeRoles() {
        assertFalse(
            "a literal colour here would ignore AMOLED, light and dynamic alike",
            Regex("Color\\(0x|Color\\.(White|Black|Gray)").containsMatchIn(sheet)
        )
        assertTrue(
            "the sheet surface must come from the scheme, not a fixed surface",
            sheet.contains("MaterialTheme.colorScheme.surfaceContainerLow")
        )
    }

    @Test
    fun onAmoledTheSheetIsStillVisibleAgainstThePage() {
        // AMOLED paints the page #000000; a sheet left on the same colour would
        // be an invisible edge. The container roles step off black for exactly
        // this reason.
        val amoled = schemeFor(SettingsStore.THEME_AMOLED, A11yOptions.DISABLED, darkTheme = true)
        assertEquals(Color(0xFF000000), amoled.background)
        assertNotEquals(
            "the sheet would disappear into the AMOLED page",
            amoled.background,
            amoled.surfaceContainerLow
        )
    }

    @Test
    fun dynamicColourComesFromTheWallpaperScheme() {
        val wallpaper = darkColorScheme(
            primary = Color(0xFF33691E),
            surfaceContainerLow = Color(0xFF1B2A17),
        )
        val scheme = schemeFor(
            SettingsStore.THEME_DYNAMIC,
            A11yOptions.DISABLED,
            darkTheme = true,
            dynamic = wallpaper
        )
        assertEquals(
            "the sheet must take the wallpaper's container, not the seeded palette",
            wallpaper.surfaceContainerLow,
            scheme.surfaceContainerLow
        )
    }
}
