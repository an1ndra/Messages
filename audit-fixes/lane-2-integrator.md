# Lane 2 (UI Design) — integrator patches

Applied in owned files: `ui/theme/Theme.kt`, `ui/theme/Type.kt`,
`ui/theme/Shapes.kt` (new), `ui/BubbleEntrance.kt`,
`ui/MessageGrouping.kt`, `ui/ContainerTransform.kt`.
Everything below is a patch/note for files Lane 2 does not own. Line
numbers are as read on `fix/audit-all-fixes` at patch time; anchors are
quoted so they survive drift.

## Applied in Lane 2

| Item | Change |
|---|---|
| L2-01 dynamic hard-coded hexes | `Theme.kt`: `groupPickSelected` → `secondaryContainer`; `startChatAction`/`onStartChatAction` → `tertiaryContainer`/`onTertiaryContainer`. No sampled hex remains in either alias; a wallpaper scheme recolours both. |
| L2-02 dynamic-AMOLED (resolver half) | `Theme.kt`: `THEME_DYNAMIC_AMOLED = "dynamic_amoled"`, `ColorScheme.amoledBlackened()` (background/surface/surfaceDim/surfaceContainerLowest → black, all other roles kept), `themeIsDark` pins it dark, `dynamicSchemeOrNull` accepts it, `schemeFor` blackens a supplied wallpaper scheme and falls back to `AmoledColors` below API 31. High contrast still outranks it. Picker/intent halves are P1–P4 below. |
| L2-09 nav-bar appearance | `Theme.kt` SideEffect now sets `isAppearanceLightNavigationBars = !darkTheme` on the same controller as the status bar. Nav-bar colour itself is already `@android:color/transparent` in themes.xml. |
| L2-06 RTL entrance | `BubbleEntrance.direction/translationX` take `LayoutDirection` (default Ltr, existing call sites unchanged) and mirror in RTL; new `pivotFractionX(isMe, layoutDirection)`. ChatScreen wiring is P5. |
| Group runs keyed isMe | `MessageGrouping.sameBubbleSender`: a run now needs the same sender, not just the same `isMe`. Outgoing always joins; blank inbound address (conversation's own) joins any inbound; non-blank addresses compare separator-insensitively. `startsNewGroup` (date separators) deliberately unchanged. |
| L2-14 Shapes tokens | New `ui/theme/Shapes.kt`: `ShapeTokens` (bubble 18dp, tail 4dp, joined 8dp, sheet = `Motion.SHEET_RADIUS` 28dp) + `MessagesShapes`, wired as `shapes = MessagesShapes` in `MessagesTheme`. `MessageGrouping` radii now read the tokens (values unchanged). Adoption in screens is P6. |
| L2-19 bold flattening | `Type.kt`: accessibility bold steps each weight up one step (`steppedBoldWeight`), capped at Bold; already-Bold+ unchanged. Hierarchy preserved. |
| Page push RTL (supports L2-06/L2-07) | `ContainerTransform.pageSlidePx(width, fraction, forward, layoutDirection)`; `routeTransition(..., layoutDirection = Ltr)` uses it. Predictive-back scrub is documented on `routeTransition`; wiring is P7. |

## Test updates the integrator must make (existing tests pinning old values)

1. `GroupPickRowColorTest.kt` — replace hex assertions with role
   assertions: light `secondaryContainer` = `#DBE2F9`, dark `#3E4759`,
   AMOLED `#333A49`.
2. `StartChatSurfaceColorTest.kt:33` — dark `groupPickSelected` is now
   `#3E4759`, not `#343A43`.
3. `TypeTest.kt` `boldTypographyUsesBoldWeightForEveryRole` — rewrite:
   body roles step to `FontWeight.Medium` under bold, ordering preserved
   (see `Lane2ThemeTest.boldTypographyKeepsTheHierarchy`).
4. No change needed: `DynamicThemeWiringTest` (the
   `THEME_DYNAMIC && dynamic != null -> dynamic` anchor is kept),
   `AmoledThemeWiringTest`, `ChatTransitionTest` (container branches and
   `fadeOut` line untouched), `BubbleEntranceTest`/`MessageGroupingTest`
   (defaults preserve LTR/same-sender behaviour; blank addresses in those
   fixtures still join).

## P1 — MainActivity set_theme allowlists (2 places)

Anchors: `"dark", "light", "system", "amoled", "dynamic" ->`.
In both `set_theme` handlers add `"dynamic_amoled"`:

```kotlin
"dark", "light", "system", "amoled", "dynamic", "dynamic_amoled" -> ...
```

`scripts/test-audit-lane2-ui.sh` fails its persistence check until this
lands — that is intentional.

## P2 — SettingsStore constant (canonical home for the mode string)

```kotlin
const val THEME_DYNAMIC_AMOLED = "dynamic_amoled"
```

Recommended follow-through: point `Theme.kt` at
`SettingsStore.THEME_DYNAMIC_AMOLED` and delete the Theme.kt constant
(and switch `Lane2ThemeTest` to the SettingsStore constant), so the mode
string has one home like every other `THEME_*`. Values agree today.

## P3 — Theme pickers + labels (SettingsScreen, LegacySettingsScreen)

In the picker `buildList` (both guarded for `SDK_INT >= S` alongside
Dynamic):

```kotlin
add(SettingsStore.THEME_DYNAMIC_AMOLED to stringResource(R.string.settings_theme_dynamic_amoled))
```

In `themeLabel` (both screens):

```kotlin
"dynamic_amoled" -> context.getString(R.string.settings_theme_dynamic_amoled)
```

New string `settings_theme_dynamic_amoled` in `strings_settings.xml`
(not `strings_main.xml`) for `values/` + all 13 translated locales,
e.g. base value "Dynamic (AMOLED)"; "AMOLED" stays untranslated like
"SMS"/"PIN" (mixed-case; scripts matching it must match
case-insensitively). Legacy screen mirror at its picker (~line 628) and
label (~line 1213).

## P4 — WidgetTheme dynamic gate

`ui/theme/WidgetTheme.widgetColors` computes
`mode == SettingsStore.THEME_DYNAMIC && SDK >= S`. Extend to the new
mode so the widget paints the blackened wallpaper scheme too:

```kotlin
val dynamic = (mode == SettingsStore.THEME_DYNAMIC ||
    mode == SettingsStore.THEME_DYNAMIC_AMOLED) &&
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
```

Diagnostics needs no change: it already resolves through
`schemeFor` + `dynamicSchemeOrNull`, which now accept the new mode.

## P5 — ChatScreen entrance wiring (RTL)

In `ChatBubble`'s `graphicsLayer` (currently
`translationX = BubbleEntrance.translationX(p, msg.isMe, slidePx)` and
`pivotFractionX = if (msg.isMe) 1f else 0f`). `isRtl` is already
computed there (line ~387):

