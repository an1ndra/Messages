# Lane 7 (Privacy & Policy) — integrator patches

Items Lane 7 could not apply itself because the files belong to other
lanes or are god files. Apply in this order; each patch is exact against
the tree as of this lane's work. Lane 7 did **not** edit
`AndroidManifest.xml`, `ChatScreen.kt`, `MainActivity.kt`,
`SettingsStore.kt`, `SettingsScreen.kt`, `data/KeywordFilter.kt`, or the
pre-existing `LocationShareTest.kt`.

## L7-05 / L7-06 / L7-09 — manifest permission removals (Lane 6 owns)

**Status: already applied by Lane 6 in the working tree** while this lane
ran (verified: none of the four permissions is declared any more;
`scripts/test-audit-lane7-privacy.sh` reports them PASS, including with
`LANE7_STRICT_MANIFEST=1`). The diff below is kept as the record of what
was removed — do not re-apply blindly; just confirm it matches.

Evidence: no code requests `ACCESS_FINE_LOCATION` (only `ACCESS_COARSE_LOCATION`
is checked/launched, `ui/LocationShare.kt` / `ui/LocationDialog.kt:77`);
scheduled sends use `setAlarmClock` (`sms/ScheduledMessageSender.kt:111-124`),
which needs neither exact-alarm permission, and minSdk is 29 so the
pre-Lollipop `setExact` fallback (line 126) is dead code; saves go through
MediaStore (scoped storage) and minSdk 29 makes
`WRITE_EXTERNAL_STORAGE maxSdkVersion="28"` permanently inert.

Apply to `app/src/main/AndroidManifest.xml`:

```diff
     <uses-permission android:name="android.permission.READ_CONTACTS" />
     <!-- Attaching a location sends a maps link to where the phone is. -->
     <uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION" />
-    <uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />
     <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
```

```diff
     <uses-permission android:name="android.permission.READ_PHONE_STATE" />
-    <uses-permission android:name="android.permission.SCHEDULE_EXACT_ALARM" />
-    <uses-permission android:name="android.permission.USE_EXACT_ALARM" />
     <uses-permission android:name="android.permission.WAKE_LOCK" />
```

```diff
     <uses-permission android:name="android.permission.USE_FULL_SCREEN_INTENT" />
-    <uses-permission android:name="android.permission.WRITE_EXTERNAL_STORAGE"
-        android:maxSdkVersion="28" />
```

Notes for Lane 6: optionally delete the unreachable `else setExact(...)`
branch in `ScheduledMessageSender.schedule()` afterwards. Then re-run
`scripts/test-audit-lane7-privacy.sh` with `LANE7_STRICT_MANIFEST=1` —
it must pass, and `scripts/test-no-network-permission.sh` must still pass.
`scripts/test-attach-tray.sh:112` grants `ACCESS_FINE_LOCATION` in its
setup loop; drop it there too or the grant fails harmlessly (script
tolerates it with `2>/dev/null`-style handling — verify).

## L7-03 follow-up — existing LocationShareTest expectations (Lane 7 changed 6→5 dp)

`app/src/test/java/com/anindra/messages/ui/LocationShareTest.kt` still
asserts six decimals and will fail until updated. Exact replacements:

- `theLinkCarriesSixDecimals` → rename `theLinkCarriesFiveDecimals`,
  expect `"geo:12.97160,77.59457"`.
- `theLabelIsAppendedAsAQuery`: expect `"geo:1.00000,2.00000?q=MG%20Road"`.
- `aLabelWithSeparatatorsCannotBreakTheQuery`: expect
  `"geo:1.00000,2.00000?q=Coffee%3FTea%26Cake"`.
- `anEmptyLabelLeavesABareLink`: expect `"geo:1.00000,2.00000"`.
- `negativeCoordinatesKeepTheirSign`: `startsWith("geo:-33.86882,151.20929")`.

New coverage already landed in `ui/Lane7LocationPrecisionTest.kt`
(formatCoordinates/geoLink rounding, no 6th-decimal leak, dialog warning
+ editable field). `scripts/test-location-attach.sh:118` types a
six-decimal link by hand — that path still works (the dialog sends what
is typed) and needs no change, but consider updating it to the rounded
form so the script also exercises the new default.

## L7-10 — KeywordFilter stale comment (Lane 3 owns the file)

`data/KeywordFilter.kt:14` says "Blocked messages are routed to Trash so
they stay recoverable." That is stale: `sms/SmsReceiver.kt:72-76` stores
keyword-blocked mail via `receiveBlockedMessage` in **Spam & blocked**
(not Trash; `data/Repository.kt:1970-1972` says so, and
`trashedMessages()` explicitly excludes `blocked_reason!=''` rows).
`Route.TRASH` survives only as the sentinel name. Suggested replacement
comment (comment-only change, no behaviour):

```kotlin
    /**
     * Blocked messages are flagged TRASH here, but the receiver stores them
     * in Spam & blocked (soft-deleted with a blocked reason, no
     * notification) — recoverable there, not in Trash.
     */
```

## L7-07 — READ_PHONE_STATE: request only from the SIM picker (ChatScreen patch)

