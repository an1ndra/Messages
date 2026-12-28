# Lane 12 integrator patches — Competitive Features (offline only)

Branch `fix/audit-all-fixes`. Lane 12 agent edited only its owned files
(`data/InboxCategory.kt`, `data/SettingsStore.kt`, `ui/MessageReactions.kt`
— the reactions object lives in `ui/`, there is no `data/MessageReactions.kt`
— plus new `data/EmojiGrid.kt`, `data/SegmentCounter.kt`, `data/ReadAloud.kt`,
`data/Lane12*Test.kt`, `scripts/test-audit-lane12-features.sh`). This file is
the integrator's work list: schema SQL, wiring snippets, and deferred items.
Nothing here was implemented by Lane 12 where it says PATCH/DEFERRED.

ID mapping below follows the order features were enumerated for the lane
(5 fixed + 17 patch/deferred = L12-01..L12-22); reconcile against the audit
spreadsheet if its numbering differs.

## Part B — impossible offline, implemented NONE (explicit)

| Feature | Why impossible here | Disposition |
|---|---|---|
| RCS messaging | Needs Google Jibe / carrier RCS backend, Play-services identity, server provisioning. An offline FOSS SMS app cannot enrol. | NONE. Not scaffolded. |
| Link previews | Needs a network fetch of arbitrary URLs (privacy leak, SSRF surface, battery). App is offline-first. | NONE. URLs stay plain text/links. |
| Cloud backup/sync | Needs an account + server + transport encryption story. Local SAF/file backup already exists. | NONE. |
| Online GIF/sticker search | Needs Tenor/Giphy-class API keys + network. Bundled pack instead (L12-13). | NONE (online). Bundled scaffold only. |

## Fixed by Lane 12 (logic + storage; UI wiring = patches W1–W5 below)

- **L12-01 Spam scorer** — `SpamScorer` in `data/InboxCategory.kt`: first-time
  sender + shortcode/alphanumeric shape + promo wording → `InboxCategory.SPAM`
  (tab, never a block; user rules still win; `SettingsStore.spamScoringEnabled`
  switches it off). `classify(...)` gained defaulted params
  `firstTimeSender=false`, `spamScoringEnabled=true`, so existing callers are
  unchanged. Signals/score are exposed (`SpamVerdict`) for display/undo.
- **L12-02 `defaultSmsPromptSeen`** — `SettingsStore.defaultSmsPromptSeen`
  (one-shot pref, no revision bump, like the other seen-flags).
- **L12-03 Emoji grid + recents** — `data/EmojiGrid.kt` (`EmojiGrid` curated
  categories, `EmojiRecents` pure most-recent-first logic, `\u0001`-encoded),
  `SettingsStore.emojiRecents`/`recordEmojiRecent`, and
  `MessageReactions.barEmojis(recents)`/`recordRecent` in `ui/MessageReactions.kt`
  (default bar unchanged when recents are empty).
- **L12-04 Segment counter** — `data/SegmentCounter.kt`: GSM-7 basic+extension
  septets, UCS-2 switch, 160/153 and 70/67 segmentation. Pure, no Android types.
- **L12-05 Read aloud** — `data/ReadAloud.kt`: `ReadAloudText.prepare/chunks`
  (pure) + `ReadAloud` TextToSpeech wrapper that returns false instead of
  failing when no engine exists.

Tests: `Lane12SpamScoreTest`, `Lane12SegmentCounterTest`,
`Lane12EmojiRecentsTest`, `Lane12ReadAloudTest` (all under
`app/src/test/java/com/anindra/messages/data/`).
Script: `scripts/test-audit-lane12-features.sh`.

## Wiring patches for the fixed logic (integrator, small)

### W1 — L12-01: pass first-time + switch from `MainActivity.classifyInboxCategories`
Anchor: `MainActivity.kt` ~L307 (`InboxCategoryRules.classify(...)` call).
Pending there is `category.isBlank()` — i.e. first classification — so:

