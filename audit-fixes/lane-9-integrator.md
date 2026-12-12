# Lane 9 — Architecture & Code Quality: integrator plan (L9-01..L9-14)

Branch: `fix/audit-all-fixes`. Status: **small safe fixes applied by Lane 9;
all god-file splits deferred to the lead, after integration.** No file owned
by another lane was edited.

## Why the splits are deferred (explicit rationale)

`Repository.kt` was 5,827 lines, `ChatScreen.kt` 4,786 lines, `MainActivity.kt`
3,055 lines (class `AppViewModel` lives inside it, lines 130–~1560). Eleven
other lanes patch those exact files concurrently on this branch. Splitting
them now would (a) conflict textually, (b) move lines other lanes are editing,
and (c) break the ~12 source-parsing tests that anchor on declaration strings
in `src/main`. The only extraction Lane 9 executed is the one the brief
pre-cleared: `Db`, after verifying no other lane's diff touches
`Repository.kt` (`git status`/`git diff` showed none).

Sequencing rule for the lead: **integrate all lanes first, land on a green
build, then apply §3–§8 in order, one step per commit, running
`./gradlew testDebugUnitTest` + the Lane 9 static script after each step.**
Line numbers below are as of this branch *after* the Db extraction
(Repository is now 5,328 lines; the Db block was lines 71–566 pre-extraction,
a −499 shift for everything below it).

## 1. Applied by Lane 9 (this branch)

| Audit item | Change | File |
|---|---|---|
| Db extraction | `class Db` moved **verbatim** (496 lines, verified byte-identical slice vs HEAD) to new file; the two file-private consts it alone used (`PREFS_NAME`, `PREF_HEAL_APPLIED`) moved with it, still `private`. `DB_NAME`/`DB_VERSION` stay in `Repository.kt` (`internal`, same package, unchanged API). Repository diff is pure deletion (499 lines). | `data/Db.kt` (new, 505 lines), `data/Repository.kt` |
| OtpDetector `!!` (6 sites, 11 force-unwraps) | Each `m.groups[n]!!.range` → `val range = m.groups[n]?.range ?: continue`. Groups are regex-required so behaviour is unchanged; a missing group now skips the candidate instead of throwing `NPE`. | `ui/OtpDetector.kt` |
| lint config | Minimal valid `app/lint.xml`, one warning-severity issue only (`OldTargetApi`). Deliberately sets nothing to `error`: `abortOnError`/severity policy is Lane 11's (see §9 patch-note). XML-validated. | `app/lint.xml` (new) |
| Test | Pure-behaviour tests for every `OtpDetector` helper path + degenerate inputs (empty, keyword-only, digits-only) and range-in-bounds. Reuses inputs already proven by `OtpDetectorTest`. No source-text test for Db (per brief). | `app/src/test/.../ui/Lane9OtpDetectorTest.kt` (new) |
| Regression script | Static-only (no emulator/build): fails on `GlobalScope`, on `!!` in `OtpDetector.kt`, if `class Db` is missing from `Db.kt` or present in `Repository.kt`, or if `lint.xml` is malformed. Reports (does not fail on) `collectAsState`/`goAsync`/`CoroutineScope(` counts. Mutant-verified: reintroduced `!!` → `[FAIL]`, restored → all pass. | `scripts/test-audit-lane9-arch.sh` (new; note: `scripts/` is a submodule, currently `UU` from another lane — land per submodule rules in `AGENTS.md`) |

`GlobalScope` audit result: **zero occurrences** in `src/main` already; the
script keeps it that way.

## 2. Patch-notes for other lanes (Lane 9 did not edit these files)

### 2.1 SmsReceiver `!!` — Lane 8 (`sms/SmsReceiver.kt:62-63`)

The preceding `filter` already drops null address/body, but Kotlin cannot
smart-cast across it. Replace:

```kotlin
for ((address, parts) in msgs.groupBy { it.originatingAddress!! }) {
    val body = MessageBody.normalize(parts.joinToString("") { it.messageBody!! })
```

with

```kotlin
for ((address, parts) in msgs.groupBy { it.originatingAddress.orEmpty() }) {
    if (address.isEmpty()) continue
    val body = MessageBody.normalize(parts.joinToString("") { it.messageBody.orEmpty() })
```

