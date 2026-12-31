package com.anindra.messages.ui.theme

import android.app.Activity
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import com.anindra.messages.data.SettingsStore

/**
 * Material 3 color system (m3.material.io/styles/color/system).
 *
 * Roles are generated from the seed color Google Blue (#0B57D0) into tonal
 * palettes, then mapped to the standard M3 scheme roles for light & dark.
 * UI code must reference roles via MaterialTheme.colorScheme — never hardcode.
 */

// ────────────────────────── Light scheme (seed #0B57D0) ─────────────────────────
internal val LightColors = lightColorScheme(
    // Primary
    primary = Color(0xFF0B57D0),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD3E3FD),
    onPrimaryContainer = Color(0xFF041E49),
    inversePrimary = Color(0xFFA8C7FA),
    // Secondary
    secondary = Color(0xFF575E71),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDBE2F9),
    onSecondaryContainer = Color(0xFF141B2C),
    // Tertiary
    tertiary = Color(0xFF37618E),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFD2E4FF),
    onTertiaryContainer = Color(0xFF001C38),
    // Error
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    // Surface & background
    background = Color(0xFFF8F9FC),
    onBackground = Color(0xFF1F1F1F),
    surface = Color(0xFFF8F9FC),
    onSurface = Color(0xFF1F1F1F),
    surfaceVariant = Color(0xFFE1E2EC),
    onSurfaceVariant = Color(0xFF444746),
    outline = Color(0xFF74777F),
    outlineVariant = Color(0xFFC4C6D0),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFF2E3036),
    inverseOnSurface = Color(0xFFF0F0F7),
    // M3 surface container roles (tonal elevation ladder)
    surfaceDim = Color(0xFFD8DAE0),
    surfaceBright = Color(0xFFFCFCFE),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF2F3F9),
    surfaceContainer = Color(0xFFF0F4F9),
    surfaceContainerHigh = Color(0xFFE6E7ED),
    surfaceContainerHighest = Color(0xFFE1E2E8)
)

// ────────────────────────── Dark scheme (seed #A8C7FA) ──────────────────────────
internal val DarkColors = darkColorScheme(
    primary = Color(0xFFA8C7FA),
    onPrimary = Color(0xFF062E6F),
    primaryContainer = Color(0xFF0842A0),
    onPrimaryContainer = Color(0xFFD3E3FD),
    inversePrimary = Color(0xFF0B57D0),
    secondary = Color(0xFFBFC6DC),
    onSecondary = Color(0xFF293041),
    secondaryContainer = Color(0xFF3E4759),
    onSecondaryContainer = Color(0xFFDAE2F9),
    tertiary = Color(0xFFA2CAFF),
    onTertiary = Color(0xFF00315B),
    tertiaryContainer = Color(0xFF1D4975),
    onTertiaryContainer = Color(0xFFD2E4FF),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF131314),
    onBackground = Color(0xFFE3E3E3),
    surface = Color(0xFF131314),
    onSurface = Color(0xFFE3E3E3),
    surfaceVariant = Color(0xFF44474F),
    onSurfaceVariant = Color(0xFFC4C7C5),
    outline = Color(0xFF8E9099),
    outlineVariant = Color(0xFF44474E),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFFE3E2E6),
    inverseOnSurface = Color(0xFF2E3036),
    surfaceDim = Color(0xFF131314),
    surfaceBright = Color(0xFF39393C),
    surfaceContainerLowest = Color(0xFF0E0E11),
    surfaceContainerLow = Color(0xFF1B1B1D),
    surfaceContainer = Color(0xFF1E1F20),
    surfaceContainerHigh = Color(0xFF28292C),
    surfaceContainerHighest = Color(0xFF333537)
)