```kotlin
translationX = BubbleEntrance.translationX(
    p, msg.isMe, slidePx,
    layoutDirection = if (isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
)
transformOrigin = TransformOrigin(
    pivotFractionX = BubbleEntrance.pivotFractionX(
        msg.isMe,
        layoutDirection = if (isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    ),
    pivotFractionY = 1f
)
```

Also pass the direction into the route transition from MainActivity's
`transitionSpec` (capture `val layoutDirection = LocalLayoutDirection.current`
before `AnimatedContent` — the lambda is not a composable context to
read it in directly):

```kotlin
routeTransition(
    reduceMotion = …,
    containerIn = containerIn,
    containerOut = containerOut,
    forward = to > from,
    layoutDirection = layoutDirection,
)
```

## P6 — Bubble shape adoption (screens still spelling radii)

Values are unchanged; this is a rename onto `bubbleCorners(...).toShape()`
or `MaterialTheme.shapes.large` (`ShapeTokens.bubbleCorner`) so a future
radius change lands everywhere at once:

- `ChatRow.kt` `ScheduledBubble`: `shape = RoundedCornerShape(18.dp)` →
  `shape = bubbleCorners(BubblePosition.SINGLE, isMe = true).toShape()`
  (it is an outgoing bubble; `BubblePosition`/`bubbleCorners` need no new
  imports beyond `ui` package visibility — same package).
- `VoiceBubble.kt:95`: `shape = RoundedCornerShape(16.dp)` →
  `shape = bubbleCorners(BubblePosition.SINGLE, isMe).toShape()`
  (`isMe` is a parameter). This also fixes voice bubbles ignoring the
  18dp bubble corner.
- `ContactBubble.kt:82`: same replacement (`isMe` parameter).
- `ChatScreen.kt:523` (media caption Surface): `shape = RoundedCornerShape(16.dp)`
  → `shape = corners.toShape()` (`corners` is already computed above it).
- `ChatScreen.kt:3913` `ImageBubble`: `.clip(RoundedCornerShape(16.dp))`
  → `.clip(bubbleCorners(BubblePosition.SINGLE, isMe).toShape())`.
- Non-bubble radii (pills `RoundedCornerShape(50)`, sheets 28dp, tiles
  12dp) keep their literals or move to `MaterialTheme.shapes.extraLarge`
  (28dp sheet) deliberately per site — do not blanket-replace.

## P7 — Predictive-back scrub (note, MainActivity)