```kotlin
convo.id to InboxCategoryRules.classify(
    address = convo.address,
    body = convo.snippet,
    hasOtpCode = OtpDetector.findRanges(convo.snippet).isNotEmpty(),
    savedContact = convo.name.isNotBlank() && convo.name != convo.address,
    rules = rules,
    firstTimeSender = true,                       // pending == never classified
    spamScoringEnabled = settings.spamScoringEnabled
).key
```

`Repository.promoteToOtpCategory` needs no change. Settings UI row for
`spamScoringEnabled` is a strings_settings patch (see Strings below) — the
pref works without it.

### W2 — L12-02: gate the default-SMS prompt on the seen flag
Anchor: `MainActivity.kt` ~L1906 `LaunchedEffect(Unit)` and the dialog at
~L1954 (`onDismissRequest`, confirm and dismiss buttons).

```kotlin
if (!isDefaultSms && !settings.defaultSmsPromptSeen) showDefaultSmsDialog = true
```
and in every dismiss path (including `onDismissRequest`): `settings.defaultSmsPromptSeen = true`.

### W3 — L12-03: emoji grid panel + reaction-bar recents (`ChatScreen.kt`)
Anchors: the `AnimatedVisibility(showEmoji)` Row (~L1879, iterates the flat
`EMOJIS` list) and `ReactionBar` (~L716, iterates `MessageReactions.EMOJI`).

- Replace the Row with a vertically scrolling grid: recents section first
  (`vm.settings.emojiRecents`, shown only when non-empty), then
  `EmojiGrid.categories` pages (`EmojiGrid.rows(...)`, `COLUMNS = 8`).
  Tap inserts into the draft AND `vm.settings.recordEmojiRecent(e)`.
- `ReactionBar`: iterate `MessageReactions.barEmojis(vm.settings.emojiRecents)`;
  on react also `vm.settings.recordEmojiRecent(emoji)`.

### W4 — L12-04/L12-19: segment counter in the composer (`ChatScreen.kt` InputBar)
Anchor: `InputBar` composable (~L3917) / draft state in `ChatScreen`.
Show only when it matters (≥1 segment or near a boundary):

```kotlin
val info = remember(draft) { SegmentCounter.analyze(draft) }
if (info.segments > 1 || info.encoding == SmsEncoding.UCS2) {
    Text("${info.remainingInSegment} · ${info.segments}", /* caption style, near send */)
}
```
Use `strings_chat` keys below; keep it out of the way for ordinary short texts.

### W5 — L12-05: "Listen" item on a message (`ChatScreen.kt`)
Anchor: message long-press/selection actions (~L2596 toolbar region).
One hoisted instance per chat screen:

```kotlin
val readAloud = remember { ReadAloud(context) }
DisposableEffect(Unit) { onDispose { readAloud.shutdown() } }
// action: if (!readAloud.speak(msg.body)) Toast.makeText(..., R.string.chat_read_aloud_unavailable, ...).show()
```
Stop on dispose/navigation; a second tap while speaking calls `readAloud.stop()`.

## Deferred patches (integrator / owning lane)

Schema note: `Repository.kt` is the sole schema owner (`DB_VERSION = 35`).
All columns below land in ONE bump to 36 with matching `onCreate` columns and
backup/restore coverage (`DatabaseCompatibilityTest`, `LegacyBackupSchemaTest`
will pin the new shape). Consolidated migration SQL:

```sql
ALTER TABLE conversations ADD COLUMN remind_at INTEGER NOT NULL DEFAULT 0;      -- L12-06
ALTER TABLE conversations ADD COLUMN locked INTEGER NOT NULL DEFAULT 0;         -- L12-07
ALTER TABLE conversations ADD COLUMN sub_id INTEGER NOT NULL DEFAULT -1;       -- L12-08
ALTER TABLE conversations ADD COLUMN accent INTEGER NOT NULL DEFAULT -1;       -- L12-16
ALTER TABLE messages ADD COLUMN reply_to INTEGER NOT NULL DEFAULT 0;            -- L12-09
```
`hasColumn(...)`-guard each in `onUpgrade` like the existing repairs, and add
them to the `onCreate` CREATE TABLEs and every conversation/message SELECT.