// ─────────────── AMOLED scheme (seed #A8C7FA) ───────────────
// True black on the page, for OLED panels where a lit pixel costs power. The
// point of the theme is that background and surface *and* the page behind
// everything are all #000000, so an unlit conversation list draws no light at
// all.
//
// The container roles still step up off black. Cards, the composer and the
// incoming bubble all sit on surfaceContainer*; left at #000000 they would be
// invisible, and their separation is what makes the layout readable. The steps
// are kept tighter than the dark scheme's because every step off black is
// itself a lit pixel, which is what the theme is trying to avoid.
internal val AmoledColors = darkColorScheme(
    primary = Color(0xFFA8C7FA),
    onPrimary = Color(0xFF062E6F),
    primaryContainer = Color(0xFF0A3D8F),
    onPrimaryContainer = Color(0xFFD3E3FD),
    inversePrimary = Color(0xFF0B57D0),
    secondary = Color(0xFFBFC6DC),
    onSecondary = Color(0xFF293041),
    secondaryContainer = Color(0xFF333A49),
    onSecondaryContainer = Color(0xFFDAE2F9),
    tertiary = Color(0xFFA2CAFF),
    onTertiary = Color(0xFF00315B),
    tertiaryContainer = Color(0xFF14395C),
    onTertiaryContainer = Color(0xFFD2E4FF),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF7A0509),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF000000),
    onBackground = Color(0xFFE3E3E3),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFE3E3E3),
    surfaceVariant = Color(0xFF3A3D45),
    onSurfaceVariant = Color(0xFFC4C7C5),
    outline = Color(0xFF8E9099),
    outlineVariant = Color(0xFF3A3D44),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFFE3E2E6),
    inverseOnSurface = Color(0xFF2E3036),
    surfaceDim = Color(0xFF000000),
    surfaceBright = Color(0xFF2E2E2E),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF0B0B0B),
    surfaceContainer = Color(0xFF111111),
    surfaceContainerHigh = Color(0xFF191919),
    surfaceContainerHighest = Color(0xFF232323)
)

// ─────────────── High-contrast schemes (accessibility mode) ───────────────
// Same M3 roles, pushed to pure black/white text-on-background and stronger
// outlines to meet WCAG AAA contrast in accessibility mode.
internal val LightHighContrastColors = lightColorScheme(
    primary = Color(0xFF003C8F),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFBBD3FF),
    onPrimaryContainer = Color(0xFF000000),
    inversePrimary = Color(0xFF003C8F),
    secondary = Color(0xFF3B4453),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD7E2FF),
    onSecondaryContainer = Color(0xFF000000),
    tertiary = Color(0xFF1F4774),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFCFE4FF),
    onTertiaryContainer = Color(0xFF000000),
    error = Color(0xFF8C0009),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF2A0000),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF000000),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF000000),
    surfaceVariant = Color(0xFFDDE1EB),
    onSurfaceVariant = Color(0xFF1A1C1E),
    outline = Color(0xFF3A3D44),
    outlineVariant = Color(0xFF5A5E66),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFF2E3036),
    inverseOnSurface = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFD8DAE0),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF2F3F9),
    surfaceContainer = Color(0xFFF0F4F9),
    surfaceContainerHigh = Color(0xFFE6E7ED),
    surfaceContainerHighest = Color(0xFFE1E2E8)
)

internal val DarkHighContrastColors = darkColorScheme(
    primary = Color(0xFFD6E3FF),
    onPrimary = Color(0xFF000000),
    primaryContainer = Color(0xFFA8C7FA),
    onPrimaryContainer = Color(0xFF000000),
    inversePrimary = Color(0xFFD6E3FF),
    secondary = Color(0xFFDDE3F2),
    onSecondary = Color(0xFF000000),
    secondaryContainer = Color(0xFF3B4453),
    onSecondaryContainer = Color(0xFFFFFFFF),
    tertiary = Color(0xFFCFE4FF),
    onTertiary = Color(0xFF000000),
    tertiaryContainer = Color(0xFF1F4774),
    onTertiaryContainer = Color(0xFFFFFFFF),
    error = Color(0xFFFFDAD6),
    onError = Color(0xFF000000),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF000000),
    onBackground = Color(0xFFFFFFFF),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFF44474F),
    onSurfaceVariant = Color(0xFFE3E3E3),
    outline = Color(0xFFB0B3BB),
    outlineVariant = Color(0xFF8E9099),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFFE3E2E6),
    inverseOnSurface = Color(0xFF000000),
    surfaceDim = Color(0xFF000000),
    surfaceBright = Color(0xFF39393C),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF0E0E11),
    surfaceContainer = Color(0xFF1B1B1D),
    surfaceContainerHigh = Color(0xFF28292C),
    surfaceContainerHighest = Color(0xFF333537)
)