`AnimatedContent.transitionSpec` is not gesture-scrubbed; the manifest
already sets `android:enableOnBackInvokedCallback="true"` and the app's
`BackHandler`s pop instantly, so the container push plays after commit.
To scrub: feed back-gesture progress into the transition (Compose
`predictiveBackStack` on the AnimatedContent, or a `BackHandler` with a
progress flow writing the same `LocalContainerProgress` producers the
sheet already reads in `ContainerTransform`), and drive
`pageSlidePx`/row offsets from that progress instead of a tween. This
is a MainActivity-owned wiring change; `ContainerTransform` gained only
the pure `pageSlidePx` helper and the doc note. Verify on Android 16
with the gesture before/after (no screenshot; NavTransition logcat).

## P8 — Search field affordance (note)

The home search fields (`ConversationsScreen.kt:584`,
`ScheduledMessagesScreen.kt:127`, `AddPeopleScreen.kt`,
`AdvancedSettingsScreen.kt`, `ChatScreen.kt` search bars) paint
`focusedContainerColor`/`unfocusedContainerColor`/`*IndicatorColor` all
`Color.Transparent`, so the field reads as bare text under the back
arrow with no affordance until focused. Give the container the field
tone and keep the indicator transparent (the underline is what makes
M3 text fields read "form", not "search"):

```kotlin
colors = TextFieldDefaults.colors(
    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    focusedIndicatorColor = Color.Transparent,
    unfocusedIndicatorColor = Color.Transparent
)
```

(ConversationsScreen is user-WIP/lane-owned — apply there when its
owner lands.)

## P9 — Scheduled screen insets (Lane 3 owns; note only)

`ScheduledMessagesScreen.kt:104`: `Column(Modifier.fillMaxSize().statusBarsPadding())`
has no navigation-bar handling and the LazyColumn (line ~172) has only
4dp vertical content padding, so the last row sits under the gesture
bar. Lane 3: add `.navigationBarsPadding()` after `statusBarsPadding()`
and bottom content padding `16.dp` (vertical padding → separate
start/end values), or fold the nav inset into `contentPadding` bottom.

## P10 — Chat skeleton/empty (note)

`SkeletonMessageRow` exists (`ChatScreen.kt:2996`) and uses
`bubbleCorners(SINGLE, …)` — already token-consistent, no change. The
gap is the truly empty chat (loaded, zero messages): nothing renders
but the composer. Add a centred empty state in the message-list branch
when `messages.isEmpty()` and loading has finished, reusing an existing
string if one fits or adding `chat_empty` to `strings_chat.xml` in
`values/` + 13 locales. Do not show it during the skeleton window.

## P11 — Media placeholders (note)

`ImageBubble` (`ChatScreen.kt:3905`) and album tiles
(`ImageAlbum.kt:113`) call `AsyncImage` with no placeholder/error, so a
slow or failed load is a blank clipped box. Add
`placeholder =`/`error =` with a `surfaceContainerHighest` painter (or a
`Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest)`
behind the image — simplest, no new drawable). Video already draws its
play badge over the placeholder (`VideoThumbnail.kt`).

## P12 — Toast → Snackbar (note)

`ChatScreen` already owns a `SnackbarHostState` (line ~851, host at
~1730) but still has ~25 `Toast.makeText` sites (copied, archived,
scheduled-for, sending via, …). Migrate informational toasts to
`snackbarHostState.showSnackbar(...)` launched on the existing scope
(pattern already at line ~1460 for undo), keeping toasts only where a
snackbar host is not in composition (e.g. SettingsScreen/AboutScreen
until they gain a host). Watch the FIFO queueing caveat in
`UndoStack.kt` when converting rapid-fire confirmations.

## P13 — Touch targets (Lane 10 owns; note only)

`LocalLargeTouchTargets` exists and grows settings rows
(`SettingsLayout.rowMinHeight`); audit the remaining small targets
(14dp pin icon is decorative-only — fine; chip close buttons, reaction
bar items, album pager buttons at 6dp padding) under Lane 10 and route
them through the same composition local instead of new constants.

## P14 — Unread bold (note, ConversationsScreen)

Row title (`fontWeight = FontWeight.Normal`, ~line 1346) and preview
(`FontWeight.Normal`, ~line 1378) ignore `unreadCount`; only colour and
the badge mark unread. Make unread read as unread without fighting the
accessibility bold step-up — drop the explicit `Normal` (so a11y bold
applies) and step up only when unread:

```kotlin
style = MaterialTheme.typography.bodyLarge,
fontWeight = if (convo.unreadCount > 0) FontWeight.SemiBold
    else MaterialTheme.typography.bodyLarge.fontWeight,
```

Apply the same to the preview (`bodyMedium`). When a11y bold is on,
`bodyLarge.fontWeight` is already stepped by `messagesTypography`;
explicit `SemiBold` still wins for unread, which is the intent.