### L12-06 Remind/snooze — PATCH (Repository + ConversationsScreen + alarm)
- `remind_at` epoch-ms; 0 = none. Snooze targets: 1h/tomorrow presets.
- Repository: `setRemindAt(id, at)`, list filter for a "Reminders" scope.
- Alarm: reuse the exact-alarm pattern in `sms/ScheduledMessageSender.kt`
  (`setExact(RTC_WAKEUP, ...)` + receiver + `SCHEDULE_EXACT_ALARM` handling at
  ~L96-126) with a new `ReminderReceiver` that re-posts the conversation
  notification via `NotificationHelper`. There is no boot receiver today:
  reschedule from a scan of `remind_at > now` on app start (MainActivity) —
  simplest correct option; a BootReceiver is the alternative.
- UI: long-press/swipe action on the conversation row + a clock badge on the
  row when `remind_at > now` (ConversationsScreen row; god-file patch).
- Strings: `conversations_remind`, `conversations_remind_1h`, `..._tomorrow`.

### L12-07 Per-conversation lock — PATCH (depends on Lane 6 relabel)
- **Honest labelling first:** per-*message* locking already exists
  (`messages.locked`, ChatScreen selection actions, `MessageLockCrypto`).
  Lane 6's relabel must land before this ships so the conversation toggle is
  not confused with it.
- `conversations.locked`: when 1, every *incoming* message inserted for that
  thread is stored `locked=1` (hook the ingest insert in Repository /
  `data/InboundIngest.kt`), list snippet shows the locked placeholder, and
  opening the chat still requires the existing unlock flow.
- UI: toggle in contact/conversation details (next to the existing lock row).

### L12-08 Per-conversation SIM — PATCH (Repository column + picker sheet)
- `conversations.sub_id` (-1 = follow global `SettingsStore.simSubscriptionId`).
- ChatScreen seeds `currentSimId` from `convo.subId` when > -1 (anchor ~L1123
  `mutableIntStateOf(vm.settings.simSubscriptionId)`); the existing SIM-cycle
  button (SimSwitcher, ~L1206) writes back via a new
  `Repository.setConversationSubId`. Picker sheet only needed if cycling is
  deemed undiscoverable — cycling already exists, so a sheet is optional.
- Do NOT store this in SettingsStore prefs (Lane 12 was told no); column only.

### L12-09 Quoted replies — PATCH ⚠ maintainer approval obtained via user scope choice — flag before merging
- `messages.reply_to` = quoted message id (0 = none).
- Send: `Repository.sendText/sendTextAsMms` gain `replyTo: Long = 0`; stored
  body keeps the wire prefix form the recipient sees (SMS has no native
  quoting): first line `> <one-line quote>` then the reply text, and
  `MessageBody`/rendering strips a leading `> ` quote line back into a quote
  card when `reply_to` resolves (degrades to plain text for imported rows).
- Render: quote card above the bubble in ChatScreen (patch anchor: bubble
  composable ~L363), tap scrolls to the original.
- ⚠ This changes the stored/wire body shape. Approval was given via the user
  scope choice for this lane; integrator must still flag it in the PR since
  backup schema tests and other imports read `body`.

### L12-10 Starred folder entry — PATCH (ConversationsScreen + MainActivity route)
Starred already works as a search scope (`Repository.starredMessages`,
`StarredHitRow` in ConversationsScreen ~L1612). Missing is a folder entry:
- Row (with Spam & Blocked / Trash entries) opening the same list without a
  query; reuse `StarredHitRow` in a dedicated screen or a no-query scope.
- MainActivity: new `when` key — add it to `NavTransitionDepthTest`'s
  `NON_ROUTE_WHEN_KEYS` if it is not a routed screen (AGENTS.md trap), or add
  a proper `routeDepth` entry if it is.
- String: `conversations_starred_folder` (strings_conversations.xml).

### L12-11 Scheduled presets + body edit — PATCH (Lane 3 owns the screen)
- Presets are composer-side: chips "Tomorrow 09:00" / "Next Monday 09:00" in
  the schedule picker used from `ChatScreen` (`scheduleStep = "date"` path,
  ~L2000). Computes the instant locally; no schema change.