/**
 * The app mark's brand blue, used by the About screen plate around the white
 * bubble. The launcher plate paints a periwinkle-to-deep-blue gradient of the
 * same family (ic_launcher_background), but the mark itself must not follow
 * the theme: a wallpaper palette cannot repaint the app's own icon.
 */
val AppMarkBlue = Color(0xFF0B57D0)

/** The glossy launcher plate's endpoints, matching ic_launcher_background. */
val AppMarkGradientStart = Color(0xFF5B7BFF)
val AppMarkGradientEnd = Color(0xFF1B46E0)

// Semantic aliases so screens express intent, not raw colors.
val ColorScheme.outgoingBubble: Color get() = primaryContainer          // GM blue bubble
val ColorScheme.incomingBubble: Color get() = surfaceContainerHighest   // GM grey bubble
// The composer's strip is the chat page's own colour, so the bar behind the
// field is not a grey band inside a white screen. Dark keeps the raised
// container, where the page is the darker one.
val ColorScheme.chatBar: Color
    get() = if (background.luminance() < 0.5f) surfaceContainerLow else background
val ColorScheme.inputPill: Color get() = surfaceContainerHigh           // text field pill

/** WCAG relative-contrast ratio between two opaque colours. */
internal fun contrastRatio(a: Color, b: Color): Float {
    val la = a.luminance()
    val lb = b.luminance()
    return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
}

// The accent pill of the start-chat flow (#347): the Start chat FAB, the
// "Create group" pill and "Next" all paint with this pair, so the flow cannot
// grow a second accent (the Create group pill used to keep GM's fixed cyan and
// ignore the wallpaper). Measured off Google Messages on both schemes:
// #D3E3FD with #0B57D0 content in the light theme, #0842A0 with #D3E3FD in the
// dark one. That is the scheme's primaryContainer and whichever of its content
// roles reads on it — a solid primary fill (round 2) turned into a dead grey
// slab under a wallpaper palette. Defined once here so the FAB, the buttons,
// the legacy screen and Diagnostics cannot disagree.
val ColorScheme.startChatContainer: Color get() = primaryContainer
val ColorScheme.startChatContent: Color
    get() = if (primaryContainer.luminance() < 0.5f) onPrimaryContainer else primary

// Selected messages sit inside the accent the theme (seeded or wallpaper)
// supplies: the bubble fills with primary and its content reads onPrimary.
// The previous hard-coded blue never followed the wallpaper pair (#347).
val ColorScheme.selectedBubble: Color get() = primary
val ColorScheme.onSelectedBubble: Color get() = onPrimary

/**
 * The band behind a picked contact in the group picker. Measured off Google
 * Messages (#CBDBF2 light / #343A43 dark); mapped to secondaryContainer so a
 * wallpaper palette recolours it with the rest of the selection system
 * instead of pinning the seeded blue/grey under Dynamic.
 */
val ColorScheme.groupPickSelected: Color get() = secondaryContainer

/**
 * Start-chat surfaces. The flow opens on the same page role as the conversation
 * list — not a lighter Settings-style surface — so the two screens read as one
 * app under every scheme, wallpapers included.
 *
 * In light the To field and the result rows are the white card; in dark the
 * field sits one step above the page and the rows share that step, with the page
 * colour showing through the 2dp gaps between them.
 */
val ColorScheme.startChatPage: Color get() = background

val ColorScheme.startChatField: Color
    get() = if (surface.luminance() > 0.5f) surfaceContainerLowest else surfaceContainer

val ColorScheme.startChatListRow: Color
    get() = if (surface.luminance() > 0.5f) surfaceContainerLowest else surfaceContainer