Same file, line 37 cast is in the AppContainer codemod list (§6).

### 2.2 Remaining `!!` inventory (integrator, after lanes land)

| File:line | Expression | Suggested safe form |
|---|---|---|
| `data/Repository.kt:3329` | `decryptWithPin(inp, out, pin!!)` | `pin ?: return …` at function top (PIN branch only) |
| `data/Repository.kt:5067` | `group.minByOrNull{…}!!` | elvis-to-`continue`/empty, as OtpDetector pattern |
| `MainActivity.kt:1682, 2873` | `intent.getStringExtra("set_theme")!!` | `?.takeIf { it in THEME_MODES }?.let { … }` |
| `ui/ChatScreen.kt:2118` | `cameraFileUri!!` | `cameraFileUri?.let { launcher.launch(it) }` |
| `ui/ChatZoom.kt:105` | `items.minByOrNull{…}!!` | elvis to first item / no-op |
| `ui/ContactDetailsScreen.kt:135-137, 407` | `convo!!`, `savedContact!!` | hoist `val c = convo ?: return …` (composable early-return) |
| `data/SearchFilters.kt:96, 109` | `value!!.second` | `val end = value?.second ?: continue` |
| `sms/SmsSupport.kt:368` | `conversationIdOf(channelId)!!` | elvis to default channel |
| `ui/SettingsScreen.kt:830`, `ui/legacy/LegacySettingsScreen.kt:995` | `pinError!!` | `pinError.orEmpty()` / `?.let` |

### 2.3 Lint `abortOnError` — Lane 11 owns build files

`app/build.gradle.kts` currently has no `lint {}` block at all (grep: no
matches). Lane 11 patch-note: add the block there; `app/lint.xml` added by
Lane 9 intentionally raises nothing to error severity, so flipping
`abortOnError` later will not surprise-fail on Lane 9's file. Detekt proposal
is §8.3 (also build-file territory — do not apply Lane 9-side).

## 3. Repository split seams (apply after integration, leaf-first)

Form of every extraction: **internal collaborator class in `data/`, constructed
once by `Repository`, bodies moved verbatim; `Repository` keeps a one-line
delegating fun with the identical signature.** This keeps all external callers,
source-parsing tests anchored on `fun name(`, and the public API untouched.
Collaborators take `(db: () -> Db, settings: SettingsStore, notifyChanged: () -> Unit)`
or the minimum subset they actually use — determine per seam by compiling;
do not redesign behaviour in the same commit.

| Order | New file | Move (current lines / funs) | Notes |
|---|---|---|---|
| 1 | `data/BackupImport.kt` | 2461–3730: `peekBackupFormat`, `backupDatabase*`, `writeBackup`, `createSnapshot`, `createBackupTarget`, `exportFailed`, `recordTransfer`, `storeImportedImage`, `importSmsIeFrom`, `importQuikFrom`, `importStaged`, `flush`, `messageKey`, `existingMessageKeys`, `clearAllMessages`, `importDatabase`, `stageBackup`, `recoverInterruptedImport`, `countMessages`, `mergeDatabase`, `backupHasTable/Column`, `isValidSqliteFile` | Most self-contained (file/IO bound), biggest win. `stageBackup` swaps `db` — pass a setter callback. |
| 2 | `data/ProviderSync.kt` | 3963–5304 (approx): `linkProviderId`, `linkStoredProviderIds`, `pruneMessagesMissingFromProvider`, observers `observeProviderChanges/observeContactChanges`, `syncFromSystem`, `repair*`, `importProviderMms*`, `adoptProviderThreadFromOutbox`, `importDownloadedMms`, `requeryFromSystem`, `refreshConversationSnippets`, `mergeSplitConversations`, `migrateParticipants`, `runParticipantMigration`, `writeSentToSystem`, `pushLocalMessagesToProvider`, `writeBackSysIds` | Keep `partUri` (4750) here. Touches `db` reassignment — same setter callback as above. |
| 3 | `data/ConversationStore.kt` | 133–1186: flows (`conversations`, `conversationByIdFlow`, `messages`, counts, search-id flows), participant/group creation (`getOrCreateConversation*`, `createGroup*`, `addParticipants`, `ensureGroupTitle`, `conversationForInbound*`, thread adoption), group facts/title/avatar | The inbound-lookup tie-break comments must move with the code. |
| 4 | `data/MessageLifecycle.kt` | 1187–2460: `sendText*`, `sendMedia*`, `receiveMessage`, `promoteToOtpCategory`, blocked/spam/trash/restore lifecycle, `purge*`, reactions, pin/archive setters, draft | Depends on ConversationStore for `touchConversation` — inject it. |
| 5 | `data/FolderStore.kt` | Category rules (2103–2165 region), blocked numbers/keywords (2181–2381), scheduled (2382–2460), unread helpers | Small; can merge into step 4 if the lead prefers fewer files. |
| 6 | (residual) | `notifyChanged` (133), `contactNameFor*`/`refreshContact*` (3840–3962), `messageByIdSuspend` etc. (3732–3962), `serializeReactions/parseReactions` (5305–5309) | `serializeReactions` are pure — move to a `ReactionsCodec` object first as a warm-up commit. |