- Body edit: `ScheduledMessagesScreen`'s edit dialog (~L194) is
  reschedule-only today (`ReschedulePicker` → `vm.rescheduleMessage`). Add a
  body field + `Repository.updateScheduledBody(id, body)`
  (`UPDATE scheduled_messages SET body=? WHERE id=?`). Lane 3 implements.

### L12-12 Delayed-send for media — PATCH (ChatScreen)
Text delay exists (`pendingSendText`/`sendCountdown`, ~L1978) but
`sendPendingMedia()` (~L1308) sends immediately. Unify: one
`PendingSend` (Text | MediaAlbum) held during the countdown, executed on
expiry; Undo cancels either. No MainActivity change needed.

### L12-13 Sticker/GIF bundled pack — SCAFFOLD (no assets fabricated)
No binary assets were created (none available/licensed in-repo). Scaffold:
- `AttachTray` already grows rows beyond 6 tiles (`AttachTray.kt` computes
  `rows` from tile count), so a 7th `AttachAction("Stickers", ...)` in
  ChatScreen's actions list (~L2123) needs no tray change.
- Pack generation (maintainer, one-off): collect openly licensed static
  WebP (512×512, ≤ ~200 KB each) / GIF (≤ ~1 MB) files into
  `app/src/main/assets/stickers/pack1/` with a `manifest.json`
  (`[{"file":"wave.webp","alt":"waving hand"}]`); record licences in
  `assets/stickers/NOTICE`.
- Loader: `assets.list("stickers/pack1")` → grid sheet → insert via the
  existing media path (`vm.sendMediaAlbum` with the copied cache URI,
  `media_type` image). Animated WebP/GIF render via Coil in bubbles already.

### L12-14 Voice seek/speed — PATCH (Lane 4 owns VoiceBubble/VoicePlayback)
`voice/VoicePlayback.kt` wraps `MediaPlayer` (~L49-70). Add `seekTo fraction`
via `player.seekTo((duration*f).toInt())` and speed via
`player.playbackParams = PlaybackParams().setSpeed(s)` (API 23+, minSdk 29 OK);
UI slider + speed chip in `ui/VoiceBubble.kt`. No schema change.

### L12-15 OTP tap-copy + phone linkify — PATCH (ChatScreen)
- OTP ranges are styled only in `styledBody` (~L3266). Add a
  `LinkAnnotation.Clickable` copying `body.substring(range)` to the clipboard
  + toast (`chat_otp_copied`).
- Phone numbers: extend `Linkify.addLinks(spanned, Linkify.WEB_URLS)` (~L3236)
  with `PHONE_NUMBERS`, keeping the `BidiText.isolateNumberRuns` remap and
  the `hideUrls` interplay in `ConversationPreview` intact (test both).

### L12-16 Per-conversation accent — PATCH (Repository column + ChatScreen/Theme use)
`conversations.accent` stores a scheme-role *index* (or -1), never a hex
colour (hard rule 1). Picker in conversation details writes it; ChatScreen
bubble colours read it as an override of the incoming/outgoing scheme roles.
Theme.kt change is the theme lane's patch.

### L12-17 OTP retention bucket — PATCH (Repository/RetentionPolicy SQL)
Add `OTP_MESSAGES` to `RetentionBucket` + days from the spam span initially:
```sql
-- RetentionPolicy.sql(OTP_MESSAGES), messages table (no alias, unqualified cols):
conversation_id IN (SELECT id FROM conversations WHERE category='otp') AND timestamp<?
```
Wire through `activeBuckets(...)`, a `KEY_RETENTION_OTP` toggle +
`retentionOtpDays` in SettingsStore (Lane 12 owns that file), a row in
`RetentionControls`, and the purge caller in Repository. Age from message
timestamp; never purge a thread's non-OTP neighbours because category lives
on the conversation opened by the OTP.

### L12-18 Photo editor — DEFERRED with plan (needs maintainer yes: new UI)
No code. Plan: v1 = rotate 90° + square crop, implemented with `Bitmap`
matrix ops at send time in the existing media pipeline (no new dependency —
offline constraint), entry from the image viewer. Markup/filters are v2 and
need an explicit maintainer decision (AGENTS.md hard rule 9: ask first).