## P15 — Icon family + disabled tint (note)

- Search affordances use `Icons.Outlined.Search`
  (`ConversationsScreen.kt:614`, `AdvancedSettingsScreen.kt:171`,
  `AddPeopleScreen.kt:130`, `ScheduledMessagesScreen.kt:151`) while the
  rest of the app is `Icons.Rounded`. Switch those four to
  `Icons.Rounded.Search`. Leave `Icons.Filled.Star` (filled = starred
  state) and `Icons.Outlined.StarBorder` (the pair is intentional).
- `SettingsScreen.kt:1134` (and Legacy twin ~1261):
  `val contentAlpha = if (enabled) 1f else 0.38f` hard-codes the light
  disabled alpha that `IconTint.disabledAlpha(isDark)` exists to fix —
  use it: `val contentAlpha = if (enabled) 1f else
  IconTint.disabledAlpha(MaterialTheme.colorScheme.background.luminance() < 0.5f)`
  (needs the `luminance` import) or pass darkness in. Same for the
  `copy(alpha = 0.4f)` icon tint in `BlockedKeywordsDialog.kt:118` →
  `IconTint.disabled(cs.onSurfaceVariant, isDark)`.

## P16 — Two-pane (note)

Two-pane already exists (`MainActivity`: expanded width → list column
at 0.4 weight + route pane, empty-state card when no route). Remaining
audit point is polish only: the route pane's container transform still
plays the phone push in two-pane (the list is a peer, so a full
container spread reads oddly) — consider `containerIn = false` when
`twoPaneLayout` in the `transitionSpec` so the chat arrives as a pane
swap. Behaviour decision for the MainActivity owner; no Lane 2 change.

## P17 — Avatar ink per fill (Components; deferred to integrator/Lane 10)

Not applied: `Components.kt` currently resolves one ink per scheme
(`avatarGlyphInk(cs)`, white on light / `#202124` on dark), and
`AvatarThemeResolutionTest` + Diagnostics + `WidgetTheme` all pin that
single shared function. Per-fill ink improves the bright palette fills
in light mode (white on orange/cyan/amber is ~2:1) without touching
the fills themselves:

```kotlin
// Components.kt, next to avatarGlyphInk
internal fun avatarGlyphInkFor(fill: Color): Color {
    val light = Color.White
    val dark = avatarGlyphInkDark
    return if (contrastRatio(light, fill) >= contrastRatio(dark, fill)) light else dark
}
// PersonAvatar:
val glyphTint = tint ?: avatarGlyphInkFor(fill)
```

(`contrastRatio` is `internal` in `ui/theme/Theme.kt` — same module,
already importable.) If adopted, update in the same commit:
`AvatarThemeResolutionTest` (ink no longer flips purely with scheme;
assert per-fill choice instead), the Diagnostics avatar-ink line (report
the per-fill rule or the range, not one hex), and decide whether
`WidgetTheme.avatarInk` stays scheme-based (document the divergence)
or also goes per-fill. Lane 10 owns Components semantics — coordinate
rather than landing this blindly.

## Script

`scripts/test-audit-lane2-ui.sh` (in the scripts submodule — note the
superproject currently reports `UU scripts`; land the script per the
submodule rules in `scripts/AGENTS.md`). It asserts dynamic-AMOLED
persistence + `#000000` resolution (fails until P1) and A,A,B →
FIRST/LAST/SINGLE bubble runs via the `BubbleShape` logcat marker.

## Risks

- L2-01 changes two measured GM surfaces: picked row lightens slightly
  (`#CBDBF2`→`#DBE2F9`) and darkens/blues in dark (`#343A43`→`#3E4759`);
  Create-group pill shifts to the tertiary pair. Contrast ≥4.5:1 holds
  on all five built-in schemes (asserted in `Lane2ThemeTest`); visual
  parity check on device is still worthwhile.
- `MessagesShapes` is now published app-wide: M3 components that used
  default shapes get large=18dp (was 16dp default) etc. No test pins
  the old defaults; preview renders are the place to eyeball it.
- Bold step-up changes a11y-bold rendering (body text Medium instead of
  Bold). That is the audit fix, but it is a visible change for users
  who enabled bold text precisely to get Bold everywhere.
- `sameBubbleSender` blank-address wildcard: in a group where some
  provider rows lack `address`, a blank row can still join a neighbour
  from another participant. Known-data wrong merges are fixed;
  missing-data merges are intentionally preserved for 1:1 chats.
- Dynamic-AMOLED is resolver-only until P1–P4 land; mode string in
  prefs before then would fall back per `themeIsDark` else-branch
  (system) — no crash path, but the picker must land with the allowlist.