val ColorScheme.groupNameField: Color
    get() = if (surface.luminance() > 0.5f) surfaceContainerLowest else surfaceContainerHighest

/**
 * The recipient pill inside the To field: Google Messages paints the page
 * colour in light; in dark that would vanish into the field, so it takes the
 * next surface step up.
 */
val ColorScheme.startChatChip: Color
    get() = if (surface.luminance() > 0.5f) surfaceContainer else surfaceContainerHigh

/**
 * In light the To field reads as a white card; in dark it sits a step above the
 * page, so the outline is only a softening edge.
 */
val ColorScheme.startChatFieldBorder: Color?
    get() = if (surface.luminance() > 0.5f) null else outlineVariant

/**
 * Google Messages' "Create group" pill: pale cyan in light, deep blue in
 * dark. That is the tertiary container pair in this palette (light
 * #D2E4FF/#001C38, dark #1D4975/#D2E4FF), so the pill follows the scheme —
 * including a wallpaper tertiary — instead of freezing the sampled cyan.
 */
val ColorScheme.startChatAction: Color get() = tertiaryContainer

val ColorScheme.onStartChatAction: Color get() = onTertiaryContainer

// Chat date separators and message times use the platform default typeface
// at a slightly lighter weight than surrounding text.
val ChatMetaWeight: FontWeight = FontWeight.Medium

/**
 * The badge Google Messages draws on the composer's attach button: a dot on the
 * "+" ring's top-right, overlapping it so the ring reads as broken there.
 *
 * It used to be pinned to the #76D1FF sampled off GM's *dark* composer. On a
 * light pill that pale cyan has almost no contrast against the white field —
 * "in light mode the attach dot colour does not look good" — and a fixed hex is
 * not a scheme role. It follows the accent now, like every other highlight, so
 * each theme (and each wallpaper palette, under Dynamic) gets a dot that reads.
 */
val ColorScheme.composerAttachDot: Color get() = primary

/**
 * The disc under the composer's record button while a note is being recorded.
 *
 * Measured off Google Messages' own composer at record time: #DC362E with a
 * white glyph. It is deliberately not a scheme role like `error` — in a dark M3
 * scheme `error` is a pale salmon meant for text on a dark surface, and a salmon
 * disc with dark ink reads as a disabled button rather than a live microphone.
 * The tone is the same in both schemes, as it is in GM: recording is not a
 * surface, it is a state, and it must look identical against a black or a white
 * page.
 */
private val RecordRed = Color(0xFFDC362E)
val ColorScheme.recordActive: Color get() = RecordRed
val ColorScheme.onRecordActive: Color get() = Color.White

/**
 * Wallpaper colours on a true-black page. A distinct mode string (not a
 * second boolean in SettingsStore) so the single-choice theme picker and
 * the set_theme intent allowlists stay one-of-N; the integrator mirrors
 * this constant into SettingsStore and both settings pickers.
 */
internal const val THEME_DYNAMIC_AMOLED = SettingsStore.THEME_DYNAMIC_AMOLED

/**
 * [AmoledColors]' page colours on an otherwise untouched scheme: background,
 * surface, surfaceDim and the lowest container go black — the roles the
 * seeded AMOLED scheme pins to #000000 — and every other role, including
 * the wallpaper accent containers that step up off the page, is kept.
 */
internal fun ColorScheme.amoledBlackened(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black
)

/** Whether a theme mode renders as a dark scheme. AMOLED and Dynamic-AMOLED
 *  count as dark regardless of the system, so picking them under a light
 *  system still gives a black page. */
internal fun themeIsDark(mode: String, systemIsDark: Boolean): Boolean = when (mode) {
    SettingsStore.THEME_DARK, SettingsStore.THEME_AMOLED, THEME_DYNAMIC_AMOLED -> true
    SettingsStore.THEME_LIGHT -> false
    // "dynamic" and "system" both follow the device's night setting.
    else -> systemIsDark
}

/**
 * The wallpaper-derived scheme Android 12+ can supply, or null where it does not
 * exist (API < 31) or the user has not asked for it.
 */