### L12-19 Segment counter UI — see W4.

### L12-20 7726 report-spam — PATCH (ContactDetailsScreen block dialog)
79-char US forwarding shortcode. Anchor: block confirmation in
`ContactDetailsScreen.kt` (~L482/L589, `contact_block_report`).
Add an unchecked-by-default checkbox ("Also forward to 7726 to report spam",
`contact_block_report_7726`); on confirm with it checked and a dialable
number, send `SPAM <sender> <body>` to `7726` via the existing SMS send path
(new `Repository.sendReportForward(sender, body)`), only in regions where
7726 operates (gate on `SettingsStore.phoneRegion` == US, else hide/disable
with the helper text). Never on by default — forwarding is an external send.

### L12-21 Two-pane (Medium+) + hinge + Ctrl+Enter — PATCH (MainActivity + ChatScreen)
- Two-pane: `calculateWindowSizeClass` in MainActivity; at Medium+ render
  list and chat side-by-side instead of `AnimatedContent` swapping. Needs
  `androidx.window` — verify it is on the classpath (not in
  `gradle/libs.versions.toml` today), else defer the hinge half.
- Hinge: `WindowLayoutInfo` `FoldingFeature` bounds (horizontal hinge) pad
  the chat pane so no content crosses the fold.
- Ctrl+Enter: `onPreviewKeyEvent` on the composer `TextField` in `InputBar`
  (`ChatScreen.kt` ~L3917): Enter with Ctrl/meta → invoke the same send
  callback; plain Enter keeps the newline.

### L12-22 Wear — DEFERRED (documented)
No wear module exists and none was scaffolded. A minimal module needs:
`settings.gradle.kts` wear app module, `com.google.android.gms:wearable`
DataLayer for message summaries, notification permission mirroring, and a
reply intent back to the phone. The existing notification Reply action
already covers the wrist quick-reply 80% case. Revisit only with a paired
device to verify on; effort is a new module, not a patch.

## Strings the integrator must add (+ all 13 locales, per TranslationParityTest)

Lane 12 added no strings. Proposed keys (English source):
- `strings_settings.xml`: `settings_spam_scoring` "File first-time promo texts under Spam",
  `settings_spam_scoring_subtitle` "Shortcode or sender-ID texts with offers, grouped in the Spam tab. Never blocked."
- `strings_chat.xml`: `chat_segment_remaining` ("%1$d left · %2$d messages" — or reuse
  formatting in W4), `chat_read_aloud` "Listen", `chat_read_aloud_unavailable`
  "Speech is not available on this device", `chat_otp_copied` "Code copied".
- `strings_conversations.xml`: `conversations_starred_folder` "Starred",
  `conversations_remind` "Remind in", `conversations_remind_1h` "1 hour",
  `conversations_remind_tomorrow` "Tomorrow".
- `strings_settings.xml` (retention): `settings_retention_keep_otp` "Keep OTP messages for".
- Contact details: `contact_block_report_7726` "Also report this number to 7726 (US)".
Files per existing split (`strings_chat/settings/conversations.xml`), NOT
`strings_main.xml`. "AMOLED" casing note in AGENTS.md does not apply here.

## Verification for the integrator (AGENTS.md hard rule 5)

1. `./gradlew testDebugUnitTest` — Lane12*Test green, plus
   `InboxCategoryTest`/`InboxCategoryOtpTest` unchanged (defaulted params),
   `TranslationParityTest` after strings land.
2. `scripts/test-audit-lane12-features.sh` on `emulator-5558` — must FAIL at
   L12-01 before W1/W2 and PASS after (break-the-fix check: revert W1's
   `firstTimeSender = true`, expect the promo check to fail, restore).
3. Full `scripts/test-*.sh` sweep per AGENTS.md rule 4; track in
   the Notion TODO page via the Notion MCP.

Lane 12 ran no gradle/emulator/screenshots (per task constraint) and staged
and committed nothing.