After step 6, `Repository.kt` should be a ~200-line facade + constructors.
Each step: build + `testDebugUnitTest` + `scripts/test-audit-lane9-arch.sh`.

## 4. Per-feature ViewModels (AppViewModel lives in MainActivity.kt:130–~1560)

Current shape: one `AndroidViewModel`, custom `scope` (142–159:
`SupervisorJob + CoroutineExceptionHandler{CrashReportStore.save} +
Dispatchers.Main`), 68 `scope.launch` sites, public `settings`, contacts
`StateFlow` (171), `membershipRevision` (611). Extract in this order, keeping
`AppViewModel` as a delegating facade until the last step (call sites use
`vm.<fun>` everywhere — 50+ screens):

| New VM | Move (MainActivity.kt lines) |
|---|---|
| `ContactsVm` | 171–281 (`contacts`, `observeContacts`, `loadContacts`, `readContacts`, `reloadContacts`, photo refresh 638) |
| `ConversationsVm` | 282–418 (`conversations`, classify, category rules) + trash/blocked/spam 465–545 |
| `ChatVm` | 419–465 (messages/counts), 556–727 (reactions, participants, send dispatch), 889–993 (retry, openOrCreate, createGroup, finishAddPeople) |
| `BackupVm` | 994–1173 (backup/import/peek/transfer-log) |
| `ScheduledVm` | 1363–1423 |
| `DiagnosticsVm` | 1424–~1536 (crash reports, diagnostics, voice/mms diagnostics) |
| (residual `AppViewModel`) | Theme/settings pass-throughs (135–138, 361), pin/archive (1174–1197), drafts (1199–1211), blocking pass-throughs (1213–1275), forwarding (1277–1362) |

`viewModelScope` note: there are **zero** current uses (the one grep hit is a
comment in `Repository.kt:91`). Migration: replace the custom scope with
`private val scope = CoroutineScope(viewModelScope.coroutineContext +
crashHandler)` — keeps all 68 call sites untouched, keeps the #281 crash-save
handler, and `onCleared` then only unregisters the contacts observer and
calls `super` (drop `scope.cancel()`, viewModelScope cancels itself).

## 5. NavState / sealed routes (MainActivity.kt)

Current: `navRoute: String` state (1586, init `"list"`), `routeDepth` map
(2091–2097, 21 keys), `AnimatedContent(targetState = navRoute)` (2148) with
`when (target)` at 2206, default branch → `ChatScreen` (2392).

Route keys and depths (from 2091–2097 + branches 2207–2392):

```
list=0 opening=0 chat=1 details=2 new=1 settings=1 trash=2 spam=2 inbox=2
inbox-rules=3 advanced=2 about=2 accessibility=3 new-group=2 group-name=2
notif-settings=3 auto-delete=3 links=3 transfer-log=3 add-people=3
mms-check=3 scheduled=2
```

Plan (incremental, bridge first):
1. Add `sealed interface Route { val key: String; val depth: Int; … }` in
   `ui/NavRoute.kt` with one object per key above. `Chat` keeps the
   `chatId`/`chatSearchQuery` side-state where it is for now.
2. Add `NavState(route: Route, chatId: Long, detailsId: Long,
   namingAddresses: List<String>, addPeopleReturn: Route)` replacing the
   loose `mutableStateOf`s (`navRoute`, `chatId`, `detailsId`,
   `namingAddresses`, `addPeopleReturn`, `pendingShareBody/Media`).
