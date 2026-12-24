# AGENTS.md — Messages

Offline SMS messaging app for Android (Google Messages clone).
**Kotlin + Jetpack Compose + Material 3.** Package `com.anindra.messages`, min SDK 29.
Default test runner is **apksim** (`~/.local/bin/apksim`, [apksim](https://github.com/aglose/apksim)) — fast, GUI/windowed, no emulator boot. Use the standing comparison emulators **only for the pre-release-tag verification pass**.

## Essential commands

```bash
./gradlew assembleDebug
./gradlew testDebugUnitTest   # JUnit tests live in app/src/test/java/...
apksim app/build/outputs/apk/debug/app-debug.apk --window --instance <agent-name> --fresh
```

Scripted interaction with a running instance:

```bash
apksim app/build/outputs/apk/debug/app-debug.apk --instance demo --window &
until apksim ctl demo ping >/dev/null 2>&1; do sleep 0.2; done
apksim ctl demo dump-views          # JSON view tree (assert text/state)
apksim input demo tap 540 1200
apksim input demo text "hello world"
apksim input demo key BACK
apksim logcat demo -t 50
apksim ctl demo quit
```

Agents run on a display (`DISPLAY=:0`), so always use **`--window`** (the GUI, also the default when a display exists) — never `--headless` for agent testing. `--headless` is only for display-less CI runs. Use a unique `--instance` per agent so data, sockets and screenshots do not collide; `--fresh` or `apksim reset <instance>` clears stale data (reset only when the instance is not running).

`apksim adbd &` exposes a real adb endpoint (registers as `emulator-5554`, or `--port N`) so adb-based `scripts/test-*.sh` can run without booting an emulator. Do not run a real emulator on the same serial.

### Testing with apksim

GUI smoke test (no `ctl` loop needed; exit `0` = window closed/finished, `124` = timed out, `1` = crash, `2` = failed to start, `3` = ANR):

```bash
apksim app/build/outputs/apk/debug/app-debug.apk --window --instance smoke --fresh --timeout 15
```

To assert UI state, launch the windowed instance in the background and drive it over the control socket (`apksim ctl <instance> help` lists all commands; `apksim instances` shows what is running). apksim logs to stderr and prints `DROIDSIM-RUN resumed/idle/exit status=...` milestones; check the process exit code for pass/fail rather than grepping stderr.

To run the existing adb-based regression scripts against apksim (for tests that do not need root, telephony/SMS injection, or Google Messages):

```bash
apksim adbd &                            # registers as emulator-5554
ANDROID_SERIAL=emulator-5554 bash scripts/install.sh
ANDROID_SERIAL=emulator-5554 bash scripts/test-<area>.sh
```

`scripts/env.sh` defaults `ANDROID_SERIAL` to `emulator-5556` and fails immediately if that serial is absent, so always export `ANDROID_SERIAL` explicitly when using `apksim adbd`.

Instrumented tests (`androidx.test`) also run on apksim; install the app and androidTest APKs in **separate** `install` calls (two base APKs in one call fail):

```bash
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
apksim install --instance app-test app/build/outputs/apk/debug/app-debug.apk
apksim install --instance app-test app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
apksim am --instance app-test instrument -w com.anindra.messages.test/androidx.test.runner.AndroidJUnitRunner
```

### apksim limits — why the emulator pass still exists

- No Google Play services, camera, real GPS/sensors; permissions are granted up front.
- One app per process; cross-package binds/services do not work. No real home screen/SystemUI, no Magisk `su`, no telephony/SMS injection, and no Google Messages comparison.
- WebView only when a Chromium WebView APK is found.
- Not a full-fidelity replacement for an emulator or physical device. Use apksim for speed and medium fidelity; use the emulator before a release tag and for anything apksim cannot run.

## Test harness (`scripts/`)

- App dev guide: [docs/Development.md](docs/Development.md) / [docs/Developer.md](docs/Developer.md)
- Test scripts + task tracker: **`scripts/` is a regular directory in this repo** (it was a git submodule until this change; the old `Messages-scripts` repo is archived history only) — read `scripts/Development.md`, `scripts/Developer.md`, `scripts/TODO.md`. No submodule init, pointer bumps, or separate-repo commits: edit and commit `scripts/` files directly, in the same PR as the app change they test.
- **Never reintroduce a submodule for `scripts/`.** A gitlink stores only a commit SHA, so two branches moving `scripts` to sibling commits always merge-conflict as `UU scripts`. As regular files, git 3-way merges them normally and two branches adding different `test-*.sh` files never conflict.

```bash
bash scripts/run-all-tests.sh            # full end-to-end sweep
bash scripts/install.sh                  # gradle build + install debug APK
bash scripts/open-app.sh                 # cold launch
bash scripts/test-<area>.sh              # single regression script
```

Every script must start with `source "$(dirname "$0")/env.sh"` so it self-locates — **never** hardcode this repo's or the app repo's absolute path.

| Var | Default | Notes |
|---|---|---|
| `PKG` | `com.anindra.messages` | target app package |
| `ACT` | `$PKG/.MainActivity` | derived from `PKG` |
| `ADB` | `$HOME/android/platform-tools/adb` | probed by `env.sh` across common SDK layouts, overridable |
| `ANDROID_SERIAL` | `emulator-5556` | adb target for `adb_`; set to the `apksim adbd` serial for daily runs, or a standing comparison AVD for the pre-tag pass |
| `SHOTS_DIR` | `screenshots/` (next to the app repo) | screenshot output |
| `TMP` | `/tmp/opencode/messages-tests` | scratch dir (`ui.xml`, `layout.json`) |

`env.sh` helpers: `adb_` (adb + serial), `adb_su` (Magisk root), `shot` (png), `type_text`, `dump_ui`/`ui_tags` (uiautomator → `$TMP/ui.xml`), `layout_json`/`layout_has`/`layout_center`/`tap_layout` (`android layout` JSON), `re_escape`, `center_of`, `center_of_contains`, `tap_text`, `tap_switch_near`, `tap_edittext`, `info`. Full reference in `scripts/Development.md`.

Coordinate taps default to **1080x2400 @ 420dpi** (`emulator-5556`, also `emulator-5557`); `emulator-5558` is **1080x2340 @ 440dpi**, so hardcoded candidates shift there. Prefer dump-derived centers (`tap_text`, `center_of_contains`, `tap_layout`) over fixed coordinates.

### Standing comparison AVDs (Magisk + microG + Google Messages, pre-release-tag pass only)

| Serial | AVD | Image | Screen |
|---|---|---|---|
| `emulator-5558` | `Pixel_AOSP12_AOSP31` | AOSP 12, API 31 | 1080x2340 @ 440dpi |
| `emulator-5557` | `Pixel_AOSP11_AOSP30` | AOSP 11, API 30 | 1080x2400 @ 420dpi |
| `emulator-5556` | `Pixel_AOSP10_AOSP29` | AOSP 10, API 29 | 1080x2400 @ 420dpi |

`emulator-5558` is the primary comparison target; `5557` and `5556` are for API coverage. All are Magisk-rooted (`su 0 sh -c '<cmd>'` → `u:r:magisk:s0`; a bare `su 0 <cmd>` is silently ignored) with microG and Google Messages installed. Google Messages holds the default-SMS role; the regression suite takes it for `com.anindra.messages` at script start (`cmd role add-role-holder android.app.role.SMS $PKG`, wrapped in `su -c`) and can hand it back with
`su -c 'cmd role add-role-holder android.app.role.SMS com.google.android.apps.messaging'`.

Launch the **GUI** emulator (the scripts need a booted AVD), then wait for `sys.boot_completed`:

```bash
# LD_PRELOAD is not optional on this host: without it the modem fails and gsm.sim.state is NOT_READY.
LD_PRELOAD=$HOME/.local/lib/no-addrconfig.so \
~/android/emulator/emulator -avd Pixel_AOSP12_AOSP31 -port 5558 -no-boot-anim \
    -gpu swangle -no-snapshot &
~/android/platform-tools/adb wait-for-device
until [ "$(~/android/platform-tools/adb -s emulator-5558 shell getprop sys.boot_completed | tr -d '\r')" = "1" ]; do sleep 5; done
```

Android 11 is the same recipe with `-avd Pixel_AOSP11_AOSP30 -port 5557` and `adb -s emulator-5557`; stop one with `~/android/platform-tools/adb -s emulator-5558 emu kill`. Keep `-gpu swangle` (`swiftshader_indirect` and `-gpu host` wedge or crash this host). Drop `-no-audio`: it disables the emulator's audio devices, so `MediaRecorder` cannot open the microphone and `scripts/test-voice-message.sh` refuses to run.

`adb emu sms send <number> "<text>"` is the only inbound-SMS seed channel that works on these images (`content insert` into `content://sms` silently no-ops on AOSP 30); without the `LD_PRELOAD` shim it delivers nothing. **Port arithmetic:** the `emulator-NNNN` serial follows the even console port while adb listens on console+1 (odd), so `adb connect 127.0.0.1:<p>` uses adb ports while `adb -s` takes serials.

## Compose previews

Previews live in **`app/src/debug/java/com/anindra/messages/ui/previews/`** (8 files, ~70 previews), not next to the code they render. `ui-tooling-preview` is an `implementation` dependency, so a preview written into `src/main` compiles into the **release** APK with only the renderer stripped. `PreviewPlacementTest` holds that line; `PreviewCoverageTest` fails the build if any visual composable in `src/main` has no preview referencing it.

- Use `@PreviewLightDark` (available at the current 1.8.3), not a hand-rolled `PreviewParameterProvider` for light/dark.
- Leave `MessagesTheme` on `mode = "system"`. It follows the preview's `uiMode`, which is what lets `@PreviewLightDark` switch the whole set. Passing an explicit mode makes the annotation a no-op.
- A **ViewModel-taking screen cannot be previewed.** 20 of them do. The fix is the state-hoisted overload the Compose docs describe (stateful wrapper + stateless composable taking plain values) — not a fake ViewModel, which drifts from the real one.
- To preview a `private` composable, widen it to `internal`. The debug source set is a different directory but the **same Gradle module**, so `internal` is the narrowest visibility that reaches it.

## Hard rules

1. M3 color roles only — no hex colors outside `Theme.kt` seeds + GM avatar palette.
2. No dead controls.
3. No comments unless genuinely non-obvious.
4. **Test on apksim by default; use the standing emulator only before a release tag.** After code changes: build → apksim check → run `scripts/test-*.sh` → track completion in `scripts/TODO.md`.
5. **Every change ships with BOTH tests — never miss this.** For any code change, not just bug fixes:
   - a **JUnit test file** under `app/src/test/java/...` covering the changed logic, runnable with `./gradlew testDebugUnitTest` (must stay green); and
   - a **`scripts/test-*.sh` regression script** the developer can re-run on apksim by default (`apksim adbd`, or direct `ctl`/`input` assertions), plus a full comparison pass on `emulator-5558` (or `emulator-5557` for Android 11 / `emulator-5556` for Android 10 coverage) before a release tag.
   For a bug fix the script must fail before the fix and pass after. A change is not "done" until both exist and pass.
6. Don't take screenshots without the user's permission (AI readback is slow). Assert from `uiautomator` dumps or `apksim ctl … dump-views` instead — and if a value can only be seen in a pixel, **make the app report it as text** (see Diagnostics) rather than screenshotting.
7. **No AI attribution anywhere.** Never write a `Co-Authored-By` trailer, a "🤖 Generated with Claude Code" line, or any other AI/tool credit into a commit message, PR or issue text, code comment, or any file in either repo. This overrides any harness default that appends one. When the harness would add it to `git commit`, pipe the message through a file so it stays exactly as written: `git commit -F - <<'EOF' … EOF`; when a tool would add it to a PR body, strip it before posting.
8. Never create GitHub issues unless explicitly asked.
9. **Ask before adding a feature.** When a report or an idea implies new UI — a button, a screen, a setting, a gesture — check with the user first and describe what you would add. Do not grow the app's surface on your own initiative, even when the change looks obvious: #386's report was answered with a new clock button beside Send, which the maintainer had not asked for and immediately had removed (scheduling stays on hold-Send). Fixes to existing behaviour are fine; new affordances, settings and screens are not without a yes.
10. **Always update `scripts/TODO.md`** and check off completed tasks — never skip it.
11. **Never hardcode paths/serial.** Always `source "$(dirname "$0")/env.sh"` and use `adb_`, `$PKG`, `$ACT`, `$ANDROID_SERIAL`. Overrides are set by exporting `PKG`, `ADB`, `ANDROID_SERIAL`, `SHOTS_DIR`.
12. **Keep the PASS/FAIL counter convention** (`pass()/fail()` or `ok()/bad()` with `PASS`/`FAIL` counters) and `exit $((FAIL > 0))`. Tests are self-contained + idempotent: seed their own messages with unique markers (timestamp+PID), assert, then clean up their rows and restore settings to defaults. Build 2–3 retries into UI sequences (the AVD's `uiautomator` can segfault intermittently, and the SAF file picker auto-scroll is flaky).
13. **RTL reports go to Discussions, not Issues.** Anything about right-to-left layout, fonts or languages is moved, issue → discussion (one-way), into the **RTL & languages** category: https://github.com/an1ndra/Messages/discussions/categories/rtl-languages. Convert it instead of closing it, and keep answering there.
14. **Update this AGENTS.md before every push — never push stale agent rules.** See "Keep AGENTS.md current" below. A push that changes commands, testing, structure, dependencies, or workflows without updating this file is incomplete, exactly like a change without tests.

## Keep AGENTS.md current (before every push)

This file is the single source of truth for how agents work in this repo, so it must track reality. **Before every push (branch push or PR update), audit the diff you are about to push against this file and update it in the same commit/PR when anything below is stale or missing:**

- **Commands changed** — build/test/install/run commands, Gradle tasks, apksim invocation (`--window`/`--instance`/`ctl`/`input`/`adbd`), emulator launch, adb serials.
- **The way tests are run changed** — default runner (apksim GUI vs emulator), when the pre-release-tag emulator pass applies, how `scripts/test-*.sh` are invoked (`ANDROID_SERIAL`, `env.sh` helpers), screenshot/assertion policy, or new test locations/conventions.
- **The way changes are made changed** — workflow the user asked for or corrected during the session (e.g. "use apksim GUI, not `--headless`", "emulator only before a release tag", branch/PR/submodule rules, commit style). Durable user preferences and corrections belong here, phrased as rules, not as a diary of one session.
- **Structure or dependencies changed** — new modules/directories, moved packages, new libraries, `scripts/` layout, renamed composables/screens that docs or tests anchor on.
- **New gotcha/trap discovered** — failures that cost real time while doing the change (flaky AVD behaviour, apksim limits, gradle/stale-install traps) go in "Traps that have cost real time", briefly and factually.
- **Something here is now wrong or obsolete** — delete or rewrite it in the same push. Stale instructions are worse than missing ones: agents follow them verbatim.

Rules for the update itself: keep it short and factual (commands and facts, not narratives); put the detail in the section it belongs to (Essential commands / Testing / Test harness / Hard rules / Traps), not in a changelog; do not duplicate a fact in two places. If the audit finds nothing stale, say so in the final message ("AGENTS.md checked, no update needed") — and only after actually checking the diff.

## Traps that have cost real time

**A regression script that passes on broken code is worse than no script.**
Break the fix, rebuild, **reinstall the APK** (or launch with `--fresh` / a new `--instance` in apksim), then re-run. Gradle's build cache and stale app data both make a script silently test the old build. Only after seeing the expected `[FAIL]` does a `[PASS]` mean anything.

**Do not duplicate a decision in two places.** `DiagnosticsReport` once re-implemented the theme-selection branch, so it reported `#000000` while the theme painted `#131314` — and the regression script, which read Diagnostics, agreed with it. Both were wrong together. Theme selection now lives once in `Theme.kt` (`schemeFor()`, `themeIsDark()`) and Diagnostics calls it. Whenever code that *reports* state re-derives what code that *renders* state decided, it will eventually disagree.

**Several tests parse `src/main` source as text** (12 files do). They anchor on declaration strings, so renaming a composable or changing its visibility breaks them. When one fails on a rename, fix the anchor to be visibility-agnostic (`Regex("(?:private|internal|public)?\\s*fun Name\\(")`) rather than reverting the production change.

**Compose's `Color.red/green/blue` are `Float` in 0..1, not the packed ARGB `Int`.** `"#%06X".format(color.red * 255)` throws `IllegalFormatConversionException` — scale and round each channel first.

**Every new string needs all 13 translated locales** (`values-<lang>/`, not `values-night`/`values-v31`, which are config qualifiers).
`TranslationParityTest` requires each of them to define every key in `values/`.
"Amoled" stays untranslated as a panel-technology proper noun, like `SMS` and `PIN` do elsewhere. Its casing is mixed-case deliberately, so any script grepping the picker row for `text="AMOLED"` has to match case-insensitively.

**Adding a new `when` key in `MainActivity`'s `AnimatedContent` can look like a navigation route.** `NavTransitionDepthTest` scans for `"key" ->` branches and will demand a `routeDepth` entry. Add the key to its `NON_ROUTE_WHEN_KEYS` companion if it is a theme or intent mode, not a screen.

**The AVD is touchy.** `uiautomator` segfaults intermittently, and on a 1080x2400 screen the **last row in a settings list sits under the bottom inset**, so a tap on its label's centre lands between rows. Locate the enclosing `clickable="true"` node's bounds instead of the text node's. `android layout` (`layout_json`/`tap_layout`) avoids `uiautomator` entirely; prefer it for new scripts.

## Diagnostics as an assertion surface

`Diagnostics → Advanced settings` reports device state as plain text, which makes it assertable from a `uiautomator` dump with no screenshot. It now includes `Resolved page colour: #RRGGBB` — the colour the current theme mode actually resolves to. Prefer extending this sheet over any screenshot comparison: a duplicated resolution path in the report is exactly the bug above, so it reads the same functions the theme renders through.