Current behaviour: `ui/ChatScreen.kt:1214-1225` — every chat entry runs
`LaunchedEffect(Unit)`, loads SIMs, and if the list is empty **and**
`READ_PHONE_STATE` is denied, immediately launches the permission
request. A user who denied (or revoked) phone-state is re-prompted on
every conversation open.

Patch: delete that re-prompt block, and request at the two moments the
user actually asks for SIMs — `cycleSim()` and the retry-SIM picker.
The existing launcher (`ChatScreen.kt:1180-1190`) already reloads SIMs
and re-selects the current subscription on grant; keep it.

```diff
     LaunchedEffect(Unit) {
         sims = SimCards.load(context).filter { it.slotIndex >= 0 }.sortedBy { it.slotIndex }
         if (sims.isNotEmpty() && sims.none { it.subscriptionId == currentSimId }) {
             currentSimId = sims.first().subscriptionId
             vm.settings.simSubscriptionId = currentSimId
         }
-        if (sims.isEmpty() &&
-            context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) !=
-            android.content.pm.PackageManager.PERMISSION_GRANTED) {
-            phoneStatePermissionLauncher.launch(Manifest.permission.READ_PHONE_STATE)
-        }
     }
```

```kotlin
    fun cycleSim() {
        if (sims.isEmpty() &&
            context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) {
            phoneStatePermissionLauncher.launch(Manifest.permission.READ_PHONE_STATE)
            return
        }
        val next = SimSwitcher.next(currentSimId, sims) ?: return
        // …unchanged…
```

Apply the same guard where `showRetrySimPicker = true` is set (retry
action) and before showing `SimPickerDialog` (`ChatScreen.kt:2445`): if
SIMs are empty and the permission is denied, launch the request instead
of opening an empty picker. The Settings SIM row already requests from
its own picker (`ui/SettingsScreen.kt:369-375`) and needs no change.
Verify with `scripts/test-permission-denied-degrades.sh` (revoke
`READ_PHONE_STATE`, open a chat, assert **no** system prompt; open the
SIM picker, assert the prompt appears).

## L7-08 — enterprise (work-profile) contacts default-off gate ⚠ maintainer-confirm

Current behaviour: `MainActivity.readContacts()` always merges the
enterprise URI on API 34+ (`MainActivity.kt:267-278`), so work-profile
contacts are read by every user who has a work profile, with no opt-out.

**Flag:** default-off is a behaviour change for work-profile users
(they lose work contacts in pickers until they opt in) and a new
setting is new UI. Scope was approved ("user approved everything"), but
per the repo's ask-before-adding-a-feature rule this still needs an
explicit maintainer confirm before shipping. Do not land silently.

Spec (SettingsStore + MainActivity, both outside Lane 7 ownership):

1. `data/SettingsStore.kt` — add beside the other feature keys:
   ```kotlin
   const val KEY_WORK_PROFILE_CONTACTS = "work_profile_contacts_enabled"

   var workProfileContactsEnabled: Boolean
       get() = prefs.getBoolean(KEY_WORK_PROFILE_CONTACTS, false)
       set(v) { prefs.edit().putBoolean(KEY_WORK_PROFILE_CONTACTS, v).apply(); _revision.value++ }
   ```
   Default `false` (opt-in). Existing users who never toggled it get
   personal-only contacts — that is the point of the fix; note it in
   the release notes.
2. `MainActivity.kt:274` — gate the enterprise load:
   ```kotlin
   if (settings.workProfileContactsEnabled &&
       com.anindra.messages.data.EnterpriseContacts.isSupported(Build.VERSION.SDK_INT)) {
       load(com.anindra.messages.data.EnterpriseContacts.phoneUri(), true)
   }
   ```
   (`settings` is already `repo.settings`, `MainActivity.kt:132`.)
3. Settings UI — one switch row (e.g. in the Privacy/Contacts section
   of `SettingsScreen.kt`; legacy screen mirrors it if the maintainer
   wants parity) labelled "Show work-profile contacts", with a
   one-line subtitle "Contacts from your work profile appear in pickers"
   (new strings need all 13 `values-*` locales —
   `TranslationParityTest` enforces it). On toggle, call
   `reloadContacts()` (`MainActivity.kt:224`) so the roster updates
   without a restart.
4. Tests: gate unit test (default false; enterprise URI queried only
   when enabled — source/wiring test in the repo's style, cf.
   `ContactProfileLoadingTest`), plus
   `scripts/test-work-profile-contacts.sh` / `test-work-profile-search.sh`
   updated or a new `test-audit-lane7-work-contacts.sh` asserting the
   picker shows no work contact by default.

## Also for the integrator

- Notion TODO page: add a Lane 7 completion entry via the Notion MCP
  (outside this lane's ownership).
- Lane 6's manifest removals are already in the working tree and
  `PRIVACY.md` already describes them in the present tense; just
  confirm the strict-mode script run stays green.
- Re-run after all patches: `./gradlew testDebugUnitTest`,
  `scripts/test-audit-lane7-privacy.sh` (with `LANE7_STRICT_MANIFEST=1`),
  `scripts/test-no-network-permission.sh`,
  `scripts/test-permission-denied-degrades.sh`,
  `scripts/test-location-attach.sh`.