3. Migrate assignments branch-by-branch (2207–2392 and the `route ->` helpers
   at 2066–2086, 2932–2933, `applyConversationRoute` 2895). Keep
   `Route.fromKey(String)` for intent/widget entry points.
4. Replace the `when (target)` string branches with `when (val r = targetState)`
   over `Route`; delete `routeDepth` (depth moves onto the sealed objects).
5. Tests: `NavTransitionDepthTest` scans for `"key" ->` branches and demands
   a `routeDepth` entry — update it to the sealed hierarchy (or register keys
   in its `NON_ROUTE_WHEN_KEYS` during step 3 only). `WidgetRoute.forExtras`
   (`widget/WidgetRoute.kt:9`) returns `"list"/"chat"` strings — repoint it
   at `Route.fromKey`.

## 6. ChatScreen split (along existing internal-fun seams only)

`ChatScreen` composable: 821–2592 (contains local funs 888–~1500: selection,
sending, voice — **do not move locals first**). Extract only the already
top-level, already state-hoisted/internal composables, one file per cluster,
same package `ui` (previews in `src/debug/.../ui/previews/` keep working;
`PreviewCoverageTest` requires a preview per visual composable — satisfied
because names/packages don't change):

| New file | Move from ChatScreen.kt |
|---|---|
| `ui/ChatBubble.kt` | `ChatBubble` 345–696, `reactionBarX` 697, `bubbleIsTheWholeSelection` 709, `ReactionBar` 715, `ReactionChips` 754, `StarBadge` 794, pure helpers `restoredDraft` 307 |
| `ui/ChatChrome.kt` | `MessageSelectionToolbar` 2593, `ChatSearchBar` 2707, `ChatTopBar` 2788 |
| `ui/ChatList.kt` | `ChatMessageList` 2942, `SkeletonMessageRow` 2996, `MessageRow` 3435 |
| `ui/ChatDialogs.kt` | `ChatSchedulePicker` 3022, `ScheduleDialog` 3123, `LinkWarningDialog` 3298, `MessageDetailsDialog` 3340, `ConversationDetailsDialog` 3384, `DetailRow` 3423, `TextCopyDialog` 323 |
| `ui/ChatMedia.kt` | `ImagePreview` 3644, `PreviewControl` 3767, `VideoBubble` 3801, `VideoPlayerDialog` 3855, `ImageBubble` 3905, `AlphanumericNotice` 3919 |
| `ui/ChatInput.kt` | `InputBar` 3944–4617 (incl. local `stopRecording` 3998 — move only with InputBar body), `SuggestionChips` 4618, `SimPickerDialog` 4660, `ForwardPicker` 4698 |
| `ui/ChatText.kt` | `formatPhoneNumber` 3167, `phoneKey` 3184, `isPhoneNumber` 3190, `openUrl` 3194, `toTextDirection` 3205, `rememberLinkedText` 3209 ( widen `private`→`internal`), `styledBody` 3260 (widen), `LazyListState.bottomSnapshot` 287 / `zoomItems` 315 (widen) |

Private→internal widening needed only for the last row (debug previews are
the same module; see `AGENTS.md`). After extraction `ChatScreen.kt` ≈ the
821–2592 orchestrator only. Extract *bottom-up* (pure helpers and dialogs
first, InputBar last).

## 7. AppContainer replacing `lateinit` + casts

Today: `MessagesApplication.repository` is `lateinit var` (line 24–25, set in
`onCreate`). 27 cast sites (file:line):

`MainActivity.kt:131, 1559, 1921, 2521, 2573, 2812, 2829` ·
`data/PeriodicBackupWorker.kt:50` (already `as?`) ·
`sms/DeleteMessageReceiver.kt:31`, `sms/MarkReadReceiver.kt:21`,
`sms/MmsDownloadReceiver.kt:51`, `sms/MmsSender.kt:216, 241`,
`sms/NotificationDismissReceiver.kt:24` (already `as?`),
`sms/QuickReplyReceiver.kt:28`, `sms/ScheduledMessageSender.kt:27, 65`,
`sms/ScheduledNotifications.kt:48, 83`, `sms/SmsReceiver.kt:37`,
`sms/SmsStatusReceiver.kt:32`, `sms/SmsSupport.kt:227, 339, 360, 424, 441,
477, 712, 732, 787, 913` ·
`widget/MessagesListWidget.kt:25`, `widget/UnreadWidget.kt:49`,
`widget/WidgetContent.kt:48`.

Plan: (1) add `class AppContainer(val repository: Repository, val database: …)`
constructed in `MessagesApplication.onCreate` before `repository` assignment,
exposed as `val MessagesApplication.container` + extension
`val Context.appContainer: AppContainer get() = (applicationContext as? MessagesApplication)?.container ?: error("…")`.
(2) Migrate receivers/workers first (they already null-guard in two cases),
then widgets, then `MainActivity`. (3) Delete `lateinit var repository`,
replace with `lateinit var container` + `val repository get() = container.repository`
compat shim for one cycle, then remove the shim. Do **not** do this while
Lane 8 is editing `sms/` providers.

## 8. Codemods and lint proposals

### 8.1 `collectAsStateWithLifecycle` (51 `collectAsState()` sites → migrate)

Rule: `.collectAsState()` → `.collectAsStateWithLifecycle()`;
`.collectAsState(initial = X)` → `.collectAsStateWithLifecycle(initial = X)`;
add `import androidx.lifecycle.compose.collectAsStateWithLifecycle`, remove
now-unused `androidx.compose.runtime.collectAsState` import. Exemplar already
in tree: `ui/VoiceBubble.kt:72`. Sites by file (lines):

```
MainActivity.kt: 1874, 2469
ui/AddPeopleScreen.kt: 66
ui/AdvancedSettingsScreen.kt: 84, 101
ui/AdvancedSubScreens.kt: 65, 150, 282
ui/ChatScreen.kt: 852, 853, 860, 956, 961, 983, 1013, 2518, 2519
ui/ContactDetailsScreen.kt: 126, 127, 158, 165
ui/ConversationsScreen.kt: 178, 179, 185, 217, 218, 275, 415
ui/InboxSettingsScreen.kt: 107, 123, 398, 399
ui/NewChatScreen.kt: 116
ui/NewGroupScreen.kt: 87
ui/ScheduledMessagesScreen.kt: 76, 81
ui/SettingsScreen.kt: 122, 123
ui/SpamBlockedScreen.kt: 86, 88
ui/TrashScreen.kt: 93, 94
ui/legacy/LegacyAdvancedSettingsScreen.kt: 75
ui/legacy/LegacyConversationsScreen.kt: 158, 161, 165, 193, 194, 251
ui/legacy/LegacySettingsScreen.kt: 134, 490
```

Order: files not touched by other lanes in the same merge window first;
`ChatScreen`/`ConversationsScreen` last (after §6 extraction). The Lane 9
script reports the count so the lead can watch it go 51 → 0.

### 8.2 `goAsync()` receivers (pattern already correct — deduplicate only)

9 call sites: `sms/BootReceiver.kt:23`, `sms/DeleteMessageReceiver.kt:28`,
`sms/MmsDownloadReceiver.kt:19, 43`, `sms/MmsReceiver.kt:33`,
`sms/QuickReplyReceiver.kt:25`, `sms/ScheduledMessageSender.kt:23`,
`sms/SmsReceiver.kt:23`, `sms/SmsStatusReceiver.kt:34`. `goAsync()` itself is
required API and stays. Extract one helper in `sms/ReceiverScope.kt`:

```kotlin
fun BroadcastReceiver.goAsyncIo(block: suspend () -> Unit): PendingResult {
    val pending = goAsync()
    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
        try { block() } catch (_: Exception) { }
        finally { pending.finish() }
    }
    return pending
}
```

(WakeLock acquisition differs per receiver — keep it at the call site,
outside the helper.) `CoroutineScope(` also appears in `MainActivity.kt:142`
(§4), `MessagesApplication.kt:77, 106`, `sms/MarkReadReceiver.kt:19`,
`sms/SmsSupport.kt:384`, `voice/VoicePlayback.kt:46`, `widget/WidgetRefresh.kt:30`
— these are long-lived app scopes, not receiver one-shots; leave them.

### 8.3 Detekt `ForbiddenMethodCall` proposal (build-file change — Lane 11)

No detekt plugin exists in `build.gradle.kts`/`app/build.gradle.kts` today.
Proposal for Lane 11 to add alongside the lint block:

```yaml
complexity:
  ForbiddenMethodCall:
    active: true
    forbiddenMethods:
      - 'kotlinx.coroutines.GlobalScope.launch(*): Use viewModelScope, lifecycleScope, or an injected CoroutineScope'
      - 'kotlinx.coroutines.GlobalScope.async(*): Use viewModelScope, lifecycleScope, or an injected CoroutineScope'
style:
  UnsafeCast:
    active: true   # drives the §7 AppContainer migration; downgrade to warning until casts reach zero
```

Rationale: `ForbiddenMethodCall` on `GlobalScope` makes the Lane 9 script's
static check enforceable in CI; `UnsafeCast` is the long pole for §7, so ship
it as warning first.

### 8.4 Settings: revision-counter → typed StateFlow/intents (SettingsStore.kt)

Today: `_revision` `MutableStateFlow<Int>` (36–37); ~50 `var` setters each do
`prefs.edit()…apply(); _revision.value++`. Screens do
`val revision by vm.settings.revision.collectAsState()` (e.g.
`MainActivity.kt:1874`, `ui/SettingsScreen.kt:122`, `ui/ChatScreen.kt:1013`)
purely to trigger recomposition, then read `vm.settings.<key>` directly.

Phased plan: (1) add `val state: StateFlow<SettingsState>` (a snapshot data
class built from prefs, refreshed in the same setters via one private
`bump()`), screens migrate to `collectAsStateWithLifecycle()` on `state` and
read fields off the snapshot; (2) add intent-style mutators
(`fun setTheme(mode)`, `fun setNotificationsEnabled(b)`, … — one per key,
delegating to the existing `var` setters so nothing breaks); (3) once no
screen collects `revision`, delete `_revision`/`revision` and repoint
`MessagesApplication.kt:77-81` (widget refresh on revision change) at
`settings.state`. Keep the `var` API until step 3 — source tests and previews
anchor on it.

### 8.5 Legacy UI: rename-or-retire decision (maintainer-gated)

`ui/legacy/` = 6 files, 3,311 lines: `LegacyConversationsScreen.kt` (1105),
`LegacySettingsScreen.kt` (1318), `LegacyAdvancedSettingsScreen.kt` (584),
`LegacyAccessibilityScreen.kt` (183), `LegacySheetColors.kt` (41),
`SettingsSearchJump.kt` (80). Gated by `SettingsStore.useNewUi`
(`data/SettingsStore.kt:280`, seeded true-only-for-fresh-installs at 16–33),
branched at `MainActivity.kt:2112, 2253, 2285, 2344`, toggled in
`ui/AdvancedSettingsScreen.kt:293-294` and `ui/legacy/LegacyAdvancedSettingsScreen.kt:386-387`.

Decision needed (do not make it inside the audit branch): **retire** —
delete `ui/legacy/`, the `useNewUi` branches and the setting (duplicate
composable names `ConversationsScreen`/`SettingsScreen`/`AdvancedSettingsScreen`
in both `ui` and `ui.legacy` are a standing confusion/preview hazard) — vs
**rename/freeze** — move to `ui/classic/`, mark `@Deprecated`, stop feature
parity. Lane 9 recommends retire once the redesigned UI is the only default,
but that is a product call: fresh-install seeding already defaults new users
to the new UI, so retire mainly affects upgraded installs still on the old
surface. If retired, `collectAsState` codemod (§8.1) drops 9 legacy sites for
free — sequence retire *before* the codemod.

## 9. Verification checklist (lead, per step)

```bash
bash scripts/test-audit-lane9-arch.sh        # static Lane 9 checks, no emulator
./gradlew testDebugUnitTest                  # incl. Lane9OtpDetectorTest, OtpDetectorTest
./gradlew assembleDebug
# then the touched area's scripts/test-*.sh on emulator-5558 (5557 for A11)
```

Watch especially: source-parsing tests (12 files parse `src/main` as text —
keep delegating fun signatures in `Repository.kt`/`MainActivity.kt` during
facade phases), `PreviewCoverageTest`/`PreviewPlacementTest` (ChatScreen
extraction §6), `TranslationParityTest` (no new strings in any step above),
`NavTransitionDepthTest` (§5 step 5).