internal fun dynamicSchemeOrNull(
    context: Context,
    mode: String,
    darkTheme: Boolean
): ColorScheme? {
    if (mode != SettingsStore.THEME_DYNAMIC && mode != THEME_DYNAMIC_AMOLED) return null
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
    return dynamicSchemeApi31(context, darkTheme)
}

@RequiresApi(Build.VERSION_CODES.S)
private fun dynamicSchemeApi31(context: Context, darkTheme: Boolean): ColorScheme =
    if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)

/**
 * The scheme a mode resolves to. The single source of truth for theme
 * selection: the app renders through this and Diagnostics reports through this,
 * so the colour it prints is the colour that was painted. Keeping a second copy
 * of this branch is how a theme ends up reported as black while rendering grey.
 */
internal fun schemeFor(
    mode: String,
    a11y: A11yOptions,
    darkTheme: Boolean,
    dynamic: ColorScheme? = null
): ColorScheme = when {
    // High contrast wins over AMOLED: it is an accessibility commitment, and
    // DarkHighContrastColors already sits on #000000, so the two agree on the
    // page colour and there is nothing to give up.
    a11y.highContrastEnabled && darkTheme -> DarkHighContrastColors
    a11y.highContrastEnabled -> LightHighContrastColors
    // Wallpaper accents on the AMOLED page. Without a wallpaper scheme
    // (API < 31) the seeded AMOLED palette keeps the page black.
    mode == THEME_DYNAMIC_AMOLED && dynamic != null -> dynamic.amoledBlackened()
    mode == THEME_DYNAMIC_AMOLED -> AmoledColors
    mode == SettingsStore.THEME_AMOLED -> AmoledColors
    // A wallpaper scheme only replaces the seeded palettes; it never overrides
    // the AMOLED or high-contrast branches above.
    mode == SettingsStore.THEME_DYNAMIC && dynamic != null -> dynamic
    darkTheme -> DarkColors
    else -> LightColors
}

@Composable
fun MessagesTheme(
    mode: String = "system",   // system | light | dark | amoled | dynamic
    font: String = SettingsStore.FONT_SYSTEM,
    a11y: A11yOptions = A11yOptions.DISABLED,
    content: @Composable () -> Unit
) {
    val darkTheme = themeIsDark(mode, isSystemInDarkTheme())

    // Match status-bar icon appearance to the *app* theme (not just the system).
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            val controller = androidx.core.view.WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    val typography = remember(font, a11y.boldEnabled) {
        messagesTypography(AppFonts.familyFor(font), bold = a11y.boldEnabled)
    }

    val colorScheme = schemeFor(
        mode,
        a11y,
        darkTheme,
        dynamicSchemeOrNull(LocalContext.current, mode, darkTheme)
    )

    // App text scale stacks on top of the system font scale.
    val systemDensity = LocalDensity.current
    val scaledDensity = remember(systemDensity, a11y.fontScale) {
        Density(systemDensity.density, systemDensity.fontScale * a11y.fontScale)
    }

    // System "remove animations" counts too, not only the in-app toggle
    // (which itself sits behind the Accessibility master switch).
    val reduceMotion = a11y.effectiveReduceMotion(LocalContext.current)

    CompositionLocalProvider(
        LocalDensity provides scaledDensity,
        LocalReduceMotion provides reduceMotion,
        LocalLargeTouchTargets provides a11y.largeTouchTargetsEnabled
    ) {
        // M3 1.5.0's expressive motion scheme. Reduce motion keeps the standard
        // (slower, non-springy) scheme rather than switching motion off inside
        // the components, so the app's own LocalReduceMotion still zeroes the
        // animations it drives itself.
        val motion = if (reduceMotion) MotionScheme.standard()
        else MotionScheme.expressive()
        SideEffect {
            android.util.Log.d(
                "ThemeMotion",
                "scheme=${if (reduceMotion) "standard" else "expressive"}"
            )
        }
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            motionScheme = motion,
            typography = typography,
            shapes = MessagesShapes,
            content = content
        )
    }
}
