# TODO

## #707 follow-up: back gesture scrubbed the rail, keyboard close bounced (2026-12-28)

The new build's fast-scroll rail intercepted a back gesture that started near
the trailing edge and scrubbed the list to the finger's height; the extra
keyboard settle slide also read as a tiny bounce/redraw on keyboard minimise.

- `FastScrollRail` now consumes the down while deciding, treats a horizontal
  swipe past touch slop as a back gesture and cancels without scrubbing or
  tapping the rail; only a vertical drag starts a scrub. A stationary tap
  still jumps to the pressed row.
- The 16dp keyboard settle translation on the chat list was removed; rows
  still snap through the placement gate, with no post-resize slide.
- Tests: `FastScrollRailTest`, `KeyboardItemPlacementTest`, and
  `scripts/test-fast-scroll-rail.sh` (horizontal edge swipe) plus
  `scripts/test-issue-707-keyboard-bottom.sh` (keyboard-close bounce guard).


## Motion consistency across every screen (2026-12-28)

Audit found screens still bypassing the app's motion tokens/Reduce motion:
bare `.animateItem()` in seven lists, default `AnimatedVisibility` transitions
(chat scroll-to-latest button, inbox category chips), raw `tween(100)` in the
calendar picker, and raw tween/spring in the legacy settings/list and a few
guarded branches.

- Added `LazyItemScope.animateListItem(reduceMotion)` in `Motion.kt` (shared
  placement/fade specs) and `Motion.DURATION_SHORT2 = 100`.
- Migrated Trash, Spam/blocked, Scheduled, Add people, New chat, New group,
  Transfer log, Conversations and legacy Conversations to the helper.
- Chat scroll-to-latest, emoji panel, attach tray, bubble entrance, inbox
  category chips, calendar picker, legacy settings highlight, tabs/FAB and
  ContainerTransform now use `motionTween`/`motionSpring`.
- Tests: `MotionConsistencyTest` and `scripts/test-motion-consistency.sh`.

## Inbox old conversations dropped the year (2026-12-28)

The conversation list formatted every non-today/yesterday date with
`DateStyle.Day` (`Jan 23` / `Dec 28`) regardless of year, so year-old threads
looked like this year's dates.

- `listDateStyle()` now chooses `DayWithYear` when the message's displayed
  calendar year differs from `now`'s year; this year keeps `Day`.
- Fixed in `formatListTime`, which also feeds inbox search, spam/blocked rows,
  widgets and the legacy list.
- Tests: `ListTimeDateYearTest` and `scripts/test-list-old-date-year.sh`.

## Chat opens on old messages before jumping to newest (2026-12-27)

Opening a chat composed its LazyColumn at row 0 (the oldest history) and only
moved to the bottom from a LaunchedEffect after the first layout. On a device
with normal animation speed the chat visibly painted old messages for ~0.5s
before jumping to the latest ones.

- `ChatScrollFollow.initialScrollTarget()` picks the newest row (or a focused/
  jumped search row) once the rows are available.
- `ChatScreen` calls `listState.requestScrollToItem(initialRow)` in a
  `SideEffect` before the first measure, so the first painted frame is already
  at the newest message. New-message bottom-follow still works as before.
- Tests: `ChatOpenScrollTest` and `scripts/test-chat-open-no-old-flash.sh`
  (records opening a 200-message thread; no frame may show the oldest marker).

## CodeQL #527/#528: owner-avatar content URI resolution (2026-12-27)

CodeQL still flagged the owner-avatar picker (`ConversationsScreen`) and the
debug owner-avatar probe (`MainActivity`): both opened an externally supplied
URI through `ContentResolver.openInputStream`, and the earlier path-based
validation did not satisfy `java/android/unsafe-content-uri-resolution`.

- New `OwnerAvatarImage` accepts ContentResolver content URIs only through
  `BitmapFactory.decodeStream` (the query's image-decode sanitizer shape),
  validates content scheme/outside `/data`, and stores a PNG bounded to 512px.
- The debug probe's file URI is read directly from the app's own files
  directory (never through ContentResolver); its path is canonicalized and
  confined to `filesDir`.
- Tests: updated `OwnerAvatarUriValidationTest` and `OwnerAvatarWiringTest`,
  plus `scripts/test-owner-avatar-image-sanitize.sh` (1024px input becomes a
  512px stored PNG) and existing `scripts/test-owner-avatar.sh`.

## Download Stats badge retry backoff (2026-12-27)

The daily Download Stats workflow timed out fetching the F-Droid API once,
leaving the README F-Droid badge on v1.0.36 while F-Droid already showed
1.0.38. The workflow now retries instead of failing on the first transient
network error.

- `Download Stats` attempt job runs the updater, retries after 1 hour, then
  after 2 hours (`RETRY_DELAYS: "3600 7200"`).
- If all three fail, the final `retry-later` job waits 5 hours and makes one
  last attempt (`INITIAL_DELAY: "18000"`). Each job stays under GitHub's 6-hour
  job limit.
- `retry.sh` owns the delay/retry loop; `publish.sh` owns the badge commit and
  push shared by both jobs. `DownloadBadgeTest` pins the 1h/2h/5h schedule.
- Tests: `.github/download-stats/test_retry.py` (run by the workflow
  self-check) and `scripts/test-download-stats-retry.sh`.

## Chat goes blank/faded while the keyboard opens (2026-12-27)

Opening the keyboard shrinks the chat list viewport. Chat rows carried
`LazyColumn` item fade and spring placement animations, so the viewport change
made the whole visible thread fade out and slide back in from its old,
clipped offsets — the screen looked blank for roughly a second or longer on a
device with normal animation speed.

- `ChatScrollFollow.shouldAnimateItemPlacement()` disables row placement
  animation while the IME is open and for 450ms after it closes, so the
  keyboard resize snaps rows into their new positions instead of animating
  from behind the keyboard. New message arrivals still glide.
- Chat rows pass `fadeInSpec = null` / `fadeOutSpec = null` to `animateItem`,
  so a viewport change cannot fade the visible bubbles out and back in.
- The 16dp settle slide added after the snap was dropped on 2026-12-28
  because it read as a bounce/redraw when the keyboard closed.
- Tests: `KeyboardItemPlacementTest` and
  `scripts/test-chat-keyboard-no-blank.sh` (emulator-5558: fails 4 blank/faded
  frames on the old build, 93/93 frames clean on the fixed build).

## Chat: no inline text selection, no jump-to-latest shadow (2026-12-27)

Long-pressing a chat bubble started Android text selection (highlighted words
with drag handles and Copy/Share) instead of the app's message selection, and
the scroll-to-latest button carried a drop shadow.

- Removed the inline `SelectionContainer` wrappers from `ChatBubble` and the
  scheduled/preview `MessageRow` bubbles. Long press goes back to the app's
  message selection toolbar; `TextCopyDialog` keeps its explicit selectable
  text dialog.
- `SmallFloatingActionButton` for scroll-to-latest now uses zero elevation in
  all states (`FloatingActionButtonDefaults.elevation(0, 0, 0, 0)`).
- Tests: `ChatSelectionShadowTest` (selection wrappers, long-press wiring,
  elevation) and `scripts/test-chat-longpress-no-copy.sh` (4 checks on apksim
  and the Android 12 emulator).

## #736 notification replies ignored the Delivery reports setting (2026-12-27)

Replying from a message notification used `QuickReplyReceiver`, which called
`SmsSender.sendChecked()` without the `wantDeliveryReport` argument, so it
defaulted to false and no delivery PendingIntent was registered. With Delivery
reports enabled the reply stayed Sent while the same text sent from the chat
screen reached Delivered.

- `QuickReplyReceiver` now passes `repo.settings.deliveryReportsEnabled` as
  `wantDeliveryReport` for 1:1 SMS replies, matching the chat and scheduled
  send paths. Group replies still use the existing MMS path.
- No schema, message, provider-row or existing-data changes; only future
  notification replies request the delivery callback the user already enabled.
- Tests: `NotificationReplyDeliveryReportTest` and
  `scripts/test-issue-736-notification-reply-delivery.sh` (fails 4/2 on the
  old build with status `sent`, passes 6/0 on the fixed build on
  `emulator-5558`).

## #712: deleting from notification left the conversation unread (2026-12-27)

Deleting the newest incoming message via the notification soft-deleted the row
and rebuilt the conversation preview, but left `unread_count` unchanged. With
unread-at-top enabled the thread stayed on top showing only older, read
messages.

- `UnreadCountRestore.afterDeletingIncoming()` drops one unread for the newest
  live incoming message only; `Repository.setMessageDeleted()` skips outgoing,
  already-deleted and non-newest messages and leaves other unread messages alone.
- Preview/timestamp still refresh to the older message; older messages and all
  existing data are untouched.
- Tests: `NotificationDeleteUnreadTest` and
  `scripts/test-issue-712-notification-delete-unread.sh` (fails the unread check
  on the old build, passes 6/0 on the fixed build on `emulator-5558`).

## #707: chat thread stayed under the composer when the keyboard opened (2026-12-27)

The bottom-follow effect only lived for 10s after a chat opened/new message
arrived, and `userDraggedList` latched on the first drag. When the keyboard
shrank the list without moving its scroll offset, the newest messages slipped
under the composer; returning to the bottom by hand/jump button never re-armed
the follow.

- `ChatScrollFollow.isAtBottom` and `shouldPinToKeyboardBottom` decide from the
  last row's bottom edge vs the list viewport minus trailing padding.
- `ChatScreen` remembers whether the thread was parked at the bottom before the
  IME inset arrives (frozen while the keyboard is open), keeps a parked thread
  pinned across the inset animation, and leaves a thread scrolled into history
  untouched. Drag end refreshes the parked state; jump-to-latest re-arms the
  search pin and keyboard pin.
- Tests: `ChatScrollFollowTest`, `ImeGuardTest`, `ScrollFollowGuardTest`, and
  `scripts/test-issue-707-keyboard-bottom.sh` (emulator-5558: real keyboard
  reproduction saved in screenshots/issue707-before-after.png).

## #740: merged duplicate threads lost their scheduled-message link (2026-12-27)

`mergeSplitConversations()` moved messages and notification rows to the surviving
conversation then deleted the absorbed row, but `scheduled_messages` kept the
old `conversation_id`. Pending scheduled bubbles vanished from the merged chat
and their Open chat action targeted the deleted row, even though the alarm was
still armed and the global Scheduled messages list still held the row.

- Both merge paths (`mergeSplitConversations()` and the participant-migration
  duplicate fold) now run `UPDATE scheduled_messages SET conversation_id=?`
  inside the existing transaction, before deleting the absorbed conversation.
- The scheduled id/body/timestamp/address and its alarm are unchanged; rows for
  other conversations are untouched and no scheduled rows are deleted.
- Tests: `MergeScheduledMessageTest` and
  `scripts/test-issue-740-merge-preserve-scheduled.sh` (fails 4 checks on the
  old build, passes 9/0 on the fixed build on `emulator-5558`).

## #737: merging duplicate threads discarded their unread count (2026-12-27)

`mergeSplitConversations()` folded duplicate spellings of one contact by moving
messages, drafts, archived state and notification rows to the surviving thread,
then deleting the absorbed conversation. Its `unread_count` was never carried
over, so a duplicate with 3 unread messages silently merged into a read thread.

- The merge loop now reads both conversations' `unread_count` and writes
  `mergedUnreadCount(pUnread, sUnread)` on the survivor inside the same
  transaction. Messages, schema and provider rows are untouched.
- Tests: `MergeUnreadCountTest` (sum, negative clamp, merge-loop wiring) and
  `scripts/test-issue-737-merge-unread.sh` (fails on the old build with
  `unread_count=0`; passes with `3`, 4 messages, and the inbox badge).
- Related issue #183's split-thread merge still moves the same messages; no
  existing test or user report expects unread counts to be dropped.

## #739: merging duplicate threads dropped a muted chat's channel (2026-12-27)

A duplicate thread's mute lives in its Android channel
`messages_convo_<conversationId>`. `mergeSplitConversations()` always kept the
oldest row and deleted the duplicate, so a muted duplicate's channel was
orphaned/pruned and the surviving chat notified again.

- `preferredMergeSurvivor()` keeps the oldest muted duplicate as the survivor
  (or the oldest muted row when several are muted); with no muted channel the
  older/default primary stays, matching #183. Both `mergeSplitConversations()`
  and the participant-migration duplicate fold use it.
- `NotificationHelper.conversationChannelMuted()` distinguishes a real muted
  channel (`IMPORTANCE_NONE`) from a missing channel. Existing channels are kept
  in place, not recreated, so Android's user-owned mute/sound settings survive.
- Tests: `MergeNotificationProfileTest`; regression
  `scripts/test-issue-739-merge-preserve-notification.sh` (fails 2 checks on
  the old build, passes 9/0 on the fixed build on `emulator-5558`).

## #741: deleting a conversation left its scheduled messages armed (2026-12-27)

Scheduled messages live in `scheduled_messages` without a foreign key. Deleting
or trashing a conversation, emptying Trash, retention cleanup and the startup
prune removed the chat/messages but left its scheduled rows, AlarmManager alarms
and countdown cards armed. A due message then still sent and created a new chat.

- Every conversation delete path now removes that chat's scheduled rows, cancels
  each alarm (`ScheduledMessageSender.cancel`) and cancels its pending card
  (`ScheduledNotifications.cancel`): Trash move, permanent delete, empty Trash,
  retention buckets and emptied-conversation prune.
- `ScheduledMessageSender.buildPendingIntent` now sets the package on the cancel
  PendingIntent too, matching the scheduled alarm so `AlarmManager.cancel`
  actually removes it.
- The scheduled alarm receiver also refuses to send when the stored row's
  conversation is missing or trashed (and deletes the stale row/card), protecting
  old orphaned alarms from before this fix.
- Tests: `ScheduledDeleteCleanupTest` and
  `scripts/test-issue-741-delete-cancels-scheduled.sh` (fails 3 checks on the old
  build, passes 6/0 on the fixed build on `emulator-5558`).

## #709: comma in a 1:1 contact name drew stacked group initials (2026-12-27)

`conversationAvatarSpec` split the display name on `", "` before checking
whether the chat was a group, so a 1:1 contact saved as "McDonald, Fergus" drew
two stacked circles (M and F) while Details listed one person. Group status now
comes from real membership: a non-blank generated/custom group title or more
than one recipient. The comma split only runs for an actual group, and a 1:1
keeps its contact initial or silhouette.

- `ConversationAvatar` derives `isGroup` through
  `conversationIsGroup(groupTitle, memberAddresses)` and passes it to
  `conversationAvatarSpec`, so existing 1:1 rows with one recipient entry stay
  1:1 and real groups keep their stacked/titled avatars.
- Tests: `ConversationAvatarSpecTest` (comma-name 1:1, real group membership)
  and `GroupAvatarPhotoTest`; regression
  `scripts/test-issue-709-comma-contact-avatar.sh` seeds a 1:1 named
  "McDonald, …" and asserts one address-keyed avatar probe instead of the
  stacked title-keyed probes.

## Animated fast-scroll rail for inbox and chat (2026-12-27)

Added a fast-scroll rail on the trailing edge of the conversation list and chat
message list: nothing is drawn while idle and there is no track line, so it
overlays the list without taking layout space. Normal scrolling shows only a
slim neutral-gray rectangular bar (outline role, 4dp wide, 40dp tall, radius
2dp, inset 4dp). Only while the user presses or drags the rail does it widen
1.5x to 6dp and show a compact date-only gray bubble
(surfaceVariant/onSurfaceVariant roles, Today/Yesterday or full weekday +
date, 14sp labelLarge, 10dp/6dp padding, radius 10dp, 10dp gap) for the
top-most row. The bar hides 1s after the list settles.

- `FastScrollRail` + `FastScrollRailSpec`: scrollable-only visibility, 100ms
  scale/fade, 1s hold after scroll/drag, proportional thumb travel, and
  tap/drag scrubbing anywhere on the edge strip.
- The rail's content description reports the label and row position
  (`"<date>, N of M"`) so UI scripts can assert scroll state from dumps.
- `ChatScreen` releases bottom follow on `onScrubStart`, so dragging the rail
  into history does not snap the thread back to the newest message.
- Tests: `FastScrollRailTest` (geometry, pressed-only 1.5x width, compact
  bubble, date-only formatting, wiring) and `scripts/test-fast-scroll-rail.sh`
  (12 checks on apksim and 12/0 on the Android 12 emulator with `MODE=adb`).

## German blocked-folder title reverted by Crowdin sync (2026-12-27)

The Dec 25 Crowdin sync (PR #706) reverted `values-de`'s
`conversations_spam_blocked` to "Spam und blockiert" and
`conversations_spam_blocked_empty` to the spam wording, so
`BlockedFolderLabelTest` failed on Develop and the `Build + unit tests`
check failed on every PR branched from it.

- Restored `values-de` to "Blockiert" and "Keine blockierten
  Unterhaltungen".
- The German translation in Crowdin still has the old wording, so the next
  sync will revert this again until it is corrected there.
- Tests: `BlockedFolderLabelTest` (3) and the full unit suite pass again.

## #713 old-install migration could wipe message history (2026-12-26)

The `<26` rebuild of `conversations` renamed the old table before dropping it.
With foreign keys enabled, SQLite 3.26+ rewrote child `REFERENCES` clauses to
the renamed table, so the drop cascaded through `messages`,
`conversation_notifications`, `conversation_recipients` and
`message_provider_ids`, leaving empty conversations on old installs.

- `dropConversationAddressUnique` now builds `conversations_new` beside the old
  table, copies the rows, drops the old table and renames the replacement, so
  no child reference is rewritten. `onConfigure` keeps foreign keys off only
  while upgrading from versions 1–25 and `onOpen` turns them back on after the
  upgrade transaction commits.
- Tests: `GroupStartsEmptyTest` migration assertions plus
  `scripts/test-migration-foreign-keys.sh` (11 checks, fails 5 on the pre-fix
  build). Verified on the Android 11 AOSP emulator (API 30) and Android 12.

## MMS provider subject column is `sub`, not `subject` (2026-12-27)

`content://mms` exposes the subject as `sub`. `MmsProviderReader` projected
`subject`, so providers rejected the projection and the fallback dropped the
subject; subject-only MMS were skipped as blank. The provider mojibake repair
query also used `subject` and always failed.

- `MmsProviderReader` reads `sub`, then falls back to the `subject` alias and
  finally the plain projection; the subject column is read from whichever of
  the first two the cursor carries.
- Tests: `MmsSubjectColumnTest`; regression
  `scripts/test-mms-subject-column.sh` seeds a subject-only MMS and asserts it
  imports (fails 2/2 before the fix, passes after).

## #711 Google Messages SMS reactions (2026-12-27)

Google Messages sends reactions over SMS as an emoji in curly quotes and `to`,
padded with invisible hair/zero-width spaces (`\u200A\u200B👍\u200B to
“\u200A…\u200A”\u200A`); removal is `Removed <emoji> from “…”`. They used to
arrive as plain text bubbles.

- `ReactionFallback.parse` strips the invisible padding (keeping U+200D so ZWJ
  emoji survive) and parses the `<emoji> to “…”` form; the existing `Removed …
  from` and iOS worded-tapback parsing handle Google removals and iOS tapbacks.
- Quote-free notices sent by this app stay ordinary messages (per #188/PR #539).
- Only incoming messages are parsed: no schema changes, no bulk rewrites, and
  existing SMS/MMS rows and provider rows are left untouched.
- Tests: `ReactionFallbackTest` (15 cases); `scripts/test-google-reactions.sh`
  **10/0** and `scripts/test-ios-reactions.sh` **11/0** on Android 12
  `emulator-5558` (live add/remove + existing SMS/MMS untouched).

## #722 MMS text charset conversion uses incomplete charset mapping (2026-12-27)

`CharacterSets.charsetFor()` only mapped a small MIBenum set and silently fell
back to UTF-8. `MmsSupport.decodeText()` already decoded EUC-KR, EUC-JP, GBK,
GB2312, GB18030, ISO-2022-KR/JP/JP-2, Big5-HKSCS and UTF-16/UCS-2, so the
provider store decoded those text parts and subjects as UTF-8, losing bytes
before `Part.TEXT` was written.

- `CharacterSets` now carries the complete WAP table and exposes
  `charsetOrNull()`; `charsetFor()` keeps the UTF-8 fallback for unknown codes
  and maps UCS-2 to UTF-16BE.
- `MmsSupport.decodeText()` delegates to the shared table instead of keeping a
  second copy, still throwing for unknown codes.
- Tests: `CharacterSetsTest`, `TelephonyMmsStoreTest.nonUtf8TextIsStoredWithItsDeclaredCharset`
  and `MmsSupportTest.charsetTableAgreesWithDecodeText` fail pre-fix and pass
  after. Regression: `scripts/test-mms-charset-mapping.sh`.

## #696 Provider copies still garbled after the display fix (2026-12-26)

The reporter confirmed the on-screen repair worked, then found that a backup
tool or another SMS app still read `Ã§` and garbled emojis (#696 comment
8075324552). The real cause was in our inbound MMS store: the downloaded PDU's
UTF-8 caption bytes were written into the provider TEXT column as an
ISO-8859-1 string (`new String(bytes, ISO_8859_1)`), so `ç` became `Ã§` in the
system provider that other apps and backups read. The old display repair then
unwound that mojibake only in this app.

- `TelephonyMmsStore` now decodes text parts using the part's declared charset
  and writes real Unicode into the provider TEXT columns; encoded headers,
  addresses and loaded part bytes follow the same convention.
- Inbound SMS bodies are written back to `content://sms` during sync and on the
  live receiver insert; MMS text parts (both `text` column and data-file backed)
  and the `subject` fallback are rewritten as UTF-8. Best-effort, so a
  non-default handler keeps its local repair.
- A new one-shot `providerMojibakeRepairDone` pass rewrites MMS rows already
  stored before this change (complete rows are skipped by the import); newly
  imported MMS are repaired as they arrive.
- Tests: `TelephonyMmsStoreTest.nonAsciiTextIsStoredDecodedNotAsLatin1Bytes`,
  `ProviderMojibakeRepairTest` covers sync wiring, the SMS body column, MMS
  part/subject write-back, targeted new-MMS write-back and the SmsReceiver
  insert. Regression: `scripts/test-issue-696-provider-repair.sh` asserts both
  provider rows read clean and local bodies still match.

## #720 Provider mojibake repair corrupts clean cp1252 SMS (2026-12-27)

Clean cp1252 punctuation beside an accented letter can spell valid UTF-8 for a
CJK character: `é` (0xE9) followed by `…` (0x85) and `”` (0x94) decodes as
U+9154 (`酔`). `Mojibake.repair` accepted that as mojibake and the new provider
write-back persisted `café…”` as `caf酔` into both `content://sms` and the local
database.

- `Mojibake.repairRun` now rejects a non-Latin decode when the run contains
  printable cp1252 replacements and no C1 control — the same rule
  `repairWindows1252` already used — so clean Western text stays untouched.
- `MojibakeTest.leavesCleanCp1252TextThatLooksLikeUtf8Alone` pins the exact
  `café…”` case and idempotence.
- Regression: `scripts/test-provider-mojibake-clean.sh` seeds a clean
  `café…”` SMS and a genuinely mangled SMS; fails 3 checks on the pre-fix
  build, passes 7/0 after. Verified on emulator-5556 with provider and local
  rows both still `café…”` and mangled `Déjà vu ça 😀` repaired.

## #724 Archive Lock bypasses (2026-12-27)

- `ArchiveLockSession` is now an observable `StateFlow`; both conversation lists
  collect it live, close Archived when the session re-arms, and prune sealed
  rows from selection. Sealed archived rows are excluded from row toggle,
  Select all, bulk archive and bulk delete.
- Starred search passes `includeArchived = allowsArchived(...)` into the
  repository query and gates a stale hit's tap through `promptArchiveUnlock`.
- No schema/migration or stored-message changes: archived, starred and message
  rows are untouched; backups are unaffected.
- Tests: `ArchiveLockTest`, `ConversationSelectionTest`;
  `scripts/test-archive-lock-bypass.sh` (11/0 on emulator-5558; 6/5 before fix).

## #726 Chat search result jump stays on the hit (2026-12-27)

Tapping an older result from in-chat search scrolled to that message, then the
bottom-follow effect saw the list away from the newest row and snapped back on
a freshly opened chat.

- `ChatScreen` remembers the jumped hit (`jumpedSearchId`) after `jumpMessageId`
  is consumed; the bottom-follow, newest-row and retry effects stay idle while
  it is pinned, and a drag or jump-to-latest clears it.
- `ChatScrollFollow.shouldFollowBottom` holds the follow decision;
  `ChatScrollFollowTest` and `ScrollFollowGuardTest` cover the pin plus the
  wiring. `scripts/test-chat-search-jump.sh` fails 4 checks on the pre-fix
  build and passes 8/0 on apksim after the fix.

## #726 follow-up: in-chat search result bar and highlighting (2026-12-27)

Tapping an in-chat search result closed the overlay and jumped to the message
without showing the query, highlighting matches, or keeping a GM-style result
counter. The old `ChatSearchBar` from before #669 was left unused.

- Tapping a result now hands its query back to the chat (`inChatQuery`), so the
  chat stays in search mode and every bubble match is highlighted persistently
  (`MessageSearch.ranges` on all bubbles, `tertiaryContainer` spans).
- Added `ChatSearchResultsBar` under the chat top bar with `N/M results found`
  and previous/next arrows (`navigateSearchMatch`) that move focus and scroll.
  Counter wording updated in all 13 locales.
- Matching bubbles are marked as search results for accessibility and tests.
- Link search results use GM-style cards (URL title, domain, sender · time,
  circular link icon) while text/media cards keep the existing layout.
- Search page matches the GM screenshot: 28dp pill with "Search conversation"
  hint (all 13 locales updated), result rows reuse the settings list UI
  (`SettingsGroup` + `GroupedRowCard` with `RowPosition`, 2dp row gaps,
  12dp outer / 4dp inner corners, `background` row colour for contrast,
  `SettingsLayout` padding and row height), and category chips hide once a
  query is typed.
- Tests: `ConversationSearchTest` link-preview + wiring cases;
  `scripts/test-chat-search-results.sh` fails 11 checks on the pre-fix build
  and passes 22/0 on apksim after the fix (including a "filler" search).

## Launcher icon restyle: glossy blue gradient (2026-12-27)

The launcher icon keeps its original design — bubble with tail and three
message lines — and changes style to the Material You reference look.

- Background plate: diagonal periwinkle `#5B7BFF` → deep blue `#1B46E0`
  gradient with a soft radial top-left glow.
- Foreground: white bubble fading to pale blue (`#FFFFFF` → `#E6EEFF`), blue
  gradient message lines (`#1A47D6` → `#3282FF`), same adaptive safe-zone
  outline and 2.5dp line positions.
- Themed/monochrome layer unchanged: bubble fill with the three line capsules
  cut out, so themed-icon launchers tint it with the wallpaper palette.
- Tests: `LauncherIconStyleTest`, updated `ThemedIconTest`, and
  `scripts/test-launcher-icon.sh` (12 checks; fails on the pre-change flat
  icon, passes on the restyle).

## #669 gallery: swipe between pictures, keep scroll position (2026-12-25)

Following up alekksander's report on the per-contact gallery: opening a
picture offered no swipe to the next/previous one, and returning from
the viewer reset the browser to the newest pictures.

- The gallery list state is now saveable per tab
  (`rememberSaveable` + `LazyListState.Saver` in `ContactMediaGrid`), so
  viewer round-trips land back where the reader was scrolling.
- `ImagePreview` pages sideways while fitted (drag past 120dp):
  `ViewerZoom.pageForDrag` decides next/previous; while zoomed the same
  drag still pans. The contact-details call site passes the image
  attachments so Save follows the picture on screen.
- Tests: `ViewerZoomTest` paging cases;
  `scripts/test-669-gallery-swipe.sh` passes 6/0 on emulator-5556
  (scroll to oldest, viewer opens, swipes stay in the viewer, position
  restored on back).

## #701 Archive Lock and Archiving page (2026-12-25)

Archiving is now a page (Settings → Archiving ›) instead of a bare switch:
the existing enable toggle, plus two opt-in switches, both off by default so
today's behaviour is unchanged until turned on.

- **Show archived chats in main list** widens `ConversationList.filter` (new
  `showArchivedInMain`); sealed archived chats never match search.
- **Lock archived chats** reuses the App Lock device-credential proof
  (`verifyForArchiveUnlock`, CryptoObject-bound): opening Archived prompts,
  archiving (swipe, sheet, bulk, chat menu) prompts, and leaving Archived
  re-locks (`ArchiveLockSession`, cleared on screen-off like `LockSession`).
  Locked rows in the main list render sealed — lock avatar, "Locked chat",
  ARCHIVED badge, no name/snippet, no swipe/long-press leak.
- The page also carries the remembered inbound choice (Bring to Inbox /
  Keep archived) as radio rows over the existing
  `keepArchivedOnInbound` store flag the one-time dialog already writes.
- Tests: `ArchiveLockTest` (gate + filter); `scripts/test-archive-lock.sh`
  passes 9/0 on emulator-5558 (enable → prompt → unlock → re-lock → restore).
  Design mockup: `screenshots/issue696/archiving-settings-mockup.png`
  (Photocraft MCP).

## #702 Tappable phone numbers in messages (2026-12-25)

Phone numbers in a bubble are now underlined like links and tappable,
opening the dialer directly (native link behaviour, no custom
dialog/toolbar). Bubble text also sits in a SelectionContainer, so
Android's own selection toolbar (Copy/Share, Call via text
classification) is the system UI for selected text. Detection is shape-first
(`PhoneNumberDetector`: optional +, separators, 7–15 digits) then
validated with libphonenumber for the device region, so fictional
numbers, dates, amounts, cards and tracking strings never get a Call
action. OTP ranges claim their digits first and keep tap-to-copy.
Tracking numbers and other digit-bearing codes (`CodeDetector`) get
the same underline with tap-to-copy, never a Call action.

- Tests: `PhoneNumberDetectorTest` (shapes + false positives);
  `scripts/test-phone-number-tap.sh` passes 6/0 on emulator-5556
  (dialog on tap, OTP unaffected).

## Date-grouped Media browser and default durations (2026-12-23)

The contact Media browser now groups Video, Photos and Audio by local day
(newest first) with plain left-aligned sticky headers: Today, Yesterday, full
month/day for the current year, and a year-bearing label for older media (2024
and earlier).

- Video and Photos use 2-column rounded-square cards. Video cards carry a
  bottom-left date pill and a bottom-right duration pill; Photos cards carry a
  bottom-left time pill that follows the device 12/24-hour setting. Audio keeps
  the source-MMS title-less 56 dp waveform rows with full durations shown by
  default.
- The Media top bar, content surface and sticky date headers all use
  `colorScheme.background`, so dark, AMOLED and dynamic themes stay uniform.
- `VoicePlayback.measureDuration` and `VideoThumbnail.durationMs` now fall back
  from `MediaMetadataRetriever` to `MediaExtractor`, then to the pure-Kotlin
  `MediaDuration` parser (MP3/ID3, MP4/M4A `mvhd`, WAV) so durations render on
  apksim/headless runners and vendor ROMs where the platform metadata APIs are
  stubbed.
- Tests: `MediaDurationTest`, expanded `ContactGalleryTest`, updated
  `scripts/test-669-contact-gallery.sh`, and new
  `scripts/test-media-picker-dates.sh` (22 checks: date/year grouping, sticky
  headers, 12/24-hour badges, video/audio durations, video/photo viewers,
  source-MMS audio rows, 2024 media). Verified in apksim dark mode:
  `screenshots/attach-tray/media-video-durations-apksim.png` and
  `screenshots/attach-tray/media-durations-apksim.png`.

## Attachment tray: tonal icon badges like the M3 Expressive reference (2026-12-23)

The attach tray's six gray cards are replaced by standalone tonal icon badges
with labels underneath, matching the reference design:

- 3x2 grid; 56dp rounded-square badges (18dp radius) in `secondaryContainer`
  with 26dp `primary` icons, 8dp badge-label gap, `labelLarge` onSurface labels.
- 16dp page margins, 12dp column gaps, 16dp row gaps; when the keyboard slot
  is taller than the natural grid, badges, icons and badge corners scale up
  proportionally with the extra height, capped at 20% (56dp -> 67.2dp badge,
  26dp -> 31.2dp icon).
- `AttachTrayMetrics`/`AttachTrayMaterialTest`/`AttachTrayMetricsTest` updated;
  the old per-tile primary/tertiary accent cycle and its test are removed.
- `scripts/test-attach-tray.sh` checks the new `AttachTrayStyle` and
  `AttachTrayItem` traces, including six tonal items and no legacy gray fill.

## #691: blocked alphanumeric senders showed as blank rows (2026-12-23)

Blocked entries whose address is an English name or alphanumeric sender ID
("Digikala", "X1 INFO") rendered blank or digit-only in Inbox settings →
Number blocking. `formatPhoneNumber()` treated every value with fewer than
seven digits as a short code and kept only its digits, which stripped names
to an empty string.

- `formatPhoneNumber()` now returns values containing letters unchanged,
  wrapped in LTR isolates, before the short-code digit filter. Phone numbers,
  short codes and dial strings keep their existing formatting.
- Tests: `ForwardNumberDisplayTest.alphanumericSenderIdsAreKeptWhole` and
  `scripts/test-blocked-numbers-alphanumeric.sh`.

## Contact details: show the 1:1 person in the participant card (2026-12-22)

The participant card used to list members only for groups; a 1:1 showed just
"1 other person" and Add people. It now lists the person too, like Google
Messages: avatar, name (saved contact name, otherwise the conversation title)
and phone number; only extra group members keep the remove control.

Tests: `ContactDetailsWiringTest` and the "participant card lists the person"
check in `scripts/test-contact-details.sh`; verified in apksim
(`screenshots/issue669/gm-person-card.png`).

## In-chat Google Messages-style search (2026-12-22)

The chat now opens the same GM-style search overlay as the 1:1 contact details
page, from the new top-bar Search icon and the overflow menu's Search item.
It replaces the old text-only top-bar search. Results are scoped to the open
chat, tapping a message result jumps to that message in the chat, and home-list
search handoff highlighting still works.

Tests: updated `ConversationSearchTest` and `scripts/test-in-chat-search.sh`;
verified in apksim (`screenshots/issue669/chat-search-gm.png`,
`chat-search-query.png`).

## 1:1 contact details: Google Messages-style search (2026-12-22)

The 1:1 contact details action row now has a third **Search** action next to
Call and Contact. It opens a GM-style conversation search overlay:

- A white pill search field ("Search in chat") on the `surfaceContainer`
  background, with back/close controls and a caret/placeholder gap so the hint
  text stays fully legible while the field is focused. The dialog lays out
  edge-to-edge with status/navigation/IME padding, so the field and category
  chips stay on screen above the keyboard.
- A horizontally scrolling row of outlined category chips with 18 dp icons —
  **Starred, Images, Videos, Sound, Places, Links** — selected via tonal
  `secondaryContainer` fill; icon tint matches the chip label colour. Location search decodes `geo:lat,lng?q=Place` and Maps `q=`
  labels, so typing a place name (e.g. "MG Road") finds the shared location,
  and the Places result shows the place name instead of the raw URI.
- Images/Videos show the existing 3-column tiles, Sound shows the existing
  waveform rows, Links/Places filter messages by URL/map links, Starred lists
  bookmarked messages; typing searches this conversation's messages with the
  match highlighted. Locked messages never surface; Hide links hides URL hits.
- Selecting a category puts a removable chip inside the search pill, matching
  GM's category-filter search bar; tapping a message result returns to the chat.

Tests: `ConversationSearchTest` and `scripts/test-contact-search-gm.sh`;
verified in apksim (`screenshots/issue669/contact-search-gm.png`,
`contact-search-images.png`, `contact-search-query.png`). The incorrect home
search changes were reverted.

## #669: per-contact attachment gallery (2026-12-22)

The contact details page shows shared media in the Google Messages style — a
**Media** card with a count, chevron and horizontal preview strip. Tapping the
header opens a full-screen **Media** browser with Sound / Images / Videos tabs.
Designed first in FigCraft CLI
(`~/Documents/ArtCraft/Agents/FigCraft/messages-gallery/MessagesGallery.figcraft`).

- `ConversationAttachment` + `Repository.conversationAttachments` list
  non-deleted, **unlocked** `image`, `video` and `audio` rows with a media URI,
  newest first; plain text, contact cards and locked media stay out.
- `ContactImagesCard` matches GM's Details page: rounded card, Media header
  with count + chevron, and a lazy horizontal strip of the newest photos **and
  videos** (newest first, video tiles with play badge). Photos open
  `ImagePreview`; the header opens the full Media browser. A video/audio-only
  chat gets the matching summary row instead.
- The Media browser page is Material 3 Expressive: tonal `surfaceContainer`
  background, a single-row `TopAppBar` with a plain back arrow and regular
  `Media` title aligned as in the reference, trailing circular tonal Search
  action, and three full-pill tabs (Video / Photos / Audio)
  with filled/outlined icons, bold active labels, spring press-scale and
  animated selected fill. Photos and Videos are a 2-column grid of 24 dp rounded
  tiles with spring press-scale; Audio uses compact waveform rows and tonal
  empty-state circles. The Media browser opens on the **Video** tab by default
  when a chat has videos (then Photos, then Audio). Trailing circular tonal
  **Search** action opens the conversation search; tab pills are 42 dp inside a 48 dp touch target with
  20 dp filled/outlined icons and spring selected/press scaling. Tapping a
  photo/video closes the browser/search dialog before opening the viewer so
  stacked Dialog windows cannot leave the preview hidden behind the browser;
  closing the viewer reopens the Media browser on the same tab. The extra
  top-bar Search icons on chat/Media were removed (search stays in the overflow
  menu, contact details action and search screen). Image/video Save downloads
  were verified from the Media preview on the Android emulator. Tab changes slide/fade the content (`AnimatedContent`),
  respecting reduce motion. The whole media section is hidden while `mmsEnabled`
  is off.
- Restored the Media browser title string and kept tab labels and per-tab empty
  strings in all 14 locales. Updated `ContactGalleryTest`, previews and
  `scripts/test-669-contact-gallery.sh` (locked photo hidden; Media browser tab
  switching; section hidden with MMS disabled).

Verified in apksim (images via FileProvider content URIs): Images card matches
the GM reference, Media browser opens, locked media excluded, MMS-off hides the
section. Screens: `screenshots/issue669/gm-card-applied.png` and
`gm-media-browser.png`.

## Skeleton shown on every cold relaunch (2026-12-24)

Closing the app from Recents and reopening it showed the skeleton every time,
even though the first import was long done. The conversation flow starts with
a null initial value on each cold start, so `loaded` stayed false until Room's
first query answered.

- `Repository.warmConversationCache()` reads the inbox in `Application.onCreate`,
  before the first Activity composes; both lists seed their flow from that
  snapshot once `firstImportDone` (which stays null — skeleton — during the
  genuine first-time import).
- Tests: `InboxSkeletonTest.aColdRelaunchSeedsTheListFromTheWarmedCache` and
  `scripts/test-relaunch-no-skeleton.sh`. Unit suite green; apksim fresh launch
  verified. The script still needs its pre-tag `emulator-5558` pass.

## Empty-inbox illustration flashed for a moment on every launch (2026-12-22)

After #664 added the empty-list prompt, a launch with saved conversations
flashed the illustration for about half a second before the chat rows arrived.
The conversations flow starts on an empty list while Room prepares its first
emission, and `loaded` treated that placeholder as a real empty inbox.

- `InboxLoadState.loaded` now requires the first conversations emission before
  leaving the skeleton; the flow is collected with a nullable initial value in
  both the redesigned and legacy lists.
- Added `InboxLoad` / `InboxEmpty` debug markers so the regression script can
  prove a launch with chats never draws the empty state.
- Tests: `InboxLoadStateTest` and `scripts/test-empty-state-flash.sh`.

## #676: per-conversation notification vibration patterns (2026-12-22)

A chat's Notification profile already creates a per-chat notification channel,
but Android's channel settings only let the user turn vibration on or off, not
choose a pattern. The issue asks for in-app per-contact vibration patterns,
with presets and an advanced custom pattern.

- `VibrationPattern` stores a validated even list of millisecond durations
  (off/on pairs, up to 20 entries, 0–5000 ms each) as a comma-separated string;
  blank means Android's system default. Built-in presets: Short, Double tap,
  Long pulse, Heartbeat.
- `conversation_notifications` gained a `vibration_pattern` column (schema v36,
  restored from newer backups with old backups tolerated).
- When a chat's Notification profile is on, Contact details shows a **Vibration
  pattern** row with the current choice. Tapping opens a picker with the presets
  and **Custom** with an editable `0, 100, 100, 100` style field and validation.
- The channel is seeded with the pattern via `NotificationChannel.vibrationPattern`
  when created. Because Android does not change a channel's vibration after
  creation, a custom pattern uses a `_vpshort` / `_vpdouble` / `_vplong` /
  `_vpheart` / `_vpc<hash>` channel-id suffix; pattern changes create the new
  channel, carry the old user-owned sound/importance/badge/visibility tuning
  over, then remove the old channel. Default pattern keeps the stable base id.
- Poster, send-failure notice and the channel settings shortcut all resolve the
  suffixed channel id from the stored pattern.
- Added the 9 new contact vibration strings to all 14 locales and the VIBRATE
  permission.

Tests: `VibrationPatternTest`, updated `NotificationChannelWiringTest`, and
`scripts/test-676-vibration-pattern.sh`. Verified in apksim (headless): the row
appears only with Notification profile on, Double tap stores `0,80,100,80` and
moves the channel to `messages_convo_1_vpdouble`, and a custom
`0, 120, 60, 120` stores `0,120,60,120` and creates `messages_convo_1_vpc9eba4b76`.

## #683: mark a conversation unread/read from the long-press sheet (2026-12-22)

The long-press action sheet on a conversation had no way to flip read state,
so a chat read by accident could not be put back in the inbox's unread pile
without configuring a swipe action.

- Both the redesigned and legacy conversation list sheets now show
  **Mark unread** for a read conversation and **Mark read** for an unread
  one, with the matching `MarkEmailUnread` / `MarkEmailRead` icon and the
  existing undo snackbar.
- The swipe action's icon for `MARK_READ_UNREAD` now matches what the swipe
  does: unread rows show Mark-as-read, read rows show Mark-as-unread.
- Added `sheet_mark_read` / `sheet_mark_unread` to `strings_components.xml` in
  all 14 locales.

Tests: `MarkUnreadSheetTest` and `scripts/test-683-mark-unread.sh`.

## #664: chat bubbles stack from the bottom and empty lists say so (2026-12-22)

A #664 suggestion compared two things with Google Messages: a short chat's
messages started at the top of the transcript, and an inbox or Archived folder
with nothing in it was just blank.

- Both chat lists now use `Arrangement.spacedBy(…, Alignment.Bottom)`, so a
  conversation shorter than the viewport sits directly above the composer and
  grows upward, the way Google Messages does. Long chats keep their existing
  scroll-to-bottom follow, search-hit scrolling and zoom anchoring.
- A home list or Archived folder with no rows now shows the shared
  `EmptyFolder` layout with Google Messages' wording: "Once you start a new
  conversation, you’ll see it listed here" / "Archived conversations appear
  here", plus our own single-colour line-art illustration of a person using a
  smartphone with speech bubbles, converted from `Group.svg` (216×298dp,
  tinted with the theme primary). Both the redesigned and legacy screens have
  the branch; the search empty states are unchanged.

Tests: `GmChatParityTest` (bottom arrangement wiring, empty-state branch and
wiring, all 14 locales define both strings) in `testDebugUnitTest`.
`scripts/test-664-gm-parity.sh` seeds a one-message chat, measures the bubble
against the composer from a uiautomator dump, then empties the OTP category and
Archive through a backed-up app database and asserts both prompts before
restoring it. Also verified in apksim (`--instance gm664`, fresh app): the
empty inbox shows the prompt at the centre, a one-message chat's bubble sits at
`y=2032..2095` above the `y=2243` composer, and Archived shows its own prompt.
The illustration was checked in apksim in light, dark, AMOLED and dynamic modes.

## M3 Expressive components: motion scheme, emphasized type, floating selection toolbar (2026-12-16)

Branch `feat/m3-expressive-components` (app worktree `.worktrees/m3-expressive`, based on
`origin/Develop`). The theme was already expressive (`MaterialExpressiveTheme` +
`MotionScheme.expressive()`/`standard()`); this wires the components the music
apps (ViVi, PixelMusic) use onto it:

- The published typography now carries all 15 emphasized roles (one weight step
  up, app font and the accessibility bold step applied), and the start-chat
  label, selected tab and empty-state titles use them.
- Start-chat morph and conversation-row placement animate on
  `MaterialTheme.motionScheme` specs instead of hand-rolled springs (reduce
  motion still snaps via `LocalReduceMotion`).
- Message selection is a `HorizontalFloatingToolbar` docked in the bottom bar
  in place of the composer: Close + count + Copy/Forward/Star/Delete/More, same
  callbacks and overflow menu as the old selection `TopAppBar`. The selected
  bubbles and all selection logic are unchanged.
- Trash/Spam tabs are connected `ToggleButton`s (`ButtonGroupDefaults`
  connected shapes) instead of the hand-rolled `ConnectedTab` surfaces; the
  custom corner-radius helper and its test are deleted.
- Empty starred/search states get a `MaterialShapes.Cookie9Sided` hero tile.
- The location dialog's locating spinner is the morphing `LoadingIndicator`.
- Shape tokens already existed on Develop (`MessagesShapes`), so no shape
  scheme change was needed.

Tests: `ExpressiveComponentsTest` (JUnit; full suite 2186 tests green) and
`scripts/test-m3-expressive.sh` on emulator-5558 — 14 passed, 0 failed: the
script's pre-existing tab-row section (selected semantics on the toggle tabs)
plus the floating-toolbar section (toolbar docked in the lower half at
y=2054/2340, composer swaps out and back). Its Settings entry label is now
resolved as the current "Blocked" string; the old "Spam & Blocked" text was
already stale on Develop. The existing `scripts/test-message-selection.sh`
still passes 19/19 against the floating toolbar. `scripts/test-trash.sh`
fails steps 1/3/4 (swipe sensitivity, Undo not found) identically on the
unmodified Develop APK reinstalled for comparison — pre-existing on this
AVD, not this change.

Landed directly on Messages-scripts `Develop` with this entry, ahead of the
app branch's gitlink bump, so the superproject merge resolves.

## #672 Read, restore and allow-sender for keyword-blocked messages (2026-12-19)

The Spam & blocked → Messages tab listed blocked rows that were not tappable,
and its Undo control was disabled while the keyword that caught the message
was still on the block list.

- Tapping a blocked message opens a read-only preview with the full body and
  timestamp, plus Restore, Close and Allow sender.
- Restore is always enabled and clears the blocked marker even if a keyword
  still matches, so the message returns to its conversation.
- Allow sender adds the sender to a persistent keyword allowlist
  (`keyword_allowed_senders`), skips keyword blocking for that sender in the
  SMS/MMS inbound paths, and restores the current message. Allowed senders are
  listed in the Blocked keywords dialog with a remove control.
- Tests: `KeywordFilterTest.allowedSenderBypassesKeywordBlock` /
  `senderAllowlistMatchesSpellingsAndAlphanumericIds`; JUnit and
  TranslationParityTest green. `scripts/test-spam-blocked-actions.sh` was red
  on the pre-fix APK (4 failed: preview, body, Restore, Allow sender) and is 6/0 on
  the fixed build; the emulator fixture is seeded directly in the app DB.

## #696 Western mojibake in MMS captions (2026-12-24)

An MMS caption's accented characters and emojis arrived garbled (`ç` as
`Ã§`). `Mojibake.repair` required a C1 control or a non-Latin letter as
proof, neither of which a Western Latin-1 misread carries, so it returned
the body unchanged — there was even a test asserting `Ã©` stays `Ã©`.

- A UTF-8 lead byte (`Â`..`ô`) followed by a continuation byte, strictly
  decoded, is now proof on its own: clean Western text never contains
  that pair shape, and clean Western (`Café`, `naïve`) is not valid UTF-8.
- `repair` iterates to a fixed point (max 3 passes), so a body misread
  twice — and any emoji sequence, ZWJ/flag/keycap included, whose bytes
  are misread in either table — comes back clean.
- A body mixing a real emoji with mojibake is repaired per byte-mappable
  run: the unmappable character no longer blocks the runs beside it.
- `MmsSupport.content` also repairs the subject fallback.
- Tests: `MojibakeTest.readsWesternMojibakeAgain` /
  `readsDoubleMojibakeAgain` / `repairsTheRunsBesideARealEmoji` /
  `readsEveryEmojiInUnicodeAgain` — all 3,963 fully-qualified sequences
  from Unicode emoji-test.txt, singly and in one body, through Latin-1,
  cp1252 and double misreads.
- Regression: `scripts/test-mms-western-mojibake.sh` (JUnit verified
  failing pre-fix; emulator run pending — no emulator attached).

## #670 Windows-1252 mojibake in MMS captions (2026-12-19)

A Polish MMS caption arrived as UTF-8 bytes read through Windows-1252: `ł`
became `Å‚`, `ą` `Ä…`, `ć` `Ä‡`. `Mojibake.repair` returned early for any
body with a character above U+00FF, which includes the cp1252 punctuation
replacements (`‚`, `…`, `„`, `‡`, `™`, `€`) that stand where the C1 controls
would sit in a Latin-1 read.

- `Mojibake.repairWindows1252` maps the cp1252 extra characters back to
  their 0x80..0x9F bytes, decodes strict UTF-8, and accepts only bodies with
  at least one cp1252 replacement, no controls, and no non-Latin letters.
  Clean Polish (`ł`, `ż`) is not cp1252-encodable; clean Western punctuation
  is not valid UTF-8.
- New one-shot `cp1252RepairDone` runs the stored-row rewrite once on
  installs that already set the earlier repair flags.
- Tests: `MojibakeTest.readsWindows1252MojibakeAgain` /
  `leavesCleanWindows1252PunctuationAlone`, `MmsSupportTest.readsAMangledPolishCaptionAgain`.
- Regression: `scripts/test-mms-polish.sh` (not runnable on the current
  minimal Android 11 AVD, which has no telephony provider database).

||||||| parent of 0b18233 (test(#664): cover bottom-anchored chats and empty-list prompts)
## #641: the download notice never ended when the transfer never reported (2026-12-08)

Reported on 1.0.34 from F-Droid: "Downloading message" notices kept appearing and
18 of them were stacked in the shade, none dismissable. The diagnostics pasted in
the issue show 18 `[download]requested` lines at attempt 1 and no completion at
all, which is the whole bug: the notice is cancelled by the platform's completion
intent, and the platform does not always deliver one (a dead Content-Location, or
a queue the carrier never advances). The notice was `setOngoing(true)` with no
deadline, so it had no way out that did not depend on a callback.

- The spinner now carries `setTimeoutAfter(TIMEOUT_MS)` (10 minutes) and is no
  longer ongoing, so it expires on its own and the user can swipe it away.
- `MmsDownloader.request()` clears the notice whenever it refuses to start a
  transfer (budget spent, backing off, no location, no destination, an exception
  from the platform), so no spinner stands for a download that is not running.
- A sweep that finds a spent budget which was never reported
  (`MmsDownloadStatus.shouldReportExhausted`) now closes the row through the same
  once-only `giveUp()`, so an unanswered message ends in the "Couldn't download
  message" notice — with its tap-to-retry — instead of spinners that stop on
  their own with nothing said. The row is only reported once the last request is
  older than the notice deadline, because a transfer requested a moment ago may
  still be running.
- `giveUp()` takes the reason as text, so the trace for a no-callback give-up
  says what actually happened.
- Debug probe: `--ei mms_download_notice_ms <ms>` shortens the notice timeout,
  and arming with only `--ei mms_download_retry_ms 0` is now accepted so a script
  can record one attempt per launch without injecting carrier failures.

Tests: `MmsDownloadNoticeTimeoutTest`, `MmsDownloadStatusTest.shouldReportExhausted`
(JUnit green) and `scripts/test-641-mms-notice-expiry.sh`, which seeds an
announced MMS pointed at a black hole, shows the notice with a 6 s timeout, and
asserts it expires without a completion — then relaunches until the attempts run
out and asserts the failure notice appears with no spinner left. Verified
honestly: pre-fix APK reinstalled, the script reports **7 passed, 4 failed** (the
notice is ongoing, survives its timeout, and six launches never report anything);
restored, **11 passed, 0 failed**.

## #613: the failure notice came back after it was dismissed (2026-12-08)

Reported on the give-up build: the "Couldn't download message" notice stopped
the endless spinner, but swiping it away did not end it — a late or repeated
carrier result ran `MmsDownloader.giveUp()` again and re-posted the notice, and
a retry that was already scheduled could do the same. Nothing recorded the
dismissal, unlike the conversation notifications (`NotificationDismissReceiver`).

- `giveUp()` reports only on the first transition; `MmsDownloadBudget.fail()`
  now returns whether it closed the row, so a duplicate completion is logged
  and posts nothing.
- The failure notice carries a delete intent (`ACTION_DISMISS`) that closes the
  row and cancels its scheduled in-process retry (`MmsDownloader.dismissed`).
- A sweep whose provider read failed returns before `prune()`, which used to
  delete every give-up and hand the message three more attempts.
- The budget is written with `commit()`, so a process killed right after a
  give-up cannot come back believing the message was never tried.

Tests: `MmsDownloadDismissTest`, `MmsDownloadBudgetTest.givingUpIsRecordedOnce`
(green 1953/0) and `scripts/test-613-mms-notice-dismiss.sh`, which drives three
injected 504s and then a synthetic late completion. Verified honestly: with the
fix reverted and the APK reinstalled, the script reports **5 passed, 2 failed**
("the swipe is not recorded", "a late completion brought the dismissed notice
back"); restored, **7 passed, 0 failed**.

## #646 SMS segment count in the composer (2026-12-15)

The composer shows "<remaining> · <segments>" above the pill, aligned with
its left edge: it appears at ten or fewer units left in the current segment
and stays past one segment, and it is hidden for group threads and
attachment drafts, where the text leaves as MMS. The counts come from the
encoding — `SmsSegments` mirrors the `SmsManager.divideMessage` split the
send path already uses (GSM 7-bit 160/153, extension characters costing two
septets, otherwise UCS-2 70/67) — but showing the count is scoped to the
provider-and-country it was asked for: the selected SIM must report PLMN
23415 in GB (the reporter's Vodafone UK/Lebara SIM). The same brand in
another country is a different product, so both halves must match.

- JUnit: `SmsSegmentsTest` (boundaries, extension characters, the UCS-2
  push, visibility, the provider-and-country scope, composer wiring) and
  `TranslationParityTest` over the new string `chat_segment_count_desc`,
  added to all 13 locales.
- `scripts/test-sms-segment-count.sh` 10/0 on emulator-5556, using the fake
  dual SIMs: nothing for T-Mobile US (310260/us) at 155/160, then on the
  Vodafone UK SIM (23415/gb) nothing at an empty draft or 100/160, `10 · 1`
  at 150, `5 · 1` with its spoken description at 155 above the pill,
  `148 · 2` at 165, hidden again once cleared. Red on the unscoped build
  (9/1, the US SIM wrongly showed `5 · 1`) and on the inside-pill placement
  (9/1, count bottom below the field top).

## #651 The draft fills the empty emoji slot, actually landed (2026-12-15)

The 2026-11-29 entry below described this fix, its JUnit test and its
script, but only the script commit landed, so #651 was reported against
builds still reserving the 48dp slot. Re-applied with the geometry the
maintainer marked on a screenshot: the slot is composed only when the
attach or emoji button is present, and with both gone a 28dp spacer — the
pill's corner radius — starts the draft just past the round edge.

- JUnit: `MmsDisabledComposerTest.theDraftTakesTheEmptyEmojiSlotWhenBothButtonsAreGone`.
  Full `:app:testDebugUnitTest`: 1989 tests, 2 failures, both pre-existing
  on this branch (the values-de blocked-folder title; its fix `05e91ebe`
  is on Develop and not yet merged here).
- `scripts/test-emoji-setting-with-mms-off.sh` red on the pre-fix build
  (6 passed / 1 failed, left inset 126px) and again at the earlier 12dp
  geometry (32px), green after (7/0, 74px left vs 21px right) on
  emulator-5556. `test-composer-dot.sh` 4/0 and
  `test-composer-swap.sh` 13/0. `test-composer-and-appearance.sh` fails
  2/4 identically with and without this change (record-mode circle on a
  microphone AVD, and the avatar-colours row it looks for no longer
  exists), so it is stale rather than a regression.

## The Call icon moved when the Contact label appeared (2026-12-07)

Reported: on the conversation-details page the Call icon slid left the moment
the "Contact" label appeared under the second action. Each `DetailActionButton`
was content-sized inside a centred row, and the label can be wider than the
48dp icon ("Contact" is 60dp at font scale 1.5), so every label change
re-centred the pair: "Contact" vs "Info" for a saved contact, a late label, or
just another locale.

`DetailActionButton`'s column is now pinned to the icon's 48dp, and the label is
measured unbounded (`wrapContentWidth(..., unbounded = true)`) so it is painted,
centred, around the icon without reporting its width back. The icons no longer
depend on the label.

Tests: `ContactActionRowTest` (fixed column width + unbounded label) in
`testDebugUnitTest`, green 1951/0. `test-contact-action-row-stability.sh` seeds
an unsaved number, sets font scale 1.5, opens details and reads the icon and
clickable-slot bounds from a uiautomator dump (no screenshots): red on the
pre-fix build **2/2** (pair off-centre by 9px, slots 126/165px), green after
**4/0**. The script restores the font scale it changed.

## The contact page promised "Contact" then said "Info" (2026-12-07)

Reported twice from one page opened on a chat's header.

**The action flickered.** A saved contact's button read "Contact" — the *add*
action — until the Contacts lookup answered, then switched to "Info". The slot
is now held disabled while the lookup runs, so the label is the right one from
the first frame.

**An alphanumeric sender got an initial.** The page fed its own title (the
formatted address) to the avatar as a name, so "VK-HDFC-T" took the initial "V"
while the list and the chat header, which use the conversation's name, drew the
silhouette. The avatar now takes the conversation's name, exactly as those two
do.

Tests: `ContactDetailsAvatarTest` (3) pins the spec for the sender id and the
two call sites; `test-contact-details-actions.sh` seeds a saved contact and an
alphanumeric provider SMS, opens both pages, and asserts the label never says
"Contact" for a saved contact and that the alphanumeric page paints no initial.

## Tapping a message blanked the chat (2026-12-07)

Reported: tap a bubble to see its time and SIM, and the whole chat goes blank for
a moment, then comes back — every tap.

The reveal adds a line under the bubble, so that row's height changes. The chat's
follow-the-bottom effect reads "the newest row is not fully on screen" as "the
user scrolled up" and answers with `scrollToItem(Int.MAX_VALUE)`, which is clamped
to the rows laid out so far: the list jumps through unlaid rows and the screen
reads as blank until layout catches up. Nothing was reloading; the list was
teleporting.

Two fixes are on two branches so they can be compared on a phone:

- `fix/reveal-snap` — the reveal records when it happened and
  `ChatScrollFollow.mayFollowBottom` holds the follow back for 700 ms. The line
  still appears under the bubble; the list simply does not chase it.
- `feat/reveal-in-bubble` — the meta is drawn *inside* the bubble as a chip when
  an older message is revealed, so the row never changes height and nothing has
  to be held back. The newest message keeps its line below, as before.

`test-chat-reveal-no-jump.sh` seeds twelve messages, scrolls up, taps one, and
asserts the tapped message did not move and a time appeared. It measures the
jump rather than a frame, so it fails on the old build and passes on either fix.

## Attach tray: two dead-looking tiles, typed pickers, and a location dialog that finds you (2026-12-07)

**Video and Contact looked uncoloured.** The tray cycled `primary`, `tertiary`
and `secondary` by tile index, and `secondary` is the *muted* role — `#BFC6DC` in
dark and AMOLED, `#575E71` in light — so the third and sixth tiles always looked
dead beside the rest. `attachAccent` now alternates only the two chromatic
accents, and every tile logs which one it got (`AttachTrayTint`) so the colour is
assertable as text.

**Each tile now promises what it sends.** The pickers were already launched with
`ImageOnly` / `VideoOnly` / `audio/*`, but nothing checked what came back, and a
provider is free to ignore the hint. `AttachKind.accepts` filters the returned
type and says so in a toast; an unreported type is accepted rather than dropped.

**The location dialog acquires a fix instead of asking for a link.** Opening it
starts a request, shows the coordinates and how accurate they are, and Reload
asks again while keeping the last fix on screen. Send is dead until there is a
fix, and closing cancels the request. `LocationFixRules` holds the threshold
(20 m), the wording and the six-decimal formatting.

The API-29 emulator caught a real bug in that work: `LocationListener`'s other
callbacks are default methods only from API 30, so a Kotlin implementation that
listened without them died with `AbstractMethodError` the moment a provider
changed state. All three are now explicit no-ops.

Tests: `AttachTrayAccentTest` (3), `AttachKindTest` (4), `LocationFixStateTest`
(6), `LocationDialogWiringTest` (5); `AttachTrayMaterialTest` flipped to assert
`secondary` is *not* used, and the audio/video/pending-media tests moved to the
guarded callbacks. `test-location-attach.sh` rewritten for the new dialog (8
checks, injects the fix with `adb emu geo fix`), and `test-attach-tray.sh` asserts
the tints from the trace.

## Bulk delete called an erased batch a Trash move (#610, 2026-12-06)

Reported: selecting several conversations and deleting moved them to Trash even
with Permanent delete on, while deleting them one at a time erased them. The
batch was being erased either way — `vm.deleteConversation` has always followed
the setting — but `trashSelection()` then said "N conversations moved to trash"
and offered an Undo that called `restoreFromTrash` on rows that no longer
existed. Verified on the 1.0.34 release build: three chats selected and deleted,
Trash → Conversations empty, Undo restored nothing, while a single delete asked
"Delete permanently?" first.

`BulkDelete.undoable()` now holds that decision once. The redesigned list shows
"%d conversations deleted" through a new `showNotice` (same single snackbar, no
action button) when the batch was erased, and keeps the Trash wording plus a
working Undo otherwise. The legacy list mirrors it. `convo_deleted_count` is in
all 14 values directories. The stale "bulk delete is always recoverable" comment
is gone.

Tests: `BulkDeleteTest` (the decision) and `BulkDeleteWiringTest` (both lists
still ask it and still name both outcomes) in `testDebugUnitTest`, green
1857/0. `test-610-bulk-delete-permanent.sh` seeds two chats per pass, deletes
them together and reads the bar: red on the pre-fix build **12/2** (bar says
"moved to trash", Undo offered), green after **14/0**. The Trash half of the
script (Undo really restores) was green before and after.

## A group of two lost the address tie to nothing (2026-12-07)

Reopened on #524: "keep being notified about old group conversation when a
person from that group sends a text to me individually… with one contact only".

That last phrase is the bug. A group you start from a 1:1 carries the contact's
address, so two rows answer to the same number, and the tie-break was the
recipient count: a 1:1 has one recipient, a group has more, so the 1:1 won. A
group of **two** — you and that one person — also has one recipient row, so the
count tied and `c.id ASC` decided, which is the older row: the group. The text
was filed into the group and notified on it.

Reproduced on `emulator-5558` before the fix (group=92, private=93):

```
recipients: group=1 private=1
where the message landed: 92
group(92): 1 notification record, private(93): 0
```

- `ROW_FOR_ADDRESS_ORDER` is now one value, shared by the two queries that pick
  a row: single recipient first, then the row with **no group title**, then age.
  The second key is the one that breaks the tie a group of two creates.
- Filing (`getOrCreateConversationBlocking`) and lookup
  (`conversationIdForAddressBlocking`) use it, so the message and the
  notification cannot disagree — the split that made the first report look like
  two bugs.

Tests: `NotificationConversationLookupTest` (5) pins the tie rule and that both
queries share it; `GroupStartsEmptyTest` and `NewChatSkipsGroupTest` anchors
follow the ordering moving into one value.
`test-notification-shared-address.sh` gained the group-of-two scenario: red on
the previous build **9/14**, green after **14/0**.

## Drafts and the SIM indicator are switchable in the new UI (2026-12-07)

Both settings were still read at runtime — the conversation list used
`draftsEnabled`, the chat rows used `showSimIndicator` — but only the legacy
settings could write them. A user who had turned either off in the old tree could
never turn it back on in the redesigned one.

- Both switches live on **Inbox settings**, beside the other list options:
  "Drafts" with its subtitle, "SIM indicator" with its description.
- The Drafts switch was almost decorative: the redesigned list built its
  `RowSettings` without `draftsEnabled`, so it always used the `true` default and
  a draft always won the preview. The list now passes the setting,
  `ConversationPreview.text` takes `draftsShown`, and the row's draft-tinted
  preview and the home-screen widgets follow it — no switch that changes nothing.
- `SettingsSearch.NEW_OPTIONS` lists both under the inbox screen, so searching
  "Drafts" or "SIM indicator" lands where the switch is (before, the two only
  existed in `LEGACY_OPTIONS`, so the new search found nothing).

Tests: `InboxSettingsOptionsTest` (3) pins both switches, that something reads
each setting, and that search routes to the inbox screen;
`ConversationPreviewTest` covers drafts-off falling back to the last message and
a scheduled message still winning. `test-inbox-settings-options.sh` (6 checks)
opens Inbox settings, scrolls to both rows, toggles them and reads the stored
value back through `run-as`: red on the previous build (4/6), green after.

## The folder is called "Blocked", not "Spam & Blocked" (2026-12-07)

The screen holds blocked conversations and keyword-blocked messages, and every
string inside it already said "blocked" ("No blocked messages", "Blocked
conversation deleted", "Keep blocked messages & senders for", and the settings
subtitle "Blocked conversations are kept here"). The title was the only place
promising spam: this app has no spam classification, and even "Block & report
spam" only calls `blockNumber`. Google Messages' folder really has a Spam
section, which is where the borrowed name came from.

- `conversations_spam_blocked` is now "Blocked" in all 14 resource directories,
  and `conversations_spam_blocked_empty` is "No blocked conversations".
- The keys keep their names: renaming them would move 14 files and the parity
  test for a label, and nothing outside the screen reads them.
- "Spam" stays the name of the inbox category a user rule can file a thread into
  (`inbox_category_spam`), which is the app's only real spam concept.

Tests: `BlockedFolderLabelTest` (3) pins the value in every language and that no
translation still says spam; `ExpressiveUpgradeWiringTest`'s screen-title anchor
follows the rename. `test-blocked-folder-label.sh` (6 checks) opens Settings,
taps the row and asserts the folder's title and empty state: red on the previous
build (4/6), green after.

## New conversation: a query with letters no longer searches numbers (2026-12-07)

Reported with a screen recording: typing `t1` in **New conversation** listed Mom,
Nina, Priya, Rewards and Sarah above the contact it was looking for, while the
group picker looked fine.

The cause was in `contactMatchesQuery`: the number half of the match used
`query.filter { it.isDigit() }`, so `t1` was searched as `1` — and nearly every
phone number contains a 1. A query with letters is now a name search only; a
digits-only query still searches numbers.

The result list also took the group picker's shape, which was the other half of
the report: a weighted, padded `LazyColumn` with per-row cards and one shared
`startChatRowShape`, instead of one card that grew with its contents. The
`.animateItem()` reorder the report shows as expected is deliberately kept, and a
test now fails if either list stops animating.

Tests: `ContactMatchQueryTest` (7) covers the mixed-query rule, and
`NewChatSearchUiTest` (3) pins the weighted list, the shared row shape and the
animation. `test-new-chat-search.sh` (8 checks) types `t1` and asserts exactly one
match with no unrelated contacts, then a digits query and a scroll: red on the
pre-fix build (10 matches, 5 of them unrelated), green after.

## A long press on the avatar opens a profile sheet (2026-12-07)

The avatar in the list's top bar was the device profile photo or a silhouette,
with nothing in the app to change either; a tap opened Settings and that was all
it could do. Long-pressing it now opens a modal bottom sheet with a 112 dp
preview and the one action that matters.

- Sheet, not dialog: M3 asks for a sheet when the content is about what is on
  screen rather than a short blocking decision, and this screen already uses
  `ModalBottomSheet` for the conversation actions. Shape 28 dp top corners on
  `surfaceContainerLow`, drag handle, full-width `Button` for "Add photo", a
  `TextButton` for "Remove photo".
- The pick goes through the system photo picker (`PickVisualMedia.ImageOnly`), so
  no storage permission is involved.
- `OwnerAvatarStore` copies the picked bytes into `files/owner/avatar` and keeps
  the path, because a picker URI is a one-shot grant: storing it made the avatar
  fall back to the silhouette after the process died. It also refuses a stored
  path outside that folder, and bumps a Compose revision so the top bar repaints
  on a pick.
- Precedence lives in `OwnerAvatarStore.resolve`: picked photo, else device
  profile photo, else silhouette — read by `OwnerAvatar`, so the sheet preview
  and the top bar cannot disagree.
- "Remove photo" is offered only when the app owns a photo: erasing a device
  profile photo is not this app's to do.
- Strings in all 13 locales; a `--es owner_avatar_probe <uri>` /
  `--ez owner_avatar_clear true` debug probe, because the system picker cannot
  be driven from a script.

Tests: `OwnerAvatarStoreTest` (11) and `OwnerAvatarWiringTest` (5) in
`testDebugUnitTest`; `@PreviewLightDark` for both sheet states and for the sheet
surface (`OwnerAvatarPreviews`). `test-owner-avatar.sh` (11 checks) long-presses
the avatar, asserts the sheet and which actions it offers, stores a probe image
and reads the file back through `run-as`: red on the pre-feature build **4/7**,
green after **11/0**.

## The download notice is a notification category the user owns (2026-12-06)

Second half of #613: the spinner had no switch of its own. Android's per-app
notification settings (Settings -> Notifications -> Manage notification
channels) now lists two categories beside Direct messages / Group messages /
Unknown senders:

```
Message downloads   (low)       the "still fetching" spinner
Download failures   (default)   the one that replaces it when the app gives up
```

- Both ids are the ones earlier builds already created (`mms_download`,
  `mms_download_failed`), so an install that quieted one keeps that choice
  instead of getting it back at full importance under a second entry.
- `NotificationHelper.ensureDownloadChannels` creates them with the message
  categories at launch, not on the first notice: a download that has not happened
  yet is exactly when the switch could not be found.
- Names and descriptions come from resources (`notification_channel_mms_
  download_*`, all 13 locales) instead of the hardcoded English they carried, so
  the entry reads like the other categories.
- The notice takes its channel ids from `NotificationChannels`, one owner for the
  poster, the settings list and Diagnostics.

Tests: `NotificationChannelWiringTest` pins the ids, the launch creation and the
shared mapping (17 tests); `TranslationParityTest` covers the four new keys.
`test-mms-download-channel.sh` (9 checks) asserts both channels exist after a
cold start with nothing pending, are titled for the user, and that the spinner
and the failure notice post on different categories. Fresh install of the old
build: 0 download channels at launch (red); new build: both, named.

## The MMS report says what happened, in words (2026-12-06)

#613's author read `result code 4, http status 504` and had to guess what it
meant. The codes stay — a maintainer greps for them — but every line now also
says what they mean, how far the attempt budget has gone, and what the person
reading it can do:

```
MMS content://mms/63: the transfer ended with result code 4 and HTTP 504
  — a temporary problem, worth trying again
MMS content://mms/63 failed (code 4), retrying in 30 second(s):
  the carrier's server timed out (HTTP 504). Attempt 1 of 3.
MMS content://mms/63 will not be fetched again after 3 attempt(s):
  the carrier's server timed out (HTTP 504), result code 4.
  Tap the "Couldn't download message" notification to try again.
```

- `MmsRetry.describeFailure` / `describeOutcome` / `describeDelay` hold the
  words: "the carrier's server timed out (HTTP 504)", "the phone had no mobile
  data", "the carrier has MMS turned off for this line", "30 second(s)".
- `MmsDownloadBudget` now remembers the last result code and HTTP status per
  row, so a report can name the failure instead of the attempt count alone.
- `MmsDownloadStatus.describe` turns that state into one sentence per announced
  message; `MmsDownloader.describePending` feeds it to Diagnostics.
- Diagnostics gains a **--- MMS downloads ---** block before the raw activity
  trace: either "Nothing is waiting to be downloaded." or one sentence per
  message — still being fetched, or stopped and why, with the last attempt dated
  ("12 minute(s) ago"). No address appears, because the report is public.

Tests: `MmsDownloadStatusTest` (7) pins the sentences, the coarse dates and the
"names nobody" property; `MmsRetryTest` covers the words and the delay;
`MmsDownloadBudgetTest` covers the remembered failure; `DiagnosticsReportTest`
covers the new block and the empty case. `test-mms-download-giveup.sh` now also
asserts the give-up line names the reason and the next step, and a retrying line
names the reason and which attempt it was (15 checks, green twice).
`test-mms-diagnostics.sh` asserts the block is in the real sheet.

## Reports stopped naming recipients and message URLs (2026-12-06)

Follow-up audit to the bubble fingerprint: two more lines carried data the
Diagnostics sheet — pasted into public issues — must not publish.

```
[send]pdu size=1185 from=insert-address-token to=+15557778597/TYPE=PLMN ...
[download]requested row=36 attempt=1 location=http://mmsc.local/privacy1796569597
```

`to` is the recipients' own numbers. The Content-Location path names the
message on the carrier's server — the string the #613 reporter had to redact by
hand.

`MmsReportText` (new, `spi/`) masks both for every reader: the logcat mirror,
the recorder behind Diagnostics and the app's own download line.
`SendPduFacts.fields()` masks `from`, `to` and part `cl` URLs. A number keeps
its `+`, its `/TYPE=` suffix and its last four digits (two for a short code), so
a wrongly addressed submission is still visible; a fetch URL keeps scheme, host
and port and loses path and query, so a wrong MMSC is still visible. `cid:` and
relative part identifiers are untouched — they are PDU-internal, and the
submission trace is unreadable without them. `insert-address-token` stays as it
is; it is a marker, not a person.

Tests: `MmsReportTextTest` (10) pins both masks and their edges; the send,
recorder and facade tests moved to the masked expectations.
`test-mms-report-privacy.sh` (11 checks) sends a real MMS to a known number and
drives a real download request: red on the unmasked build (`to=+15557778597`,
`location=http://mmsc.local/privacy...`, 5 FAIL), green after.
`test-mms-download-giveup.sh` counted requests by the Content-Location, which no
longer appears in the log; it counts by row id against a baseline now.
`test-mms-download.sh` anchors moved to the masked URL and match the WAP-push
request by row.

Still in a bug report by nature, not by this app: `dumpsys notification` holds
live notification text, and `dumpsys shortcut` holds `shortLabel` (the chat's
caption) and the bubble intent's `open_conversation_address`. Neither is in the
Diagnostics text.

## A sender's number reached the bubble fingerprint in Diagnostics (2026-12-06)

Reported from a report dump: `Bubble icons: conversation_117
+94723889854|AVATAR|471ef3e7`. The shortcut signature was the display name,
the picture marker and the icon hash joined with `|` — and a chat with no saved
contact is *named* by the sender's number, so the number was printed into the
report users paste into public issues.

- `NotificationBubble.shortcutSignature` is now `AVATAR:<16 hex>`: the picture
  marker stays readable (a report should still say whether a bubble drew a
  photo or a monogram), the name is a SHA-256 digest. Equality is all the
  republish check needs, so nothing reads the name back out.
- `publishedShortcutIcons` fingerprints the *stored* value too, so an install
  upgraded from a build that wrote the name in the clear does not print it
  before each chat is next posted.
- The `MmsStageProbe` debug line logged the recipient number; it now says
  `to=set`.

Tests: `BubbleContactRefreshTest` (5) pins the format, the digest stability and
the "no name, no number" property, and that a legacy stored signature is
fingerprinted rather than printed. `test-bubble-shortcut-privacy.sh` (6 checks)
sends an SMS from a fresh number, waits for the shortcut, and reads what the
platform actually holds: red on the old signature (`+15557777258|AVATAR|8e2c36a4`,
4 FAIL), green after (6/0). `test-441-bubble-photo-back.sh` anchors moved from
`|AVATAR|`/`|PHOTO|` to `AVATAR:`/`PHOTO:`; its photo assertions pass, its five
remaining failures are API-29 ones the script does not target (it is written for
Android 16 bubbles).

## #613 an MMS the carrier cannot serve is given up on (2026-12-06)

v1.0.34 showed the reporter a "Downloading message" notice that kept coming
back. The notice was new (#477); the loop was older. The automatic attempt
count lived in a map in `MmsDownloader`, and `requestPending` cleared every row
that had reached `MAX_AUTO_ATTEMPTS`, so every launch, WAP push and background
re-check handed the same message three more attempts — three more notices —
while `MmsRetry.shouldRetryNow` kept retrying past the budget on the 15-minute
cooldown for as long as the process lived. Nothing was terminal: the row stayed
`m_type=130`, nothing ever said the message would not arrive, and the app
decided on the user's behalf that it should keep asking.

- `MmsDownloadBudget` (new, `data/`): the attempt count and a `failed` flag per
  announced row, JSON in SharedPreferences, pruned to the rows the provider
  still announces and capped at 32 entries. It outlives the process, which is
  the whole point — a budget that forgets itself is a cooldown.
- `MmsRetry.shouldRetryNow` no longer retries past the budget. `WAIT_FOR_DATA`
  stays outside it, because nothing was attempted.
- `MmsDownloader`: the sweep skips a given-up row; a terminal outcome or a
  spent budget ends the loop, logs `will not be fetched again after N
  attempt(s)`, and posts the failure notice. `retryFailed` clears the budget and
  is the only thing that does.
- `MmsDownloadNotice.fail`: one quiet, non-ongoing notice on its own
  `mms_download_failed` channel — "Couldn't download message / Your carrier
  reported an error. Tap to try again" — whose tap broadcasts
  `MMS_DOWNLOAD_RETRY` to `MmsDownloadReceiver`. Strings in all 13 locales.
- `MmsDownloadProbe`, armed only by `--ez mms_download_probe true --ei
  mms_download_probe_row <pdu id> --ei mms_download_fail_next 3
  --ei mms_download_result 4 --ei mms_download_http 504
  --ei mms_download_retry_ms 0` in a debug build: reports the result a failing
  carrier would for one seeded row, because an emulator has no MMSC to produce
  a 504 from.

Tests: `MmsDownloadBudgetTest` (13), `MmsDownloadGiveUpTest` (4, wiring) and
`MmsRetryTest` updated. `test-mms-download-giveup.sh` (11 checks) seeds an
`m_type=130` row, drives three 504s, then asserts exactly three requests, the
give-up line, the failure notice replacing the spinner, no fourth request after
a relaunch, and the tap re-arming exactly one. With the old "fresh budget on
every sweep" put back, the run fails on the relaunch and on the notice.

`test-mms-download-notice.sh` fails on `Pixel_AOSP10_AOSP29` independently of
this change: `downloadMultimediaMessage` throws there (`MMS download request
failed for content://mms/N: null`), so no notice is ever posted. Verified
against a build from before the fix.

## A chat's toolbar showed a placeholder before the conversation (2026-12-05)

Reported: opening a group showed a blue silhouette and no title for a moment,
then swapped to the group's avatar and name. `ChatScreen` collected
`conversationById` with `initial = null`, and that flow answers on the IO
dispatcher, so the first frames drew `ConversationAvatar("?", "?")` — a
silhouette — and an empty title.

`Repository.conversations()` now keeps the rows it read (`cachedConversation`),
and `ChatScreen` seeds its state from that copy
(`mutableStateOf(vm.cachedConversation(conversationId))`) before collecting the
flow. Opening from the list — the reported path — paints the real toolbar on the
first frame; the flow still keeps it current. A cold open that never composed
the list (a notification) can still show the placeholder for a frame.

Tests: `ChatHeaderSeedTest` and `test-chat-header-seed.sh` (seeds a group, opens
it from the list and reads `ChatHeader: conversation=… seeded=…`). Red with the
null seed **1/1** (`seeded=false`), green after **2/0**.
`test-group-avatar-photo.sh` 3/0, `test-contact-details-group.sh` 4/0,
`test-contact-photo-duplicate.sh` 5/0, `test-image-cache.sh` 9/0,
`testDebugUnitTest` green.

## A group's icon showed member initials, not their photos (2026-12-05)

Reported: Carlos Diaz was saved with a picture, but the group's icon (and the
details header) showed the letter "C" for him. `ConversationAvatar` keyed each
slot of the composite on the generated title plus the initial ("Alex, Carlos
DiazC"), which is not a phone number, so `PersonAvatar`'s contact lookup always
missed and fell back to the letter.

`Conversation` now carries `members` — the group's `conversation_recipients`, in
the order `ensureGroupTitle` joins their names — read by the conversation
queries as one `group_concat` subquery. Each avatar slot draws through the
member's address, so it gets that member's photo and colour; the name-based key
remains the fallback when no member list is supplied. The list, chat header and
details header all pass it, and the one Contacts pass warms member addresses
too. A picture the user chose for the group now replaces the composite for any
group size (it used to be ignored once the group had two members).

Tests: `GroupAvatarPhotoTest` (slot mapping, fallback keys, plumbing) and
`test-group-avatar-photo.sh` — seeds a two-member group whose first member has a
photo and no 1:1 thread, so only the group icon can request that picture. Red
before **2/1** (no thumbnail fetched), green after **3/0**.
`test-contact-details-group.sh` 4/0, `test-contact-photo-duplicate.sh` 5/0,
`test-image-cache.sh` 9/0, `testDebugUnitTest` green.

## A group's details opened as one member's 1:1 page first (2026-12-05)

Reported from the group chat: tapping the title showed Alex's contact page
(avatar, number, Call/Contact, Block number) and then swapped to the group page.
`ContactDetailsScreen` seeded `recipients` with `listOf(address)` — the
conversation's primary recipient — so the first composition decided
`isGroup=false`; the real list arrived from `conversation_recipients` a moment
later and recomposed the page.

The recipient list now starts `null` and the body is gated on it: while it is
unknown the screen renders only the real app bar (so Back works) instead of
guessing. The loaded list keeps the page stable when a membership edit bumps
`membershipRevision`.

Tests: `ContactDetailsWiringTest.aGroupWaitsForItsMembersBeforeChoosingTheGroupLayout`
and `test-contact-details-group.sh` — it seeds two saved members and a group
conversation, opens the chat, taps the header and reads the shape the screen
reports (`ContactDetails: conversation=… recipients=… group=…`). A group must
never log `group=false`: red on the old seeding **3/1** (`recipients=1
group=false`), green after the fix **4/0**. `test-contact-photo-duplicate.sh`
5/0 and `test-image-cache.sh` 9/0 still pass.

## Contact photos came up as initials on a real phone (2026-12-05)

Reported as "contact photos are not loading". The list fills
`ContactPhotoStore` in one Contacts pass (`Repository.refreshContactPhotos`),
and that pass resolved each address through `ContactLookup.avatarFor` ->
`match()`, which returns null unless exactly one contact owns the number. A real
phone book keeps the same person twice (a synced copy, a merged raw contact), so
those numbers resolved to nothing and the batch stored "no photo" (`||now`).
`PersonAvatar` treats any stored value as a hit, so it never reached its
permissive `phone_lookup` fallback and stayed an initial even though one of the
copies had a picture. The demo AVD has no duplicate numbers, which is why it
looked fine there. On the reported phone, 55 of 117 saved-contact conversation
addresses were owned by more than one contact id, 32 of them with a photo on one
id.

`ContactLookup.photoFor` is now the one resolver. It takes every index entry for
the number (tail + the same compatibility test `match()` uses, without the
single-owner requirement) and accepts a picture from any copy, so the duplicate
case costs no extra provider query. The provider's `phone_lookup` is consulted
only for a tail that belongs to a number that comparison could not read — a
foreign trunk prefix or an odd format — so an unsaved address never puts a
provider query on every row of a long list. `PersonAvatar` and the batch both
call it, so the two cannot disagree.

Two related fixes: `ContactLookup.index()` no longer caches a read that threw
(a `SecurityException` before READ_CONTACTS was granted pinned an empty index
for the whole process), and the READ_CONTACTS grant drops the cached index and
the stored negatives before reloading the roster, so a first-run user does not
need a restart to see photos.

Tests: `ContactPhotoResolveTest` (the photo row wins over a photo-less
duplicate, a number with no photo stays unresolved, the failed read is not
cached), updated anchors in `ContactPhotoBatchTest`, `ContactAvatarLoadingTest`
and `ContactRefreshWiringTest`; `testDebugUnitTest` green.
`test-contact-photo-duplicate.sh` seeds one number on two contacts (a photo on
one) and asserts the batch's store entry keeps the URI and the chat header
fetches the thumbnail: red on the old build **3/1** (store `||…`), green after
the fix **5/0**. `test-image-cache.sh` still 9/0.

## Reply nudges removed (2026-12-04)

Reply nudges are gone. The feature was not requested by any user (#484 was
filed by the maintainer), its Google Messages counterpart had already been
removed, and it produced reminders for months-old threads in #604. Deleted:
`ReplyNudge`, `ReplyNudgePolicy`, `ReplyNudgeScheduler`, the notification
channel, the settings rows and their strings in all 14 locales, and
`test-reply-nudge.sh`.

An upgrade path is kept: the app cancels the old `messages-reply-nudge` and
`messages-reply-nudge-check` work, drops any `nudge`-tagged card, and deletes
the `messages_nudge` channel, so an install that had the switch on does not
keep a worker whose class no longer exists.

Tests: `ReplyNudgeRemovalTest` (sources, settings, upgrade cleanup).
`test-reply-nudge-removed.sh` seeds the old preference and a two-day-old read
thread, then asserts no card, no channel and a running app.

## Attach tray back to 3x2 with Video (2026-12-04)

The tray is the approved 3x2 again — Camera, Gallery, Video, Audio, Location
and Contact fill six slots — with the earlier tile styling: a page-coloured
panel, `surfaceContainerHighest` cards, one accent per tile cycled from
`primary`/`tertiary`/`secondary`, and the icon and corner sized as fractions of
the tile. The flat `inputPill` cards are gone.

The composer now holds the tray's slot until the IME actually reaches it.
Clearing `keyboardSwap` on any positive inset dropped it to a partial height
while the keyboard returned, which `test-attach-tray.sh` caught as a composer
below the tray slot.

`test-attach-tray.sh`: 28 checks on `emulator-5558`, including the Video tile
and the missing-camera path (it disables `com.android.camera2` for that step and
re-enables it in the trap).

## #604 restore state, the nudge ceiling, and a badge that is not an app bug (2026-12-03)

The report bundles four things; three were real.

- **A nudge for a three-month-old thread.** `ReplyNudgePolicy` had a lower age
  bound and no ceiling, so every read-but-unanswered conversation ever came due
  on the first run with the switch on. The ceiling is now a week
  (`MAX_AGE_HOURS`), and `replyNudgeRowsBlocking` prefilters on the same
  constant instead of loading the whole history to reach it.
- **A restore marked everything unread.** The merge added one unread per
  inserted message on top of the conversation's restored `unread_count`: an
  80-message thread came back as 80 unread. Read state is one number per
  conversation, so `RestoreUnread.toAdd()` adds nothing to a conversation the
  backup inserted whole, and at most the backup's unread count (and at most the
  messages actually inserted) to one it merged into.
- **Blocked senders came back in the Inbox.** The merge never read
  `conversations.blocked`, so a restored blocked chat landed with the default
  0 while its blocklist row was copied — the two disagreed. `blocked` and
  `blocked_at` are carried now, through an adaptive
  `LegacyBackupSchema.conversationsQuery` (blocking postdates soft delete, so an
  older file can have `deleted_at` and no `blocked`), and a blocked conversation
  the merge creates also lands on the blocklist. The in-process block cache is
  cleared after both import modes.
- **The badge resetting on "Clear all" is platform behaviour.** The icon number
  is the sum of `setNumber()` across live notifications, which is what Android
  launchers read; clearing the shade drops it while in-app unread stays.
  Google Messages behaves the same. A badge that survives would need a
  persistent summary notification — new UI, not a fix.
- **The old/new Settings mix is the "Redesigned interface" switch.** With it
  off, `settings`/`advanced`/`accessibility` come from `ui/legacy` while
  `inbox`/`about`/`scheduled`/`trash`/`spam` are always the new screens. Not
  changed.
- **Restore still empties the Trash.** Merge skips trashed messages and replace
  lifts them (`#405`, deliberate). Left alone: the reporter expects the
  opposite of the earlier request, so it needs a decision rather than a patch.
- Tests: `RestoreUnreadTest` (the arithmetic and the merge's anchors),
  `LegacyBackupSchemaTest` (the conversation SELECT's literal fallbacks and
  index stability) and `ReplyNudgePolicyTest` (the ceiling, and the query using
  the same constant). Scripts: `test-restore-state.sh` (12 checks; before, 3
  fail — `unread_count=7` for 5 messages with 2 unread, `blocked=0`, and 2
  unread on the blocked thread), and `test-reply-nudge.sh` is now 14 checks with
  the three-month-old thread (fails before), a settle window for the negative
  checks, and its own address for the switch-off step — the reply sent earlier
  comes back from the Sent box on the next launch and marked a re-seeded thread
  answered.
- **Stale script:** `test-backup-restore.sh` still expects the picker straight
  after "Import messages". That row now opens a backup-source chooser first
  (Messages / SMS Import-Export / QUIK, then Continue), so the script cannot
  see its file; `test-restore-state.sh` walks the current flow.

## Google Messages New conversation / New group UI (2026-12-02)

The new-chat screen now follows Google Messages instead of listing every
contact on entry:

- **New conversation**: a white rounded "To:" field with the hint
  "Type name, phone number, or email", and a full-width light-blue
  **Create group** pill under it (40dp tall, 12dp inset, both matching the live
  app's 392..496px band). The contact list only appears when something
  is typed; a typed number offers "Send to" as the first row. Tapping a person
  starts a 1:1.
- **New group conversation**: the same To field in plural form ("Type names,
  phone numbers, or emails"), with every contact in its own rounded card (6dp
  gaps) and a "Mobile +number" subtitle, matching the live Google Messages
  list. Picking someone clears the field for the next name and adds a round
  chip (avatar + name) inside the To field; with two chips the hint becomes
  "Anyone else?", the title becomes "New group MMS", and a blue **Next →** pill
  appears at the bottom-right. It creates the thread and opens it — no
  Chat/Group toggle, no long-press.
  While typing, the matched word start is painted in the accent colour, and a
  typed number offers "Send to 555-1239" with the typed digits underneath.
- **Video attachments**: the attach tray has a Video tile; the picker is limited
  to clips, a picked clip stages as a play tile, and Send stores one MMS part
  with `media_type=video` (`test-video-attach.sh`).
- **Attach tray** is now a uniform 3x2 grid of rounded tiles — Camera the same
  size as the rest, with 8dp gaps on both axes and no orphan tile. The tiles
  grow to fill the keyboard's slot (capped at 1.35x their width so a tablet
  keyboard is not a wall of cards), and the panel fills whatever remains.
- **Attach tray Material roles**: the panel uses the composer pill's `inputPill`
  role (both #28292C in dark), cards sit one step above it in
  `surfaceContainerHighest`, icons and labels are `onSurfaceVariant`, with a
  16dp corner and 24dp icons — no colour literals.
- **Colour contract**: the three group-creation screens use only scheme roles
  (no `Color(0x…)` inline), and every measured surface keeps its content role:
  To field / pill / row / picked band / name field read on `onSurface`, Create
  group is `startChatAction` on `onStartChatAction`, Next and Done are
  `primary` on `onPrimary`. Lowest pair is 6.39:1 in every scheme
  (`StartChatColorRolesTest`).
- **Ten-person groups** are exercised by `test-new-group-ten.sh`: ten picks in
  the To field (chips wrap), Next, naming, Done, and a thread whose
  `conversation_recipients` holds all ten and whose generated title names them.
- **Dynamic colour** is Android 12+ only: the theme dialog adds the option only
  when `SDK_INT >= 31`, so the API 29 AVDs (emulator-5556/5557) never show it.
- **Back from naming** returns to the picker with the picks still in the To
  field; the thread is only created by Done, so backing out leaves nothing
  behind (verified: zero conversations created before Done).
- **Group avatars** show every member up to four: two stacked circles, a
  three-circle triangle (26dp circles, top centred) and a 2x2 grid from four.
- **Add group name**: Next no longer opens the chat directly. It shows Google
  Messages' naming step — overlapping member avatars, "Group name (optional)",
  "Only you can see this group name" and a Done pill. The field has Google
  Messages' clear control and its counter, which stays blank until something is
  typed and then reads "7/100"; the name is capped at 100 characters. Done saves the name (or keeps the
  generated one) and opens the chat; Back does the same so a created thread is
  never stranded.
- **Search scope**: the pencil only searches names and numbers now — the hint no
  longer promises email, because the roster is built from Phone rows and this
  app has no email column to match against.
- **Search states**: New conversation hides Create group while typing, its
  results are rows separated by a 2dp gap of the page colour with "Mobile
  +number" subtitles, the matched word start is painted in the accent colour
  ("T" finds "Prize Team"/"T1", not "Dr. Patel Clinic"), and a typed number
  reads "Send to 555-1239" with the typed digits underneath. New group hides its list until something is typed and shows the
  list only for the query; one chip already says "Anyone else?". Short codes
  paint as "Mobile 198", not Google's stored "1 98". Rows sit 2dp apart as one
  grouped card: only the first row's top corners and the last row's bottom
  corners carry the 14dp radius (2dp on the inner edges), a picked row fills
  with Google Messages' #CBDBF2 band and a 20dp check, and rows read 72dp
  tall.
- **Caret**: the hint is drawn behind the input instead of replacing it, so
  the To cursor blinks over the placeholder; in dark the To field keeps a
  hairline outline (outlineVariant) so it reads as a field at all.
- **Recipient pill**: the chip around a picked contact is a 28dp pill with 4dp
  padding and an 8dp gap, so the 20dp avatar sits inside the cap instead of
  overhanging it; its fill is #F0F4F9 in light and #28292C in dark, where the
  page-coloured chip used to disappear into the field.
- **Group backup import**: an sms-ie (or QUIK/JSON) import now rebuilds group
  threads. An MMS record's sender plus every shipping address (minus this
  device's own numbers) is the group; all messages on one exported thread land
  in ONE conversation with `conversation_recipients` rows, the generated title,
  and each bubble's sender in `messages.address`. QUIK is SMS-only and QUIK's
  own screen says as much.
- **Group avatars**: the list and chat bar stack the first two members'
  initials for a generated group (Google Messages' T/T pair), a user-named
  group shows one initial, contacts show theirs, and a bare number keeps the
  silhouette.
- **Dark theme** matches the live app too: the To field sits on the page
  colour (#1E1F20), result rows and picker cards are a step darker (#131314),
  the group-name field a step lighter (#333537), the picked band #343A43, and
  Create group keeps #004A77 with #C2E7FF.
- **Chip removal** is Google Messages' backspace gesture: the chips are labels,
  and Delete in the empty To field drops the last one (tapping a chip does
  nothing, as in the live app).
- **Avatars** on both start-chat screens show the contact's initial (P, T, A),
  as Google Messages does, while a raw number keeps the silhouette.
- `Repository.createGroup(addresses)` builds the thread from scratch (the first
  address is primary, everyone a recipient) and leaves any existing 1:1 with
  that person alone. `AppViewModel.createGroup` opens the new thread.
- The contacts permission callback now calls `reloadContacts()`, so a picker
  opened after granting READ_CONTACTS is not empty until the next Contacts
  change.

Tests: `NewGroupFlowWiringTest` (Create group action, the two-person gate, the
route, the repository) and `NewGroupFlowWiringTest`/`NewChatScreenFocusTest`
anchors updated for the BasicTextField. `scripts/test-new-group.sh` drives
Start chat → Create group → type Alex → type Mom → Next → Done and asserts the chat
opens with both names and two recipients; **8 passed / 0 failed** on
`emulator-5556`. Full `:app:testDebugUnitTest` green.

## Categories & rules footer gap (2026-12-02)

The footer under the rule sections sat on a 12dp spacer that was only meant to
separate sections. After the last section it stacked with `SettingsFooter`'s
own 6dp gap, leaving a wide band above the note. The spacer is now drawn
between sections only.

- `InboxRulesFooterGapTest` pins the conditional spacer and the footer.
- `test-inbox-categories-control.sh` measures the gap between the last section's
  text and the footer node and fails above 63px (~24dp); on `emulator-5556` it
  is 55px after the fix (87px before).

## vCard card: short labels and the selected ink (2026-12-02)

Two follow-ups on the contact card bubble and dialog:

- The card's actions are now **Save** and **Add** in every locale, instead of
  "Save contact" and "Add to contacts", so the three actions fit one row
  without wrapping.
- A selected card painted `selectedBubble` behind text that kept
  `onPrimaryContainer`, which put dark navy ink on the selection blue. The name
  and number now switch to `onSelectedBubble` with the background, matching a
  selected text bubble. `ContactCardColourTest` pins both lines and the
  unselected pair; `test-contact-card.sh` stays 10/0.

## Image loads: contact thumbnails and an MMS part cache (2026-12-02)

Reported: avatars and MMS pictures take a visible moment to load, unlike other
apps. The app had no `SingletonImageLoader.Factory`: Coil's default loader
cached only network responses on disk, and both image sources here are
provider-backed `content://` URIs. Coil's `ContentUriFetcher` does not write to
the disk cache, so every cold start and every memory-cache eviction re-read and
re-decoded:

- a contact's **full-size** `photo_uri` (`contacts/<id>/photo`) for a 40dp
  avatar, re-encoded by the Contacts provider on each open;
- `content://mms/part/<id>`, re-read from the system MMS provider each time.

New `data/MessageImageFetcher.kt`, registered from
`MessagesApplication.newImageLoader`:

- **contact photos** are fetched with
  `ContactsContract.Contacts.openContactPhotoInputStream(..., preferHighRes = false)`
  (the provider's thumbnail stream), falling back to the photo stream if a
  provider only serves the full one;
- **MMS parts** are copied once into `cache/image_source/mms_part_<id>` (temp
  file + rename, pruned to 64 MB oldest-first) and served from disk afterwards;
- the loader now has explicit 25% memory and 2% disk caches as well.

The follow-up report ("still a slight delay on the main screen") was the
**lookup**, not the fetch: every cold start re-ran a Contacts `phone_lookup`
per visible row, and only then did Coil start. `ContactPhotoStore` now persists
`uri|photoId|at` per address for six hours and `PersonAvatar` seeds its state
from it, so the image request starts on the first frame. Contact thumbnails are
also copied to `cache/image_source/contact_<id>_<photoId>`, so a restart reads
the avatar from disk instead of the provider. Contacts changes clear both
(`invalidateContactNames` -> `ContactPhotoStore.invalidate`) and bump a
Compose-observed revision, so avatars already on screen repaint within the
observer's 500 ms debounce rather than waiting for a scroll or restart. The
photo id and revision are both in the Coil key, so an edited picture is never
served from the old entry. A change made while the app was closed raises no
observer event, so `refreshContactNames` (first resume, then after five minutes
away) expires the stored URIs and re-resolves; the thumbnail files are keyed by
photo id alone, so an unchanged picture still comes from disk without a
placeholder flash. The six-hour TTL is only the fallback for a process that
never resumes.

The list no longer resolves per row at all: `ConversationsScreen` asks the
repository to fill the store for every conversation address in one pass, using
`ContactLookup.avatarFor` against the cached phone index, and
`ContactPhotoStore.putAll` bumps the revision once. `ContactPhotoBatchTest`
pins the wiring, and `test-image-cache.sh` asserts the `ContactPhotos:
batch=N` line before it opens New Chat.

The MMS fetcher claims only `image/*` parts, so a video or audio part is never
copied into the image cache. Video stills stay on `MediaMetadataRetriever`
(one decode per bubble composition, no disk copy) and audio stays on
`MediaPlayer`, whose waveform is already memory-cached in `VoiceWaveform`.

Every path logs `ImageFetch` (`kind=mms part=… cached=… ms=…`,
`kind=contact source=thumbnail|photo ms=…`), so the regression needs no
screenshot.

Measurements on `emulator-5556`: contact thumbnails 6–31 ms; MMS part first
open 35 ms (`cached=false`), second cold open 0 ms (`cached=true`).

Tests:
- `MessageImageFetcherTest` pins the two URI patterns (and the ones that must
  fall through to Coil), the per-part cache file and the oldest-first prune.
  Full `:app:testDebugUnitTest` green.
- `scripts/test-image-cache.sh` seeds a real `part` row in the telephony
  provider plus a picture message, then asserts: first open `cached=false` with
  the bytes in the app cache, second cold open `cached=true`, contact
  thumbnails fetched on the first New Chat open, the photo-URI store written,
  and a restart served from the avatar disk cache. Red-green: pre-fix
  **2 passed / 4 failed**, post-fix **8 passed / 0 failed**.
- `ContactPhotoStoreTest` pins the encoded value (URI, photo id, negative
  entry); `MessageImageFetcherTest` pins the per-contact cache file name.

## Compose Material 3 1.5.0 / Compose 1.13 upgrade (2026-12-02)

The blog post (`m3.material.io/blog/compose-material-3-is-stable`) announces
Material 3 1.5.0 stable with the Expressive APIs and Compose 1.13. The app was
on material3 1.3.2 / Compose 1.9.0 (BOM 2025.06.01), so the stable APIs are now
in use:

- **Versions:** Compose BOM `2026.11.01` (material3 1.5.0, Compose UI/runtime
  1.13.0); `compileSdk = 37`, `compileSdkMinor = 2` in `app` and `mms`. The new
  AARs carry `minCompileSdk=37` / `minCompileMinorSdk=1`, and AGP 9.5.3 already
  meets their `minAndroidGradlePluginVersion=9.1.0`. Kotlin stays 2.2.20 — that
  is the stdlib the new Compose is built against.
- **Expressive theme:** `Theme.kt` now uses `MaterialExpressiveTheme` with
  `MotionScheme.expressive()`; with Reduce motion on it switches to
  `MotionScheme.standard()`. The choice is logged as
  `ThemeMotion: scheme=expressive|standard`.
- **Wavy progress:** the initial-sync bar is `LinearWavyProgressIndicator` and
  the backup spinner is `CircularWavyProgressIndicator` (the stable 1.5.0
  replacements, not the old linear/circular indicators).
- **RTL:** the Undo glyph in Trash and Spam & Blocked is now
  `Icons.AutoMirrored.Rounded.Undo`, so it mirrors in Persian/Arabic. The
  non-mirrored `Icons.Rounded.Undo` is deprecated in icons 1.7.8.

Tests:
- `ExpressiveUpgradeWiringTest` pins the BOM, both modules' compileSdk,
  `MaterialExpressiveTheme` + both motion schemes, the two wavy indicators and
  the mirrored Undo glyph. Full `:app:testDebugUnitTest` green.
- `scripts/test-expressive-theme.sh` (4 checks) drives the theme log: launch →
  `expressive`, enable Accessibility mode → Reduce motion → `standard`, turn it
  back → `expressive`, reopen settings. Red-green on `emulator-5556`: on the
  pre-upgrade APK **1 passed / 3 failed** (`ThemeMotion` absent), after the
  upgrade **4 passed / 0 failed**. The script restores `a11y_enabled` and
  `a11y_reduce_motion` to false.

Watch item: the first launch immediately after `adb install -r` crashed once
with `SIGSEGV` on an ART **JIT thread pool worker** (API 29, swangle). It did
not reproduce on later launches, and the signal is in ART's JIT, not app code,
so it looks like the emulator/ART flakiness the AVD is known for — but a
first-launch crash after an update is user-visible, so re-check it on a cold
`pm clear` before release.

Deliberately not adopted: split buttons, button groups, floating toolbars,
segmented list items and the shape-morphing toggles. They are new *affordances*
and would change the Google-Messages-matching surface, so they need a product
decision rather than a dependency bump.

## The Emoji button switch moved to Inbox settings (2026-11-30)

The Emoji button switch sat in Advanced settings even though it controls the
chat composer next to the inbox controls. It now lives in Inbox settings in
both the redesigned and legacy trees, and settings search sends its result to
Inbox settings. The MMS support row no longer shows the "Check each SIM for
MMS" subtitle in either tree.

- JUnit: `EmojiButtonPlacementTest` pins the switch location in both trees and
  the search route; `LegacyMmsSupportRowTest` pins the missing subtitle. The
  full `:app:testDebugUnitTest` suite passes.
- `scripts/test-emoji-toggle.sh` now opens Inbox settings instead of Advanced,
  checks the dual-SIM composer behaviour, and asserts that MMS support has no
  carrier-check description.

## The draft fills the empty emoji slot (2026-11-29)

With MMS off and the Emoji button setting off, the composer still reserved the
48dp leading slot for a button that was not drawn, so the Message hint sat
126px in from the pill edge. The slot is now composed only when the attach
button or the emoji button is present; with both gone a 12dp spacer gives the
draft a wider inset than the trailing 8dp spacer, and the draft uses the freed
space.

- JUnit: `MmsDisabledComposerTest.theDraftTakesTheEmptyEmojiSlotWhenBothButtonsAreGone`
  pins the condition; the full `:app:testDebugUnitTest` suite passes.
- `scripts/test-emoji-setting-with-mms-off.sh` now measures the draft and pill
  bounds and requires a 24-48px left inset against a 10-40px right inset.
  Red-green verified on `emulator-5556`: at the previous 8dp spacer it was
  `6 passed / 1 failed` (21px on each side), at 12dp `7 passed / 0 failed`
  (32px left, 21px right).
- `scripts/test-composer-dot.sh` 4/0 and `test-composer-swap.sh` 13/0 after
  restoring the test prefs to MMS-on; both exercise the still-present attach
  path.
- `./gradlew assembleRelease` produced `app-release-unsigned.apk`: the
  keystore is present, but `KEYSTORE_PASSWORD` / `KEY_PASSWORD` were not set in
  this shell, so Gradle took its unsigned path.

## A three-line description on Categories & rules (2026-11-29)

The page ended on the same one-line subtitle the Inbox row already showed, so
it never said what a rule actually does. Its footer now explains that rules run
before automatic sorting and that saving or deleting one re-files matching
chats immediately. The copy is capped to fit three lines; on `emulator-5556`
it renders as two lines, 106px tall. The string ships in all 13 locales.

- JUnit: `SettingsFooterStringsTest` pins the copy length, locale parity and
  that the footer is not a copy of the row subtitle; the full
  `:app:testDebugUnitTest` suite passes.
- `scripts/test-482-rule-sections.sh` 21/0, red-green verified: before the
  change `18 passed / 3 failed` (subtitle used as the footer, no detailed text,
  no measurable note). The script now seeds its own rule so the match-kind
  assertion does not depend on leftovers from an earlier run, and deletes it
  on exit.

## The categories switch and sub-page footers (2026-11-29)

`Show categories` sat at the top of Inbox settings, above the page it really
controls. It now sits at the top of `Categories & rules` in its own card, and
the settings search sends a result for it to that page instead of to Inbox
settings. The Swipe actions page closes with the same Messages-list scope note
as Inbox settings. The MMS support footer now starts at the card edge, like
the Inbox note, instead of lining up with the carrier row text.

- JUnit: `InboxCategoriesControlTest`, `SettingsSearchNewUiTest`,
  `SwipeActionsFooterTest`, `MmsSupportFooterAlignmentTest` and the updated
  `MmsDisabledComposerTest`; the full `:app:testDebugUnitTest` suite passes.
- `scripts/test-inbox-categories-control.sh` 8/0,
  `test-inbox-settings-move.sh` 7/0, `test-mms-support-card.sh` 7/0 and
  `test-advanced-settings-search.sh` 7/0 on `emulator-5556`. Red-green verified:
  before the fix the switch was still on Inbox settings, the Swipe page had no
  scope note, and the MMS footer x matched the row text x.

## Contact card actions sit in one left-to-right row (2026-11-29)

The dialog for a saved contact card stacked its three buttons vertically:
Add, Save, Cancel from top to bottom. The actions now share one row at the
bottom of the dialog, ordered Cancel, Save, Add from the left.

- `ContactCardDialog` lays the buttons out in a `Row`, keeps 48dp targets and
  trims each button's horizontal padding so all three fit a compact dialog.
- JUnit: `ContactCardWiringTest.theCardActionsReadCancelSaveAddLeftToRight`
  pins the row and the resource order; the full `:app:testDebugUnitTest` suite
  passes.
- `scripts/test-contact-card.sh` now reads the rendered bounds of the three
  labels and requires one horizontal row in that order. Red-green verified on
  `emulator-5556`: before the fix `9 passed / 1 failed` (the three buttons were
  126px apart vertically), after it `10 passed / 0 failed`. The save and add
  actions were still exercised and passed in both runs.

> Moved from the Messages app repo (2026-09-13). This is the project's
> task/tracking history — issues, verification notes, and the regression
> scripts that test them (all in this repo). Hand this file + `AGENTS.md`
> (same folder) to any AI agent working on the scripts.

## #530 the MMS submission now matches the platform composer (2026-11-28)

A Telstra user got `code=4 httpStatus=500` for every MMS, image or text, while
Quik and Fossify sent on the same phone and APN. Both hand their PDU to
`SmsManager.sendMultimediaMessage`, so the difference is on the wire. The
Diagnostics work that made the submission readable lived only in the working
tree; it is landed with this fix.

The submission now reports and writes what the AOSP/klinker composer writes:

- `From` is always `insert-address-token`; the platform fills it from the SIM.
  A hand-written MSISDN can differ from the line the carrier sees.
- Every part carries a `content-location` equal to its name, including the
  SMIL part.
- `X-Mms-Message-Size` is no longer declared; the reference composer omits it.
- Fields follow the reference submission order: `8c.98.8d.85.89.97.8a.88.8f.86.90`,
  then `X-Mms-Content-Type` last.

- JUnit: `SendReqBuilderTest` asserts the token, content-locations, absent size
  header and exact field order; `SendPduFactsTest` asserts the report reads the
  same facts. `:mms:testDebugUnitTest` 337 tests and `:app:testDebugUnitTest`
  1740 tests, 0 failures.
- `scripts/test-mms-submission-wire.sh` drives the existing debug send probe
  with MMS enabled, reads the `send pdu` line from logcat, and asserts all four
  differences. It needs no MMSC and no provider gate. Red-green verified on
  `emulator-5556`: before the wire fix `1 passed / 5 failed`, after it
  `6 passed / 0 failed`.

## #546 copy the number from conversation details (2026-11-28)

QKSMS copies the recipient address when its details row is long-pressed; Fossify
offers a "Copy number to clipboard" action. This app showed the formatted
number under the contact name but offered no way to copy it. The number row in
conversation details now handles a long press (and the matching accessibility
long-click action), writes the **raw conversation address** to the clipboard,
and shows the existing "Copied" confirmation toast. The formatted text is kept
for display, so the clipboard holds a usable number, not the bidi-wrapped
`(555) 123-4567` label.

- New `ui/NumberCopy.kt` keeps the write and the confirmation in order, and
  `ContactDetailsScreen` calls it from `detectTapGestures`/`semantics`.
- JUnit: `NumberCopyTest` pins the write-before-confirm order and the details
  wiring, including that the raw address is passed rather than the display
  text.
- `scripts/test-copy-number-details.sh` seeds a saved contact plus a unique
  conversation, long-presses the number in details, checks the toast window,
  then pastes into home search and asserts the raw number. It kills a stale
  `interact.instrumentation` process before each UI dump; that leftover process
  makes `uiautomator dump` exit 137 with no output.
- Red-green verified on `emulator-5556`: before the fix `2 passed / 1 failed`
  (clipboard held no number) and after it `4 passed / 0 failed`.

## #531 a new message no longer restores deleted history (2026-11-28)

The reporter deleted a conversation, then the sender sent a message and every
deleted bubble came back. Reproduced on `emulator-5556`: trashed thread id 156
returned with both old messages plus the new one.

Compared three apps. Google Messages was tested live on the same emulator:
after Delete, a new SMS from that sender opened a chat with only the new
message. QKSMS source deletes the provider thread and its local messages in
`deleteConversations`. Fossify Messages source deletes the provider SMS/MMS
rows and local thread rows in `deleteConversation`. None of the three revives
the deleted thread.

This app keeps a Trash, so the fix is a fresh active thread while the deleted
conversation stays in Trash. The user still restores old history explicitly.

- `InboundIngest.mayReuseTrashedConversation` now allows only blocked and
  blocked-number traffic to reuse a trashed row. Normal inbound messages,
  scheduled sends and the new-chat picker look up active conversations only.
- The auto-restore branch in `getOrCreateConversationBlocking` is gone; a new
  message can no longer clear `deleted_at`.
- JUnit: `InboundIngestTest` covers the three kinds;
  `TrashRestoreClearsArchiveTest` pins the active-only lookup and the absence
  of an un-trash write; `NewChatSkipsGroupTest` was updated for the new lookup
  signature. Explicit Restore still clears the Archive flag.
- `scripts/test-fresh-thread-after-delete.sh` seeds two old messages, deletes
  the thread through long-press Delete, sends a new SMS, and asserts one fresh
  active chat, the original thread still in Trash, old messages absent from the
  active chat, and the new bubble visible. Red-green verified on
  `emulator-5556`: pre-fix `7 passed / 4 failed`, fixed `11 passed / 0 failed`.

## #549 tapping a global-search result lets go of the keyboard (2026-11-28)

The maintainer took only the keyboard part of the issue: per-conversation hit
counts and carrying the query into the in-chat search bar are **not planned**.

The home list stays composed behind the chat, so its search `TextField` kept
the IME connection after a result was tapped. Typing straight away went into
the old search field and showed up as extra query characters on return.

- New `ui/SearchFocusRelease.kt` clears focus with `force = true`, hides the
  software keyboard, and only then forwards the conversation id and query.
  Both conversation lists use it for row taps, and the new UI uses it for
  Starred hits too.
- JUnit: `SearchFocusReleaseTest` (3 tests) pins the call order, the no-keyboard
  case, and the wiring in both list files.
- `scripts/test-search-focus-cursor.sh` now seeds a unique marker in the
  snippet and searches for it; its old name-based matcher could not find the
  row because unsaved contacts are announced by address. Red-green verified:
  pre-fix APK `2 passed / 1 failed` (IME still served after opening the chat),
  fixed APK `3 passed / 0 failed`.
- Verified: `:app:testDebugUnitTest` 1742 tests, 0 failures;
  `test-chat-search-highlight.sh` 5/0 and `test-in-chat-search.sh` 8/0.

||||||| Stash base
## MMS support card matches Advanced settings (2026-11-27)

The MMS support page drew its switch and carrier verdicts as a custom
`MmsCardRow` inside one hairline-divided `GroupedRowList`. Everywhere else in
settings the same kind of row is a `SettingsRow` in a `SettingsGroup`, with the
shared horizontal padding, 2 dp gap and rounded first/middle/last corners. The
MMS page now uses those rows too, so it no longer reads as a different card.

Its footer no longer claims a carrier declaration is a tested service. The
"0 of 1 SIMs have MMS enabled by their carrier" line is gone; in its place the
page shows the plain-language warning — the check does not confirm SIM support,
and an offline app cannot test the network or APN settings, so MMS is never
guaranteed. `SettingsFooter` gained an optional horizontal padding so that note
starts at the same x as the carrier row text (18 dp) instead of at the card
edge. All 13 locales carry the shorter line and the old count string was
removed.

- `MmsDisabledComposerTest` now pins FIRST/MIDDLE/LAST `SettingsRow` wiring, the
  plain-language footer, the absence of the count string, and the row-aligned
  padding; the old preview for the deleted `MmsCardRow` is gone and the screen
  preview covers the page.
- `scripts/test-mms-support-card.sh` — 7 checks: both screens open, the short
  footer is on screen and its left edge matches the carrier row text, the switch
  is a FIRST row with 12/12/4/4 corners, and a carrier/no-SIM row closes the
  group with 4/4/12/12 corners (read from `SettingsRowShape` logcat, not a
  screenshot). Red on the pre-fix build (4 PASS / 2 FAIL — no shape marker for
  the custom card and the long footer), red again with the old footer padding
  (6 PASS / 1 FAIL — footer x=32 vs row x=79), green after (7 PASS / 0 FAIL).

## Delivery reports and swipe actions moved into Inbox settings (2026-11-27)

The maintainer asked for Delivery reports to leave General settings, and for
the two per-direction swipe rows to become their own page. Inbox settings now
carries one "Delivery reports" switch and one "Swipe actions" row; tapping the
latter opens `SwipeActionsScreen`, which holds the left/right rows and the
existing picker. Both choices still write `swipe_left_action` /
`swipe_right_action`, and the chat still reads `delivery_reports_enabled`.

- `DeliveryReportsWiringTest` now points at Inbox settings and asserts General
  settings no longer owns the row; `SwipeActionsPageTest` pins the one-row entry
  point and the page's two rows plus picker. A preview covers the new page.
- `test-522-delivery-reports.sh` and `test-swipe-actions.sh` now navigate to the
  new locations before touching a row. `scripts/test-inbox-settings-move.sh` is
  a focused UI walk: General has no Delivery row, Inbox has both rows, the
  switch writes the pref, the page opens with both directions, and a choice
  persists. Red on the pre-move build (Delivery row still on General, neither
  row in Inbox), green after (6 PASS / 0 FAIL).

## #533: iOS tapbacks land on the message they quote (2026-11-28)

An iPhone sends its tapback as ordinary SMS text. Its notice wraps the quoted
message in curly quotes and sometimes names the reaction in words —
`Reacted 😂 to “…”`, `Questioned “…”`,
`Removed a question mark from “…”`. The old parser demanded an unquoted emoji,
so all three arrived as bubbles and no chip appeared.

- `ReactionFallback.parse` now unwraps Apple's curly quotes and maps iOS's
  worded tapbacks (Liked / Loved / Disliked / Laughed at / Questioned /
  Emphasized and the six `Removed … from` forms: a heart, a like, a dislike, a
  laugh, an exclamation, a question mark) to emoji. The worded forms require
  curly quotes so a typed `Loved "Dune"` is not eaten; the
  `Reacted <emoji> to …` form also accepts straight double quotes.
- A quote-free notice — the format this app sends itself — is deliberately
  still left as an ordinary message, so the #188 decision is preserved while
  iOS notices work.
- `pdu.py` gained `build_ucs2`, so a regression script can inject the real
  Unicode notice over a `SMS_DELIVER` broadcast; `adb emu sms send` strips
  every non-ASCII character and cannot carry one.

Tests: `ReactionFallbackTest` covers all six adds, all six removals and the
`“ %s ”` spacing Google Messages uses; `:app:testDebugUnitTest` green.
New `test-ios-reactions.sh` **11/11** on `emulator-5556` with the fix installed.
Breaking only the removal wording (the earlier build guessed "Removed a thumbs
up from") gives **8/11**, with the liked/removed-a-like pair stored as bubbles.
Existing `test-reaction-roundtrip.sh` 5/5, `test-message-reactions.sh` 6/6,
`test-reaction-cases.sh` 9/9, `test-album-reactions.sh` 6/6. Apple's wording is
cross-checked against BlueBubbles' iMessage tapback table; no physical iPhone
was available.

## #535: notification channels no longer share a system sound pointer (2026-11-28)

Every channel was seeded with `RingtoneManager.getDefaultUri(TYPE_NOTIFICATION)`.
Android's own reference says that returns a *symbolic* URI which resolves the
actual sound when played; `dumpsys notification` on the emulator showed all our
channels carrying `content://settings/system/notification_sound`. On HyperOS the
report's channels carry the SMS variant of that alias, and picking a sound for
one conversation writes through the shared pointer — so every channel and the
global `Settings.System.SMS_RECEIVED_SOUND` move together. Nothing in our code
writes that setting; the OS does, because we handed it a pointer instead of a
sound.

- Channels are now seeded with `getActualDefaultRingtoneUri()`, falling back to
  the bundled `notification_sound` when a device reports no default. The audible
  tone is unchanged; only the URI is concrete.
- Channels already carrying a `content://settings/system/` alias are migrated
  once at launch: delete + recreate with the same id, name, importance,
  vibration, lights, lock-screen visibility, DND and bubble settings. A channel
  the user customized no longer has the alias and is left untouched.
- `test-notification-channels.sh` gained four assertions: the chat channel and
  all three category channels must have a concrete sound.

Verification: pre-fix `test-notification-channels.sh` **25 passed / 4 failed**,
each failure naming the shared URI; with the fix **29 passed / 0 failed** on
`emulator-5556`. Migration was observed directly: a channel created by the old
build read `content://settings/system/notification_sound`, and after installing
the new build and restarting it read
`content://media/internal/audio/media/58?title=Pixie Dust`. All JUnit tests
green. Google Messages' own channels on the AOSP 10 comparison image also use
the settings alias, so its HyperOS behaviour was **not** verified; the fix
follows Android's documented distinction between symbolic and actual URIs,
not a guess about the other app.

## #523: an MMS attachment send plays the sent tone (2026-11-28)

The reporter meant the same little sound a text send makes. Texts and
group-text-as-MMS already called `playSentSound`; the picture/video/contact-card
path did not.

- `sendMediaAlbum()` now calls the same helper with `source="mms"`.
- `playSentSound` keeps its `send_sound_enabled` gate and logs the played path
  as text (`SentSound: played source=mms`), which the device script asserts from
  logcat. No screenshot or audio capture is involved.
- `test-mms-send-sound.sh` drives the debug MMS probe with a tiny PNG and checks
  both the switch on and off, restoring the preference and provider rows.

Verification: with the fix **2 passed / 0 failed** on `emulator-5556`; with both
source changes reverted and the APK reinstalled, **1 passed / 1 failed** (the
only pass is that the muted case stays quiet). All JUnit tests green.

## Settings search, categories control and row moves (2026-11-28)

Four small UI changes landed together because they share the settings tree:

- The redesigned Advanced settings page has the legacy-style search icon, but
  its results cover every redesigned settings screen. Picking a result opens
  that screen and flashes the row; the jump is reported from logcat as
  `SettingsSearch: jumped row=...` rather than read from a screenshot.
- Categories & rules is now a real `inbox-rules` route, so it uses the same
  animated navigation as the other settings sub-screens.
- Show categories is a stored switch in Inbox settings, on by default. Off
  disables the pull gesture and clears any active category filter.
- General settings hides Scheduled messages while the queue is empty, and the
  new UI's Calendar row moved from Advanced to Inbox settings. Legacy General
  keeps its Calendar row unchanged.

New scripts:

- `test-advanced-settings-search.sh`: 5/5 with the fix; fails before it because
  Advanced has no search icon.
- `test-inbox-categories-control.sh`: 6/6 with the fix, including both
  `NavTransition` directions; fails before it because the switch does not
  exist.
- `test-scheduled-row-visibility.sh`: 3/3 with the fix; 1/2 before it.

`test-calendar.sh` now walks Settings → Inbox settings → Calendar on the new
UI and still covers the legacy row; 19/19 with the fix, and fails before it
with “no Calendar row in Inbox settings”.

## Swipe the category row away (2026-11-27)

The chips stayed on screen once pulled down, until the app restarted. A swipe
up **on the chip row itself** now puts them away; a swipe on the list still
changes the list. Hiding the row also clears the selected tab back to All, so
nothing stays filtered behind a hidden row. Pulling down reveals it again.

- `CategoryRowDismiss` owns the 48 dp upward threshold; `InboxCategoryChips`
  uses `detectVerticalDragGestures` on the row, with an optional `onDismiss`
  so previews keep working.
- JUnit: `CategoryRowDismissTest` (direction and threshold, plus the call site
  clearing both `inboxCategory` and `inboxCategoriesRevealed`).
- `scripts/test-category-swipe-dismiss.sh` — 5 checks: pull reveals, swipe up
  hides, pull reveals again. Red on the pre-fix build (4 PASS / 1 FAIL — the
  row stayed), green after (5 PASS / 0 FAIL).
- Unaffected: `test-482-inbox-categories.sh` 6/0, `test-otp-category.sh` 3/0,
  `test-category-opening-message.sh` 5/0, `test-back-to-top.sh` 7/0.
  `assembleDebug`, `:app:testDebugUnitTest` (1701 tests, 0 failures).

## Inbox tabs read the message that opened the thread (2026-11-27)

A thread's tab is documented as coming from the message that opened it, but
`classifyInboxCategories` was handed `conversation.snippet` — the *newest*
message. A code or a debit at the start of a thread was hidden by a later
"Thanks", so OTP and Transactions could look empty on a phone with plenty of
both.

- `Repository.openingBody()` reads the oldest undeleted message in a thread;
  `InboxCategoryRules.openingBody()` chooses it over the preview and falls
  back to the preview for a thread with no messages. Both the file decision and
  the OTP scan now use that text.
- JUnit: `InboxCategoryTest` (opening message wins, preview only as fallback)
  and `InboxCategoryImportTest` (the view model and repository are wired to
  it, not to `convo.snippet`).
- `scripts/test-category-opening-message.sh` — 5 checks: two threads opened by
  a code and a debit, both previewing a later "Thanks", are filed under OTP
  and Transactions. Red on the pre-fix build (3 PASS / 2 FAIL — both read
  `personal`), green after (5 PASS / 0 FAIL).
- `scripts/test-482-inbox-categories.sh` was hardened against stale dumps and
  a list left at an offset: 6 PASS / 0 FAIL. `test-otp-category.sh`:
  3 PASS / 0 FAIL. `assembleDebug`, `:app:testDebugUnitTest` (1697 tests,
  0 failures).

## Back-to-top rises from the bottom edge (2026-11-27)

The inbox shortcut appeared with `AnimatedVisibility`'s default `expandIn`,
which grew the disc sideways from its centre. It now has an explicit fade plus
a vertical slide from a full height below the screen, and leaves the same way,
using the app's motion tokens; reduce-motion still snaps.

- JUnit: `BackToTopTest` checks the edge label Diagnostics reads and that the
  transition source uses vertical-only slide functions; `DiagnosticsReportTest`
  checks the report prints the line from the button's own constant.
- `scripts/test-back-to-top.sh` gained one check: Diagnostics says
  "Back-to-top entry: from bottom". A 200 ms slide is gone before uiautomator
  can dump the screen, so the direction is read from the app's own report.
  Red on the pre-fix build (6 PASS / 1 FAIL), green after (7 PASS / 0 FAIL).
- Verified: `assembleDebug`, `:app:testDebugUnitTest` (1694 tests, 0 failures),
  install on `emulator-5556`, `test-back-to-top.sh`. `lintDebug` still fails on
  120 pre-existing errors elsewhere in the repo; none in the changed files.

## The participant write needed a SQLite Android 10 does not have (2026-11-19)

`upsertParticipant` wrote its row with `INSERT … ON CONFLICT(…) DO UPDATE`.
That syntax arrived in SQLite 3.24, and **Android 10 — the app's minimum —
ships 3.22**, where the statement is a syntax error. Every path that touches a
person went through it: the startup migration, `syncFromSystem`, and creating a
conversation.

The visible symptom was a blank inbox: the import threw on the first new
number, `syncFromSystem` logged "syncFromSystem failed", and no conversation
was ever created — so a fresh install on Android 10 showed an empty app while
the system still held the messages. The startup migration threw the same error
from a coroutine, which took the whole process down.

- The write is an `UPDATE`, then an `INSERT` when nothing matched, with the
  unique-constraint race caught and retried as an `UPDATE`. No statement needs
  anything newer than the platform's own SQLite.
- Every column the old upsert kept is still written (normalized, send and
  display forms, comparable form, country code, sub id), and a non-phone sender
  still gets no participant row.
- JUnit: `ParticipantUpsertTest` — no upsert syntax anywhere in the repository,
  the update-then-insert shape, every column, the concurrent-writer retry, and
  the migration's own flag.
- `scripts/test-participant-upsert.sh` — 8 checks: with the migration flag
  cleared and the table empty, the app launches, the participants table fills,
  a number stored without its `+` is normalised, the display form is written,
  no crash report is produced and the pass marks itself done. Red on the
  pre-fix build (the app never came up), green after.

## #478 a two-pane layout on wide windows (2026-11-19)

There was no window-size handling anywhere: a tablet, an unfolded foldable or
Android 16's desktop window got the phone UI stretched, and opening a chat threw
the list away. Android 16 makes resizable windows the default on large screens,
so this was no longer an edge case.

- `calculateWindowSizeClass(this)` decides: a compact window keeps exactly
  today's single pane, and only an expanded one splits.
- The split is a **layout of the one navigation stack**, not a second one. The
  list is one composable lambda and the route stack is another, and both
  layouts render the same two: a `Row` with the list in a 0.4-weight column and
  the `AnimatedContent` in the rest, or the old overlay `Box`. `navRoute`,
  `routeDepth` and the transitions are untouched, so nothing can drift.
- With nothing open the right pane says "Choose a conversation to open it here"
  instead of being blank, and Back from a chat returns to that pane with the
  list still in place.
- New dependency: `androidx.compose.material3:material3-window-size-class`, via
  the existing Compose BOM. One new string in all 13 locales.
- JUnit: `TwoPaneLayoutTest` — the width class decides, both layouts use the
  same two lambdas, there is still exactly one `AnimatedContent` keyed on
  `navRoute`, and the empty pane names itself.
- `scripts/test-two-pane.sh` — 7 checks: a phone still shows the chat over the
  list; an expanded window (display override) shows both, with the list's left
  edge before the chat's; the placeholder appears when nothing is open and sits
  in the right pane; Back returns to it. Red on the pre-fix build (4 failures —
  no split at all), green after.

## #483 one-tap suggested replies in the composer and the notification (2026-11-19)

The reply field started from nothing, and so did the notification's inline
reply, which is where most replies actually happen. "On my way" and "Thanks"
cover most of what gets typed on a phone, and a few patterns recognise them.

- `SuggestedReplies` is a pure local heuristic — no model, no network, no
  dependency. A yes/no question offers Yes and No, "where are you" offers a
  position, thanks offers a welcome, an arrival offers "on my way", a call
  offers to call back, a greeting offers a greeting, and a plan offers
  "sounds good". A plain statement offers nothing: a wrong suggestion is worse
  than none.
- The phrases are an enum of string resources, so every chip is translated and
  the rule stays testable without a Context. Fourteen new strings in all 13
  locales.
- The composer shows the chips above the message box only while the field is
  empty and the newest message is theirs; picking one fills the composer
  rather than sending, so the user still sees what leaves their phone.
- The notification's reply action carries the same choices as `RemoteInput`
  choices, so the shade reply is one tap too.
- On by default, with a switch in Notification settings next to the reply
  actions; off removes both surfaces.
- JUnit: `SuggestedRepliesTest` (6 tests) — yes/no vs other questions, the
  everyday shapes, silence on a plain statement, the thread gate (newest
  inbound text, switch, empty thread, photo), the string mapping, and the
  composer/notification/settings wiring.
- `scripts/test-suggested-replies.sh` — 8 checks: a yes/no question offers Yes
  and No; picking one fills the composer and creates no message; the chips
  stand down once the field has text; a plain statement gets none; the switch
  removes them. Red on the pre-fix build (3 failures — no chips at all), green
  after.

## #484 a nudge for the message that was read and forgotten (2026-11-19)

Unread counts only cover messages nobody opened. The thread that gets lost is
the opposite one: read, meant to be answered, and then forgotten. Nothing here
brought it back, while Google Messages nudges after a day or two.

- The decision is one pure function, `ReplyNudgePolicy.shouldNudge`: the newest
  message must be inbound, the thread already read, at least the configured
  interval old, and the thread not archived, blocked, trashed or muted (a chat
  is muted through its Android channel). One nudge per conversation per day,
  so a thread that stays unanswered is not re-posted on every check.
- `ReplyNudge` posts one card per conversation, tagged `nudge`, on its own
  silent channel (`messages_nudge`, `IMPORTANCE_LOW`, no sound, no badge, no
  screen wake). It is a reminder, so it carries `CATEGORY_REMINDER`, private
  visibility (privacy mode keeps the body off the lock screen), and tapping it
  opens that chat. A pass of `reconcile` both posts what is due and drops cards
  that stopped qualifying, so the shade cannot drift from the rule.
- The question "is this chat muted?" is answered by `NotificationHelper
  .messageChannelFor`, extracted out of `show()` so the poster and the nudge
  cannot disagree about which channel a chat uses.
- `ReplyNudgeScheduler` runs a Worker at WorkManager's 15-minute floor (the
  policy decides what is due) and a one-shot check at app start and on every
  switch change. Turning the switch off disarms both and clears the cards
  already posted; the master notification switch and the runtime permission
  gate it too, through the same `canPost` every other notification uses.
- Replying is the answer being waited for, so `Repository.touchConversation
  (isMe = true)` cancels the card — every send path ends there.
- Off by default, with a switch and a 1/2/3-day interval beside the other
  notification settings. Eleven new strings in all 13 translated locales.
- JUnit: `ReplyNudgePolicyTest` (10 tests) — the age test, answered/unread,
  every quiet state, the once-a-day cap, the interval bounds, the switch
  owning the Worker, the cancel hook on the send path, the quiet card shape and
  the worker asking the policy and the master switch.
- `scripts/test-reply-nudge.sh` — 13 checks: with the switch off nothing is
  posted; with it on the read-and-forgotten thread gets one card on the silent
  channel whose body is the unanswered message and which stays private, while
  the hour-old and the answered threads are left alone; tapping the card opens
  that chat; replying retires it; turning the switch off clears what is left.
  Red on the pre-fix build (8 failures — no card at all), green after.

## #475 a queued message is visible between scheduling and sending (2026-11-18)

Scheduling a text hid it: the row lived in `scheduled_messages`, the alarm was
in `AlarmManager`, and the shade showed nothing until the send landed. The only
way to see the queue, change a time or drop one was Settings.

- `ScheduledNotifications` posts one ongoing card per pending row, tagged
  `scheduled` so a row id can never collide with a message id. The countdown is
  a system chronometer (`setUsesChronometer` + `setChronometerCountDown`), so it
  repaints every second without a wakeup of ours, and the two actions are the
  row's own two: Send now and Cancel.
- Its own channel (`messages_scheduled`, `IMPORTANCE_LOW`, no sound, no badge):
  a countdown is state, not an arrival. Posting goes through the same
  `NotificationHelper.canPost` every other notification does, and a private
  body never reaches the lock screen.
- On Android 16 the card is promoted (`ProgressStyle`, one static segment since
  the chronometer is the real countdown, `FLAG_PROMOTED_ONGOING`,
  `setShortCriticalText`), guarded by `canPostPromotedNotifications()`. API
  29-35 keeps the plain ongoing card.
- The shade is wiped by a reboot and by an app update, and the post at schedule
  time can be refused with the row still waiting, so boot and app start both
  reconcile: pending rows are re-posted, cards whose row is gone are dropped.
- The receiver answers `SCHEDULED_SEND_NOW` and `SCHEDULED_CANCEL`; send-now
  reads the row back (a card outlives a reschedule) and every send path retires
  the card in a `finally`.
- JUnit: `ScheduledNotificationTest` — the id mask, the countdown rounding, the
  ongoing/chronometer/reminder shape, the two actions and their receiver
  routing, send-now reading the row back, the card following
  schedule/reschedule/cancel, the `finally` cancel, boot + app-start reconcile,
  the silent channel, the master switch and privacy, and the promotion guards.
- `scripts/test-scheduled-notifications.sh` — 16 checks: a seeded row produces
  one ongoing card on the silent channel with the queued body and two actions;
  Cancel drops row and card; Send now sends the text and retires both; two rows
  produce two cards; app start drops the card of a row deleted behind its back
  and keeps the live one. Red on the pre-fix build (13 failures — no card at
  all), green after.

## The keyboard's lie: the composer stays on the keyboard whatever the inset says (2026-11-18)

MIUI 14 with an enlarged display size reports an IME inset far larger than the
real keyboard to an edge-to-edge window: the composer's `imePadding` reserved
nearly the whole screen, and the issue's video shows the input row pinned to
the top of the window — behind the header, where tapping it opened the contact
sheet instead — with the reserved height blank below and the conversation gone
with it. Frame-by-frame, the video's send circle sits at y16-52 of a 1600px
portrait screen while the keyboard draws at y930+.

- `ImeGuard` (`ui/ImeGuard.kt`) clamps the reported inset to what the window's
  own visible display frame says the keyboard covers — the number the OEM
  itself places its UI by — so a dishonest report can only lose. On a truthful
  report the two agree and nothing changes. `ImeGuard` in logcat names both
  numbers, so a dishonest phone is diagnosable without a debugger.
- The emulator reports honest insets, so the dishonest state is driven through
  the debug probe: `--ei ime_probe_reported_bottom 2200` makes the app read
  that number as the platform's report. On the probe-only build the forced
  phase fails exactly like the video (composer at y0, no keyboard, conversation
  gone); with the clamp all 11 checks pass.
- JUnit: `ImeGuardTest` — an honest report stands, a smaller one stands too (a
  window that resized), the dishonest one is clamped, negative overlaps mean
  no keyboard, the overlap math including a window not starting at the screen
  top, and the debug stand-in replaces the report until cleared.
- `scripts/test-keyboard-ime-guard.sh` — 11 checks: honest insets behave
  exactly as before, then a forced MIUI-style report still has the composer
  on the keyboard, clear of the status bar, with the conversation readable.
  Red on the probe-only build (4 failures in the forced phase), green after.

## First launch: the role first, and only what it does not grant (2026-11-18)

A new user met three system permission dialogs (SMS, contacts, notifications)
before the app's own "Set as default SMS app" prompt — four yes-screens before
a message. Holding the SMS role silently grants the whole SMS set, so the SMS
dialog asked for something the role was about to hand over anyway.

- `requestSmsPermissions()` at `onCreate` is gone. `LaunchPermissions`
  (`data/LaunchPermissions.kt`) decides what is still worth asking for after
  the role had its say: the SMS set only when the role was declined,
  notifications where the OS makes them runtime, and never contacts.
- The ask now fires from the role dialog's resolution (accept or decline) and
  once at launch when the role is already held. Declining the role asks for
  the SMS set immediately after — without it a non-default SMS app is useless
  in silence.
- Contacts moved to the first screen that needs them (`new`, `details`,
  `add-people`): the list renders raw numbers until then, so nothing waits on
  the answer.
- `READ_MEDIA_IMAGES` left the manifest: the gallery attach went through the
  system photo picker, which never needed it.
- JUnit: `LaunchPermissionsTest` — the role covers the SMS set, a declined
  role still asks for it, notifications are runtime only from API 33, granted
  permissions are never re-asked, contacts are never in a launch ask.
- `scripts/test-first-launch-permissions.sh` — 12 checks over a fresh install
  (role handed to Google Messages, `pm clear`): no system permission dialog
  ever takes the screen at launch, the app's own prompt is the first thing,
  declining it asks for the SMS set afterwards and leaves a reachable inbox,
  a new session repeats that, and the contacts dialog appears only when the
  new-chat screen opens. Red on the pre-fix build at the launch check, green
  after.

## Database from a newer build: explain it, never crash (2026-11-17)

Installing a build from an older branch over one from a newer branch left the
app unopenable: the schema only moves forward, so `SQLiteOpenHelper` answered
`Can't downgrade database from version 35 to 33` from a background worker in
`MessagesApplication.onCreate` — the process died before any screen existed and
the launcher came back, which reads as "the app does not open". Develop is at
v33; `fix/476-481` is at v35, so trying that branch on a phone and coming back
reproduced it every time.

- `DatabaseCompatibility.check()` reads `PRAGMA user_version` read-only before
  the helper is ever constructed, and `MessagesApplication` parks a newer file
  as `messages.newer-v<version>.db` (with `-wal`/`-shm`/`-journal`) and starts
  this build on a fresh database. Nothing is deleted: reinstalling the newer
  build finds the data waiting in that file.
- `NewerDataDialog` says so once — both versions, the file's name, and that the
  build starts empty — instead of a crash with nothing to act on.
- JUnit: `DatabaseCompatibilityTest` — a newer file is refused, an equal or
  older one is not, a fresh install is not, and the parked name carries the
  version.
- `scripts/test-db-schema-downgrade.sh` — 13 checks: the app is still running
  and explains itself, SQLite is never asked to downgrade, the file is kept, the
  notice names it, dismissing leaves a working app on a v33 database, and the
  notice does not come back on the next launch.
- Still true: a *release* build on a device cannot be inspected with `run-as`,
  so the script fakes the state by bumping `user_version` on a debug build.

## Attachment tray: the panel takes the keyboard's place (2026-11-16)

Attach opened a `ModalBottomSheet`: it slid up from the bottom edge, dimmed the
conversation behind a scrim and left the keyboard up under it. The ask was the
opposite — tapping attach while typing should put the keyboard away and show the
shortcuts where the keyboard was, with the conversation still on screen.

- `AttachTray` (new, `ui/AttachTray.kt`) is a plain strip at the bottom of the
  chat's own column: a tall camera tile beside a grid of the other actions,
  painted in the page's own colour instead of a band under the chat. Design
  mocks:
  `docs/design/attach-tray.png` (dark/light + composer states).
- Opening clears the field's focus and hides the IME; the attach button turns
  into a crossed ring, which closes the tray and hands focus back, as does
  tapping the field. Back closes the tray before it leaves the chat.
- The tray is built to the keyboard's own height, so swapping the two does not
  move the composer (measured: 0 px). The IME inset arrives in animation frames,
  so the settled height is read 450 ms after the keyboard appears and
  remembered; every keyboard open re-reads it, which is what makes the tray
  follow a resized or taller keyboard. `AttachTrayHeight` in logcat names both
  numbers. Geometry lives in `AttachTrayMetrics.sizes()`, scaled from the design
  so a narrower screen shrinks the grid instead of spilling off it.
- JUnit: `AttachTrayMetricsTest` — the approved geometry at 412 dp, the columns
  and gaps filling the content width at four widths, the camera column keeping
  its ratio, and a narrow screen still getting tappable tiles.
- `scripts/test-attach-tray.sh` — keyboard hides on attach, the draft survives,
  all five tiles appear, the composer measures the same position before and
  after (the tray is the keyboard's slot), the message's bottom edge stays above
  the tray's tiles, attach again brings the keyboard back, Back closes the tray,
  a tile whose app is missing does not crash the chat, and picking Gallery
  closes the tray and hands over to the picker.
- `scripts/test-tray-follows-keyboard.sh` — the tray follows a *different*
  keyboard. Changing the display density changes the AOSP keyboard's height in
  dp (it sizes itself as a fraction of the screen): 295 dp at 420 dpi, 374 dp at
  320 dpi. At both, the tray equals the slot and the composer moves 0-1 px. The
  density is restored by an EXIT trap even if the run dies.
- Audio, Location and Contact were built here as well: audio through the
  document picker (staged as an MMS part, drawn as a note chip), location
  behind a confirmation dialog that requests the permission only when it is
  needed, and a contact sent as a vCard (`ContactCard`). All three strings
  landed in the 13 translated locales.
- Each tile carries one of the scheme's three accents on its icon, cycled, so a
  dynamic palette keeps them related instead of turning the tray into a paint
  chart.
- A tile that opens another app is launched through `launchOrExplain`: this
  AVD's camera app was removed, and an unguarded `launch()` threw
  `ActivityNotFoundException` and took the chat down on the Camera tap.
  `LaunchGuardWiringTest` holds every picker inside the guard, and
  `scripts/test-attach-tray.sh` taps Camera and asserts the composer survives.

## #405 follow-up: the forward picker listed one person twice (2026-11-15)

Reporter (point 1 of the 2026-11-15 comment): "some numbers are duplicated in
the forward list" — there since earlier versions.

Cause: `ForwardTargets` keyed its rows on the raw digits of each number. A
person arrives twice, once from the address book and once from an existing
thread, and the two spellings carry different digits — a phone book entry
"0912 123 4567" (digits `09121234567`) and its thread `+989121234567` (digits
`989121234567`) — so the map saw two keys and the picker listed the same person
twice, each row painting a different rendering of one number.

- `ForwardTargets` keys rows on `AddressIdentity.canonical()` (E.164 where the
  region can parse it, digits otherwise) instead of raw digits, and takes the
  region as a parameter so a test can pin it.
- An alphanumeric sender ID is no longer offered at all
  (`AddressIdentity.isReplyable`): "A1-SRB" used to survive as the digit "1"
  and could be picked as a forward target, where the SMS can never be sent.
- JUnit: `aContactSavedNationallyIsNotOfferedTwiceForItsInternationalConversation`
  (region IR), `theInternationalSpellingOfAUSContactIsTheSamePerson` and
  `aNumberForwardCannotReachIsNotOffered` — all three fail on the old keying.
- `scripts/test-forward-picker-duplicates.sh` — 5/5 on `emulator-5558`; on the
  unfixed build it reports "the person is listed 2 times" and "the number
  appears 2 times".
- Still open: typing a *national* number does not find a target stored in E.164
  (`ForwardTargets.matches` compares raw digits). `AddressIdentity.matchesNumber`
  would fix it, but it is a search change, not the duplication report.
- Two scripts in this area had drifted red and were fixed while verifying:
  `test-forward.sh` picked its target row by looking for a literal `+`, which
  the picker stopped producing when it moved to `formatPhoneNumber` (rows read
  "(555) 900-0001"); it now picks a dialable row. `test-forward-contacts.sh`
  asserted `ui_tags | grep -q …` under `set -o pipefail`, so `grep -q` exiting
  on the first match killed the writer with SIGPIPE and the *successful* check
  reported failure — it only began failing once 80 seeded contacts made the
  dump big enough to matter. Both use the env.sh `grep -c` convention now.

## #405 follow-up: a message that is only a number stays left to right (2026-11-15)

Reporter (point 2 of the 2026-11-15 comment): in a received bubble a phone
number "appears swapped (only in the display) — when copying and sending them
they are correct"; the screenshot shows `+21 0123 456 7899` painted
`7899 456 0123 +21`.

Cause: two different answers to "which direction is this line". `BidiText` calls
a line with no strong character LTR and emitted nothing for it — a pin only
existed when the message also had an RTL line. The renderer uses
`TextDirection.Content`, which resolves through `FIRSTSTRONG_RTL` under an RTL
locale, so a body of nothing but digits and punctuation (no letter anywhere) is
laid out right to left and its digit groups are reversed. Copy reads the raw
body, and the composer sets the direction itself, which is why both looked fine.

- `BidiText.isolateNumberRuns` pins every LTR line that holds no strong
  character, mixed message or not (`hasStrongCharacter` shares the voting rule
  with `firstStrongDirection`: links never vote).
- JUnit: `BidiTextTest.aMessageThatIsOnlyAPhoneNumberPaintsLeftToRight` and
  `aBareTimestampMessagePaintsLeftToRight` assert the pinned string *and* the
  painted order through `java.text.Bidi`; `+155589935615` and `90007872` moved
  to the pinned shape (a bare `+` painted at the far end before).
- `scripts/test-bidi-phone-number-only.sh` — 9/9 on `emulator-5558`, in both an
  English and a Persian locale; against the unfixed build it reports 3 failures
  (both bodies not pinned, no isolate holding the number).
- Checked in pixels, not just in the dump: with the AVD switched to `fa-IR`,
  the unfixed build paints "7899 456 0123 21+" and "16:59 - 1405/07/30" in the
  bubble, and the fixed build paints "+21 0123 456 7899" and
  "1405/07/30 - 16:59". The dump cannot show that order — the isolates are
  already applied to the string it reports — so this one is a screenshot.
- `test-bidi-within-number.sh` counted the app bar's own isolated address as a
  bubble span and had been failing on an unmodified build (3/5); it now only
  reads text that carries a message body. 5/5.

## #481 attach an audio file, not just a voice note (2026-11-15)

Reporter: the attach sheet could only hand over a picture or a camera shot, so a
recording already on the phone (a saved call, a song, a memo from another app)
could not be sent at all. Voice notes were a separate, hold-to-record path.

- `ChatScreen` gets an "Audio" row in `AttachSheet` backed by
  `ActivityResultContracts.OpenDocument` with `audio/*`: the photo picker cannot
  return audio, so DocumentsUI is the only picker that can.
- The picked uri joins `pendingMedia` like any other attachment and rides the
  existing MMS media path, which already mapped `audio/*` to `audio/mp4` and
  knew the `m4a` extension — no new sending code, no second way to attach.
- The attach sheet now has four entries in one column: Contact, Location, Audio,
  Camera, under Gallery.
- JUnit: `AudioAttachmentTest` (the sheet's rows and the launcher's mime).
- `scripts/test-audio-attach.sh` — 2/2 on `emulator-5558`: the sheet lists
  "Audio" and tapping it brings up DocumentsUI rather than the photo picker.

## #480 send a contact card from the attach sheet (2026-11-15)

Reporter: sharing someone's number meant typing it out. The app had no way to
hand over a contact.

- `ContactShare` builds a vCard 3.0 block (`FN`, `N`, `TEL;TYPE=CELL`) and reads
  the name and first number behind a contact uri.
- The card travels as the **message body**, not as a `text/vcard` MMS part: a
  part the recipient's app ignores leaves an empty bubble, while a `BEGIN:VCARD`
  block is offered for saving by every messaging app that reads cards and still
  reads as a card everywhere else.
- The attach sheet's "Contact" row opens the platform contact picker
  (`PickContact`), so no contacts permission of its own is needed.
- JUnit: `ContactShareTest` (the vCard body, the number guard, the read path).
- `scripts/test-contact-card.sh` — 3/3 on `emulator-5558`: the sheet lists
  "Contact", the picker opens, and picking the demo contact "Alex" puts a
  `BEGIN:VCARD … FN:Alex … TEL;TYPE=CELL:+…  END:VCARD` bubble in the chat.

## #479 share a location from the attach sheet (2026-11-15)

Reporter: there was no way to send where you are.

- `LocationShare` writes a `geo:` link (6 decimals, about 10 cm) and refuses to
  touch the network: a pinned map picture would not survive forwarding and
  would cost an MMS.
- `LocationDialog` is a text field first and a button second — the link is what
  gets sent, and the person can see and correct it. "Use my location" fills it
  from the last fix the device already holds rather than waking GPS for a single
  text; with no fix the field stays empty and the hint says what to do.
- The attach sheet's "Location" row opens that dialog.
- JUnit: `LocationShareTest` (geo formatting, the label encoding, the URL-safe
  separators), plus the dialog's permission and send path.
- `scripts/test-location-attach.sh` — 3/3 on `emulator-5558`, one step skipped
  with its reason: the emulator has no GPS fix, so "Use my location" correctly
  leaves the field empty (`geo fix` injects only into live listeners, and this
  design deliberately registers none); the script then proves the path every
  share takes — a typed `geo:` link is sent into the chat.

## #477 show progress while a picture message downloads (2026-11-15)

Reporter: a slow picture message was indistinguishable from a lost one.

- `MmsDownloadNotice` posts one indeterminate notice per announced message
  ("Downloading message" / "Your carrier is fetching it") on a low-importance,
  silent, non-badging channel, keyed on the row id so two arriving at once both
  show.
- `MmsDownloader.request` posts it once the platform accepts the transfer;
  `MmsDownloadReceiver` cancels it the moment the result lands, before the
  import runs — so it disappears on success and on failure alike.
- Indeterminate on purpose: `downloadMultimediaMessage` hands the job to the
  carrier, which reports only at the end, so there is no byte count to show.
- JUnit: `MmsDownloadNoticeTest` (id derivation from `content://mms/<id>`, the
  per-row offset, the negative/missing cases).
- `scripts/test-mms-download-notice.sh` — 3/3 on `emulator-5558`: seeds a
  pending inbound MMS pointed at a host that never answers, sees the notice as a
  live record in `dumpsys notification`, then delivers the transfer result and
  sees the record gone. The completion broadcast goes out as root because the
  receiver is not exported and `am broadcast` from the shell uid is dropped
  silently (result=0, nothing received).

## #476 mark one-time-code notifications as sensitive (2026-11-15)

Reporter: an OTP in a text was readable by any notification listener.

- `OtpNotificationPolicy` decides whether a body carries a code using
  `OtpDetector` — the same pattern the app already highlights for tap-to-copy,
  so the two cannot disagree — and redacts the digits for the public version.
- `SmsSupport`'s notification path marks such a message
  `VISIBILITY_PRIVATE` with the redacted public version: the lock screen still
  says "Your code is 000000, do not share it" (sender, purpose, and no code),
  and the app itself shows the real text. `setSensitive` has no `NotificationCompat`
  equivalent, so private-plus-redacted is what Android 16's SMS OTP protection
  actually reads.
- Only the code is redacted, not the sender's wording, so the notification stays
  useful.
- JUnit: `OtpNotificationPolicyTest` (detection, redaction, plain texts left
  alone, blank input).
- `scripts/test-otp-notification.sh` — 2/2 on `emulator-5558`: a texted code is
  marked, an ordinary text is not. The script's logcat pattern had been written
  with a space where logcat prints `OtpNotification: sensitive=…`, so it waited
  the full two minutes and reported a false failure; it now filters the tag and
  finishes in about three seconds.

## #461 a video MMS arrives as a clip (2026-11-14)

Reporter: "download MMS image … download video". A clip-only MMS was stored as
one message row reading "[MMS: 1 additional/unsupported attachment(s) not
displayed]": `MmsSupport.content()` kept only `image/*` parts, the part index
used the same test, and `mediaKind` had no video case. Nothing played, and the
file could not be saved at all.

- `MmsSupport.isVideo` (mp4, 3gpp, 3gpp2, webm, x-matroska, quicktime),
  `Content.videoIds`, and `mediaRows()` now carry clips beside pictures; the
  "unsupported attachments" notice counts only what is still unshowable (a
  document, another app's voice note). `mediaKind` maps a clip to "video", so an
  outgoing clip keeps its own bubble instead of becoming a plain file.
- `MmsProviderReader` imports a video part and no longer skips a video-only MMS
  (it used to require an image part or a caption).
- `VideoBubble` draws the clip's first frame through `MediaMetadataRetriever`
  with a play badge; tapping opens `VideoPlayerDialog`, a platform `VideoView`
  (no new dependency) with Save and Close. Save writes through the shared
  attachment path into Movies/Messages via `DownloadsStore.writeVideo`.
- Selecting a clip reads "Save video" (`SelectionToolbar.saveLabelRes(count,
  hasVideo)`), and the four new strings are in all 14 locales.
- JUnit: `MmsSupportTest` (video-only, picture+clip, unsupported-only notice,
  mime mapping, saved extensions) and `SelectionToolbarTest` (save label).
  Full suite 1405 green.
- `scripts/test-mms-video.sh` — 11/11 on `emulator-5558`: a provider fixture
  proves the import keeps a video row with no notice, then a real ffmpeg clip in
  the app's files proves the bubble, the player and Save to Movies/Messages.
  Red-green verified: the pre-change build fails at "no video row was imported".

## #460 zoom and save in the picture viewer (2026-11-14)

Reporter: "zoom and download MMS image". The full-screen viewer was a fixed
fit-to-screen picture with one Close control: a screenshot or a photographed
document could not be read, and the only way to keep the picture was to back
out and use the selection toolbar's "Save image".

- `ViewerZoom` holds the gesture maths as plain floats: 1x..5x, a double tap
  toggling fit and 2.5x, pan limited to the picture's own overhang (so a fitted
  picture cannot be nudged off centre), and a pinch anchored on the fingers.
- `ImagePreview` drives a `graphicsLayer` transform rather than re-laying out.
  Taps are decided inside the viewer: with `onDoubleTap` registered, the parent
  backdrop's `clickable` fired on the first tap of a double tap and closed the
  viewer, so `onTap` dismisses now and the two-tap gesture reaches the zoom.
- A Save control (Download glyph) sits beside Close in the existing round
  buttons and calls `saveMessageImage`, the same path the toolbar uses, so no
  new strings or locales were needed.
- Taps carry the message row instead of its URI (`onImageTap: (Message) -> Unit`,
  `AlbumGrid(messages = ...)`), so Save on the third picture of an album writes
  that picture rather than the bubble's first.
- JUnit: `ViewerZoomTest` (9 cases) and `ImagePreviewWiringTest` (row state,
  pinch/double-tap wiring, save wiring). Full suite 1399 green.
- `scripts/test-image-viewer.sh` seeds one picture message from the device's own
  screenshot (no provider fixture, no root) and asserts Save/Close presence, a
  double tap zooming to 2.5x and back, a single tap still dismissing, and the
  file MediaStore actually wrote.

## #449 Deleted conversations came back after a restart (2026-11-12)

Reporter: "just delete a conversation, reboot or force close the app, and you
will see it is there still".

The sync treats any provider row missing from `message_provider_ids` as never
imported. Received SMS, sent SMS and imported MMS recorded only
`messages.sys_id`, so once that linkage row was absent (the normal state after
the app is killed for longer than the 120 s body-match window) a restart read
those rows as pending: the re-insert failed on the unique index, and the
address still went through `getOrCreateConversationBlocking`, which un-trashes
a deleted thread. The provider purge had the same blind spot, so a permanent
delete left the row behind to be imported again.

Fixes:

- `linkStoredProviderIds()` backfills `message_provider_ids` from
  `messages.sys_id>0` at the start of every sync, before the pending set is
  read. A row the app already stores can no longer read as new traffic.
- The MMS import links the provider row it consumed, so a permanent delete can
  purge it.
- `purgeProviderMessages` also collects `messages.sys_id`, and the hard-delete
  paths drop the conversation's linkage rows.

Tests: `DeletedConversationRestartTest` (4 assertions, all red on the pre-fix
tree) and `test-delete-survives-restart.sh` (7/0; red-green verified — the
pre-fix build un-trashes the row and puts it back on the home list after the
force-stop).

## #452 Notification actions stayed English in a Persian app (2026-11-12)

Reporter: "Notification actions shows English translations instead of selected
language — all buttons except Delete action", with the app set to Persian.

`SmsSupport.show` built the Reply action, its `RemoteInput` hint and the Mark
as read action from English literals (`"Reply"`, `"Mark as read"`), so
`getString` never ran and only Delete — already `R.string.notif_action_delete`
— followed the app's language. The labels are now `R.string.notif_action_reply`
and `R.string.notif_action_mark_read`, defined in the base file and in all 13
locales.

Tests: `NotificationActionLabelsTest` (5 assertions: the two resources are
wired, no literal is left, every shipped locale defines and translates all
three labels) and `test-notification-action-labels.sh` (7/0; red-green verified
— the pre-fix build posts `"Reply"` / `"Mark as read"` under a Persian
configuration while Delete stays Persian).

## CodeQL unread locals from Kotlin `data object` (2026-11-10)

Three open alerts (#508, #499, #497) reported `tmp0_other_with_cast` locals
that no source file declares. They are the `equals` temporaries Kotlin
generates for `data object` declarations: the generated loop reads
`other_with_cast` once per constructor property, and a data object has none.
CodeQL attaches the diagnostic without a source region, so GitHub renders it at
line 1 of the declaring file ([github/codeql#22987](https://github.com/github/codeql/issues/22987),
open upstream since 2026-11-03).

Fix: the ten declarations are now plain `object`s — `AppLockVerdict` (3),
`FitOutcome` (2), `SendReqOutcome` (3), `FitAllOutcome` (2). They are
singletons compared by identity, so the generated `equals`/`hashCode` carried
nothing. `toString` now prints the class name instead of the member name, which
only changes test failure messages.

Tests: `CodeQlDataObjectTest` fails if a `data object` reappears in
`app/src/main` or `mms/src/main`; `test-security-workflow.sh` gained the same
check. Both fail on the pre-fix tree and pass after.

## #441 Bubbles kept a stale photo and ignored Back (2026-11-10)

Reporter on Android 16 (Xiaomi Redmi Note 9 Pro): changing a contact's picture
did not change it in the bubble or its notification, and the Back gesture did
nothing to a bubble — it could only be dismissed by tapping outside it.

Two independent defects:

1. **Stale photo.** Three caches held the picture and none followed a contacts
   edit. `ConversationAvatar` caches the drawn icon for ten minutes,
   `ensureShortcut` returned early whenever the shortcut already existed, and
   the posted notification's large icon is a bitmap fixed at post time. The
   contacts ContentObserver refreshed names only.
2. **Dead Back.** The app opted out of predictive back
   (`android:enableOnBackInvokedCallback="false"`). On Android 16 the system
   reads the gesture through `OnBackInvokedDispatcher`, so an opted-out app in
   an embedded bubble window had no callback to receive it at all. On AOSP 16
   with Back pressed immediately after the bubble launch, the activity also
   stayed resumed with its notification up, so the `"opening"` phase had no
   Back path either.

Fixes:

- The shortcut now stores a fingerprint of what it draws
  (`name|PHOTO|hash` in its extras), and `ensureShortcut` republishes when that
  fingerprint differs — pixels included, so a replaced photo never collides.
- The observer's debounced refresh now also invalidates `ConversationAvatar`,
  re-publishes every conversation shortcut, and reposts unread notifications
  (`NotificationHelper.refreshContactAvatars`).
- Diagnostics gained `Bubble icons: <id> <signature>` so a photo edit is
  readable from the Advanced settings text instead of from a masked pixel.
- The app opts into predictive back. Every back exit is a Compose
  `BackHandler`, so the dispatcher path covers them.
- The `"opening"` route now answers through `bubbleBackAction`, and
  `onDestroy` releases the bubble's notification even when the conversation id
  has not resolved yet (`bubbleLaunchAddress` fallback).

Tests:

- Unit `BubbleContactRefreshTest` (4) pins the fingerprint and all three
  refresh steps; `BubbleBackTest` gained 3 (manifest opt-in, the opening
  branch, the finish-time release). `testDebugUnitTest` green.
- `scripts/test-441-bubble-photo-back.sh` (14): on the fix 14/0 on both
  `emulator-5558` (API 31) and `emulator-5556` (API 36); on a stashed pre-fix
  build 8/6 — no fingerprint on the shortcut, no republish after the photo
  edit, avatar cache still serving the monogram, and the manifest still opted
  out.
- `scripts/test-notification-bubbles.sh`: 20/0 on the fix. `test-back-nav.sh`
  and `test-back-stack.sh` could not run on this AVD: `uiautomator dump` is
  SIGKILLed (exit 137) and both scripts grep `topResumedActivity`, which
  AOSP 12 names `mResumedActivity`. The guard and double-back-exit were
  instead checked by hand via `dumpsys activity activities` (single Back kept
  `MainActivity` resumed, double Back reached the launcher).
- Manual end-to-end on `emulator-5558` (2026-11-10): a photo added through the
  Contacts editor (Change photo → Choose photo → crop → SAVE → SAVE) saved
  against the contact (`photo_uri=content://com.android.contacts/contacts/277/photo`);
  the running app published `Photo Probe|PHOTO|a8013f06}` and logged
  `BubbleIcon: … source=PHOTO`. Replacing the photo with the app still running
  republished `Photo Probe|PHOTO|a2e92e01}`
  (`NotificationBubble: shortcut conversation_163 icon=…`), so a PHOTO→PHOTO
  edit is followed too.
- Re-run on 2026-11-10 after removing the manual test data:
  `testDebugUnitTest` 1314/0; `test-441-bubble-photo-back.sh` 14/0 on
  `emulator-5558` (conversation 164, `AVATAR|7d131503` → `PHOTO|c34d7601`).
- Shortcut publishing is rate limited (10/day). The script calls
  `cmd shortcut reset-throttling` before its assertions.

### #441 follow-up: Back now collapses the expanded bubble (2026-11-10)

Reporter: *"the back gesture is still not collapsing the bubble (when close
with back disabled, that close with back switch works fine)"* — with **Close
bubble with Back OFF**, Back should collapse the expanded bubble back to its
floating icon instead of doing nothing.

Third defect: the app was consuming Back even when the setting said not to.
`bubbleBackAction` returned `STAY`, and a `STAY`-answering handler still counts
as handled, so SystemUI never saw the press. But from Android 12 the platform
already collapses an expanded bubble when Back reaches the root of its task:
`TaskViewTaskController.setInterceptBackPressedOnTaskRoot` →
`BubbleTaskViewHelper.onBackPressedOnTaskRoot` → `BubbleExpandedView` →
`BubbleStackView.onBackPressed()` → `mBubbleData.setExpanded(false)`. The app
answering the gesture was what made it dead. (API 30 has no such interception:
an unhandled Back finishes the chat and the task removal dismisses the bubble,
which is why the setting "off" used to mean nothing.)

Fixes:

- `bubbleBackHandled(bubbleMode, backClosesBubble, sdk)` — the app answers Back
  inside a bubble only when the setting is on, or below API 31 where leaving it
  unhandled would close the bubble.
- `ChatScreen` takes `backHandled` and gates its leave-chat handler with it;
  both `ConversationsScreen` variants take the same flag and gate all four of
  their handlers. The real culprit in testing was the list: it stays composed
  behind the chat, so its fallback handler swallowed Back the moment the chat
  declined it.
- The outer `MainActivity` handler no longer answers `"opening"` in a bubble
  when the setting is off, so an early Back reaches the platform too.
- `settings_bubble_back_closes_subtitle` is now "Off: Back leaves the bubble
  open" in all 14 locales — true on every API level, unlike the old "returns to
  the chat list".

Tests:

- Unit: `BubbleBackTest` gained `backIsLeftToThePlatformSoItCanCollapseTheBubble`
  (sdk 31/36 off → unhandled, sdk 30 off → handled, setting on and non-bubble →
  handled) and `theChatLetsThePlatformCollapseTheBubble` (the `backHandled`
  wiring plus no ungated list handler). `testDebugUnitTest` 1316/0.
- `test-441-bubble-photo-back.sh` 13/0 on `emulator-5558`, and 12/1 with
  `bubbleBackHandled` forced to `true` (the new "Back reached the platform"
  assertion is the red one). With the setting off it now also asserts the
  activity is not resumed after Back.
- Real bubble on `emulator-5558` (final build), setting off: expanded
  (`BubbleChatActivity` resumed) → Back → launcher resumed, notification count
  1, Bubbles window touchable region back to the collapsed icon
  `(-41,363,190,594)`.
- Real bubble, setting on: expanded → Back → launcher resumed, notification
  count 0, no Bubbles window — close still wins when asked for.

### #441 follow-up: the bubble's back arrow opens the list (2026-11-10)

With Back left to the platform the toolbar arrow had no route (`STAY` meant
"do nothing"), which is a dead control. It now opens the conversation list in
the same bubble window: `ChatScreen.openConversationList()` saves the draft and
calls `onOpenConversationList` when the bubble owns no Back, otherwise the old
`onBack()`. `MainActivity` passes the callback only for
`bubbleMode && !bubbleBackCloses`. Sub-screens keep using `onBack()`, so their
arrow still returns to the chat.

The outer dispatcher is now enabled only when `bubbleBackHandled`, so Back on
the list in a platform-owned bubble reaches SystemUI (collapse) instead of
being consumed by the `"list"` no-op; on API 30 it returns to the chat.

Tests:

- Unit: `BubbleBackTest.theBackArrowOpensTheListInAPlatformOwnedBubble` pins the
  callback, the arrow wiring and the list branch. `testDebugUnitTest` 1317/0.
- `test-441-bubble-photo-back.sh` 15/0 on `emulator-5558`: the new section taps
  the dumped `Back` node and asserts `text="Messages"`. With the
  `onOpenConversationList` wiring removed and the APK rebuilt/reinstalled it is
  14/1, failing on "the back arrow did not open the conversation list".
- The emulator now boots with `-gpu swangle`; `swiftshader_indirect` kept
  wedging the guest graphics stack, and `-gpu host` segfaults on this host.
  `AGENTS.md` records the change.

### #441 follow-up: choosing a chat in the bubble's list kept the bubble (2026-11-10)

Reporter: send a message, press Back, reopen the conversation from the floating
bubble, and the bubble "crashed" — it vanished and dropped to the launcher with
no crash dialog.

Root cause: the conversation list's `onOpenConversation` in `MainActivity`
called `NotificationHelper.retireBubbleForFullChat` unconditionally. That is
correct for a full-screen open (the live bubble would duplicate the chat), but
the arrow now renders the same list **inside** the bubble, so retiring it
called `BubbleHost.leave` and cancelled the notification that hosts the bubble.
Cancelling the notification removes the bubble from SystemUI — a vanish with no
FC and nothing in the crash buffer.

Fix: the list opens through `retireFullChatBubble(id)`, which skips the retire
when `bubbleMode` is set. Both the new and legacy lists use it. Opening a
conversation full-screen still retires its bubble, and tapping the hosted chat
in the in-bubble list now lands on the chat with the bubble and its
notification intact.

Tests:

- Unit: `BubbleBackTest.tappingAChatInTheBubbleListKeepsTheBubble` pins the
  guarded helper and both call sites;
  `NotificationBubbleFullChatRetireTest.openingTheListThreadRetiresItsBubbleInBothUis`
  now expects the guarded path. `testDebugUnitTest` 1318/0.
- `test-441-bubble-photo-back.sh` 18/0 on `emulator-5558` and on
  `emulator-5556` (Android 16). New section: post a notification, open the
  bubble window, arrow to the list, tap the row, assert the notification
  survives and the window stays. With the guard removed, rebuilt and
  reinstalled it is 17/1, failing on "opening a chat from the in-bubble list
  cancelled the bubble's notification".
- Real SystemUI bubble on `emulator-5556`: SMS → icon → arrow → list → tap the
  conversation → `BubbleChatActivity` still resumed, notification count 1,
  crash buffer empty; Back collapsed to the launcher with the icon still
  present, and tapping the icon reopened the chat.

## #405 A chat revived from the Trash goes back to the Inbox (2026-11-08)

Reporter: the conversation with "Kami 0910" was moved to the Trash, the Trash
was emptied, and afterwards new messages from that number only showed in the
notification shade, never in the Inbox; a sent reply was invisible in the main
list too; the number was not on the Blacklist.

Root cause: `archived` is a folder flag that outlived every revive path. A chat
that was archived, then emptied and trashed (leaving it trashes an emptied chat)
kept `archived=1` when `restoreFromTrashSuspend` or the inbound
`getOrCreateConversationBlocking` restore branch cleared only `deleted_at`. The
Inbox and its search drop archived rows, so messages, notifications and sends
kept working while the conversation stayed invisible. Reproduced on the AVD:
conversation with `deleted_at=0, archived=1`, notification posted, zero hits on
the home list.

- All three revive paths now clear `archived` with `deleted_at`:
  `restoreFromTrashSuspend`, the inbound/new-chat restore branch, and the
  backup-import un-trash (an imported trashed chat lands in the Inbox).
  Sending in an archived (not trashed) chat still leaves it archived.
- Unit: `TrashRestoreClearsArchiveTest` anchors the three SQL/ContentValues
  sites; full `testDebugUnitTest` green.
- `scripts/test-trash-restore-archive.sh` (9): 9/0 on the fix; 5/4 on the
  pre-fix build, failing on "Restore left deleted_at=0 archived=1" and
  "inbound left deleted_at=0 archived=1" (plus the two missing-from-Inbox
  assertions). Restore target is picked by the row that carries the number, not
  the first Restore icon, because the Trash lists older rows too. The restored
  chat's Inbox check is a search, not a scroll: emptied chats have timestamp 0
  and sort to the very bottom of a long list.
- `scripts/test-trash.sh`: ALL PASSED. `test-empty-chat-removal.sh` (1/10) and
  `test-archive-undo.sh` fail identically on a stashed pre-fix build (stale
  `Delete` label vs the current "Move to trash" selection bar, and the FAB
  matched as a row) — pre-existing, not from this change.

## #354 Back inside a bubble stays on the chat (2026-11-08)

Reporter follow-up: with "Close bubble with Back" off (the default), Back at the
chat root in a bubble ran `navRoute = "list"` — the bubble stayed up but showed
the app's whole conversation list inside it. Android's bubbles guide says a
bubble represents one conversation, so the list does not belong there.

- `BubbleBack` gains `STAY`; `bubbleBackAction()` returns it for a bubble with
  the setting off. `MainActivity`'s Back path is now a three-way `when`:
  `FINISH` closes the bubble, `SHOW_LIST` leaves for the list only outside a
  bubble, `STAY` leaves the chat in place. The setting-on path is unchanged.
- Unit: `BubbleBackTest` pins the STAY mapping and the source branches; full
  `testDebugUnitTest` green.
- `scripts/test-notification-bubbles.sh` (20): 20/0 on the fix; 19/1 on the
  pre-fix build, failing first on "Back navigated to the conversation list
  inside the bubble". The list's "Start chat" action is the landmark; the
  message text alone is not, because the list row shows it as a snippet.
- `scripts/test-bubble-foreground.sh` (11): 11/0 — the real-bubble path still
  opens in its own task and keeps the notification after Back.

## The notification row says it also opens a page (2026-11-07)

Reporter follow-up on #421: the merged "Notification profile" row behaved
right, but looked identical to the Bubbles switch beside it, so nothing said
the row also drills into Android's page — and while the switch was off it
genuinely did nothing. Android Settings marks that shape with a chevron and a
hairline before the switch; the screenshot in the report is exactly that.

- `DetailCardRow` takes `drillIn: Boolean = false`, defaulting off so
  switch-only rows are unchanged. When set it draws
  `Icons.AutoMirrored.Rounded.KeyboardArrowRight` and a 1dp `outlineVariant`
  hairline before the trailing control.
- The notification row passes `drillIn = channelOn` — the same boolean that
  gates its `onClick`, so the chevron appears only while there is a page to
  open. The chevron is decorative (`contentDescription = null`); the row's own
  label is the accessible name.
- Unit: `ContactDetailsDrillInTest` (4) pins the default-off flag, the
  chevron/hairline inside `if (drillIn)`, the `drillIn = channelOn` wiring,
  and that the Bubbles row does not claim a drill-in. Full suite green.
- `scripts/test-notification-channels.sh` (25): reads the label's trailing
  edge from the layout dump — 80dp from the right with the switch off, 123dp
  with it on, back to 80dp after switching off. 24/1 on a build with
  `drillIn = false` (fails on "no drill-in affordance with the channel on"),
  25/0 after.
- `scripts/test-contact-details.sh`: its "reached the details screen" anchor
  still looked for `text="Notifications"`, gone since the #421 merge. It now
  looks for `Notification profile` — 8/0. The stale anchor, not this change,
  was the failure.

## Undoing an archive must not scroll the inbox (2026-11-07)

Reported with screenshots: an unread chat three rows down was archived and the
snackbar's Undo tapped. The inbox jumped so that chat sat at the top of the
screen and the two newer chats above it were scrolled off. Restoring a chat —
Undo, unarchive, Trash restore — re-enters the list, and the "reveal a new
unread" effect read a missing previous entry as `0`, so the old count looked
like a freshly received message and the effect scrolled to that row.

- `ConversationList.newlyUnread(displayed, previous)` returns a chat only when
  its unread count grew for a chat that was already in the previous emission.
  `ConversationsScreen` uses it instead of the inlined `?: 0` comparison.
- Unit: `ConversationListTest` gains three cases (a returning chat is not
  fresh, a grown count is, an unchanged count is not). Full suite 1313 green.
- `scripts/test-undo-archive-scroll.sh`: seeds 14 chats with an unread third
  from the top, archives it from the long-press sheet, taps Undo, and asserts
  the two newer chats are still on screen. 3/1 on the pre-fix build (fails on
  the scroll assertion), 4/0 after.
## #421 one row for a chat's notification settings (2026-11-05)

Reporter follow-up on #339: the "Notifications" switch read as a master switch
for alerts, while it actually meant "this chat has its own channel". The switch
and the row into Android's page are now one row.

- `ContactDetailsScreen` shows a single **Notification profile** row: the
  switch creates or deletes the chat's channel, and the label opens Android's
  page for it only while the switch is on — before that there is no page.
- The unused `contact_notifications` string is gone from `values/` and all 13
  locales; the row's key is now `contact_notification_profile`, translated in
  all of them.
- JUnit: `NotificationChannelWiringTest` pins the merged row and the
  `onClick = if (channelOn)` gate; `ContactDetailsWiringTest` anchors moved to
  the remaining string. Full suite 1299 green.
- `scripts/test-notification-channels.sh` (22): 22/0 on the fix; 16/6 on the
  pre-fix build, failing first on "chat details has no Notification profile
  row".

## #323 user-chosen SIM names (2026-11-05)

A SIM renamed in Android settings ("private", "work") showed only "SIM n" in
the chat, because message bubbles rendered the slot and the pickers preferred
the carrier.

- `SubscriptionInfo.displayName` is the user's name when set, but Android
  echoes `carrierName` when it is not. `SimLabels.userName()` therefore treats
  the display name as a real choice only when it differs from the carrier.
- Renamed SIMs now appear as the name in the settings row/picker
  (`Work (SIM 2)`), the 3-dot menu and switch toast (`SIM 2 · Work`), and the
  sent-bubble meta line (`· Work`). Un-renamed SIMs keep `· SIM 1` / `SIM 1`,
  so devices that never renamed a SIM render exactly as before.
- The formatting decision lives once in `ui/SimLabelText.kt`; `ChatScreen`
  resolves the `SimCard` for each message/scheduled row and passes it down.
- Unit: `SimLabelsTest` (11) with new display-name cases; full
  `testDebugUnitTest` green.
- `scripts/test-323-sim-name.sh` (4): the fake dual-SIM fixture's second SIM
  has a display name ("Vodafone UK") different from its carrier, standing in
  for a rename. Asserts the settings picker and the bubble meta line. Fails 3
  assertions on a build with name resolution disabled; 4/4 after.
- `test-fake-dual-sim.sh` expectations updated to "Vodafone UK (SIM 2)" —
  7/7. `test-backup-sim-coil.sh` menu expectation updated likewise (not run:
  uiautomator entered its "already registered" state on this AVD).
- `test-scheduled-in-chat.sh`: the SIM-label assertion is back to passing
  ("· SIM 1"). Its "in 2h" countdown assertion is independently flaky —
  `ScheduledCountdown.format` floors, so a row seeded 2h out renders
  "1h 59m" by the time the chat opens. Pre-existing, not from this change.
- Screenshot: `/tmp/opencode/messages-tests/issue-323-chat-final.png` shows
  `7:47 PM • SMS • Vodafone UK` under the sent bubble.

## #354 a locked phone threw away the open conversation (2026-11-05)

Reporter follow-up: with App lock on, opening a conversation (in the app or in a
bubble), locking the phone and unlocking it came back to a blank conversation
with no name and no messages.

- Cause: `chatId` was `remember`ed inside `MainActivity`'s gated content. Screen
  off ends the unlocked session, and the gate re-arms on `ON_RESUME`, so that
  content stops composing and its `remember` state is dropped. `navRoute` is an
  activity field and stayed `"chat"`, so the unlocked window composed
  `ChatScreen(-1)`: chat chrome, no title, no messages. Introduced by `a5ef231`
  (the re-arm itself); first shipped in v1.0.31.
- Fix: `chatId` moved to an activity-scoped `mutableStateOf`, beside
  `navRoute`/`pendingOpenAddress`.
- JUnit: `AppLockGateTest.theOpenChatIsHeldOutsideTheGatedContent` requires the
  declaration before the gate's `return@setContent`. Full suite green.
- `test-354-applock-chat-survives.sh` (new, 6 assertions): a full-screen chat
  and a bubble, each opened, screen off, then keyguard and app gate answered —
  the seeded message must still be on screen. Before the fix: 4 pass / 2 fail
  (both "came back blank"). After: 6/6. The check requires the `uiautomator`
  dump to succeed; `layout_has` keeps grepping the last dump when a dump fails,
  which read a stale pre-lock screen as a pass. The script sets and clears its
  own PIN — `locksettings verify` succeeds vacuously with no credential, so
  `get-disabled` is what tells "none" apart from "set".
- Unrelated and left alone: `test-app-lock-verification.sh` still hops into
  "Advanced settings" for the App lock row, which the redesigned Settings screen
  moved to the main list.

## CodeQL scans failed on a split action version (2026-11-05)

The v1.0.31 release run's `CodeQL (Kotlin/Java)` job failed, and so had every
scheduled Security Scan since 2026-10-19.

- Cause: `analyze` and `upload-sarif` were bumped to `v4.39.1`, but `init`
  stayed on `v4.38.2`. `analyze` reads the config file `init` wrote and refuses
  to run when the versions differ: "Loaded a configuration file for version
  '4.38.2', but running version '4.39.1'". The checkout and the CodeQL database
  build both succeeded; only the analyze post-action failed.
- Fix: pin `init` to the same commit as the other two steps, and group
  `github/codeql-action*` in `dependabot.yml` so the next bump cannot split.
- JUnit: `SecurityWorkflowTest` (3 cases) reads every workflow and requires one
  CodeQL action commit per file. Full suite green.
- `scripts/test-security-workflow.sh` (5): 2 fail pre-fix (the mixed pins and
  the JUnit case), 5/5 after. Static assertions; no UI driving.

## #364 composer: WhatsApp's swap, no guide, no lock, a cancel bubble (2026-11-10)

The maintainer asked for the record/send swap to behave like WhatsApp, then for
two of #364's own additions to go: the first-run "Send a voice message" card and
the swipe-up-to-lock hands-free recording. The slide-to-cancel bar then gained
the bubble the brief asked for.

- **One circle, two glyphs.** `ComposerButton` is the single decision point:
  `modeFor(micMode)` picks Record/Send, `glyphFor` picks the wave or the send
  arrow, and `usesAccentFill` says only a running note leaves `primary`. The
  disc no longer borrows `inputPill`, so the button used to change shape *and*
  colour as it swapped. `ComposerSwap` holds the morph constants: a 90° turn, a
  0.5 pinch, damping 0.55, stiffness 1500.
- **The swap is glyph-only.** `AnimatedContent` on `ComposerGlyph` rotates the
  incoming glyph from −90° and the outgoing to +90° while both pinch, so the
  disc stays put and only the drawing turns. `ChatScreen` logs the resolved
  values under `VoiceButton` (`fill=#… ink=#… pill=#… accent=#… mode=… glyph=…
  recording=…`), which is what the device script asserts.
- **Guide removed.** `VoiceGuide.kt`, its previews and `VoiceGuideTest` are
  gone, along with the `voiceGuideSeen` flag in `SettingsStore`; the seven
  guide/lock strings were dropped from all 14 `values*/strings_chat.xml`.
- **Lock removed.** `VoiceArm.LOCK`, `VoiceBarMode.LOCK`, `VoiceLockTab`, the
  dwell constants, the stalk, the pulsing dot, the clickable bin and the
  locked-send path are all gone. The gesture reads horizontal travel only, so
  an upward drift neither arms nor locks anything.
- **Cancel bubble.** The bin, chevron and hint sit in a rounded bubble that pops
  in from 0.72 on a spring, follows the pull, stretches 10% wide and gives 6%
  vertically (`VoiceBar.bubbleProgress/bubbleScaleX/bubbleScaleY`), and
  cross-fades to `errorContainer`/`onErrorContainer` at the arm. The pull is
  read in the `graphicsLayer` pass, so a drag still costs no recomposition; the
  peak pull is logged as `VoiceBubble: peak=… armed=…` for the script.
- JUnit: `ComposerButtonTest` new; `ComposerRecordButtonTest`,
  `ComposerShapeTest`, `ScheduleHoldAnimationTest`, `VoiceBarTest` and
  `VoiceGestureTest` rewritten to the one-circle/two-arm contract. Full suite
  1317 green.
- `scripts/test-composer-swap.sh` (13) is new: fresh install, no guide, idle
  Record/Wave accent disc, typing swaps to Send without recolouring or moving
  its column, clearing swaps back. 13/0 on the new build; 7 failed on the
  pre-change APK.
- `scripts/test-voice-message.sh` (44) no longer seeds a guide or asserts a lock
  stalk; it asserts there is none, pins the palette from the `VoiceButton` log,
  and checks an unslid send leaves the bubble at rest (`peak=0.00`) while a
  slide reaches the arm (`peak=1.00 armed=true`). 44/0.
- The three "Voice messages/Voice playback/Voice waveform" report lines belonged
  to the unmerged `feat/364-voice-messages` branch; those assertions now check
  this branch's real Diagnostics output (format, cap, size, content URI).

## #363 Gregorian companion row in Message details (2026-11-05)

Reporter follow-up on #363: instead of a full secondary-calendar system, the
message details dialog should name the Gregorian date when the user's dates
render in a local calendar.

- `gregorianCompanion()` in `CalendarDates.kt` returns the instant's Gregorian
  date, or null when the resolved calendar already is Gregorian. Resolution
  goes through `CalendarSystem.resolve`, so Automatic-on-English and an
  explicit Gregorian pick both skip the row. The clock is not repeated — it
  reads the same in every calendar and stays in the `Sent` row.
- `MessageDetailsDialog` adds a `Gregorian date` row right after `Sent`; the
  new `message_detail_gregorian` string ships in all 13 locales.
- JUnit: `CalendarDatesTest` gains four cases (skipped for Gregorian and for
  Automatic on English, present for Jalali, date-only, Gregorian/DayWithYear/
  zone passed through). Full suite 1261 green.
- `scripts/test-363-gregorian-companion.sh` (8): seeds a fixed
  2026-10-26T12:00Z message, edits the calendar preference with the app
  force-stopped, and opens the details dialog. 8/0 on the fix; 6/2 on the
  pre-fix build (missing companion row and value).

## #408 live-drag background follow-up (2026-11-04)

Reporter follow-up: while a row was still being swiped, the background showed
the **other** action's colour and icon, and the icon sat at the gesture's start
edge where the row covered it. The completed swipe was already correct.

- Cause: `SwipeToDismissBoxState.dismissDirection` classifies the live drag by
  the raw offset sign, so it stays physical in RTL. The background passed it
  through `travelsRight(isRtl)`, which is only for *settled* `currentValue`, and
  placed the icon with logical `CenterStart`/`CenterEnd`, both of which mirror
  in RTL. A leftward drag therefore drew "Mark as read" under the row on the
  left; the right action was hidden at the start edge.
- Fix: `dragSwipeAction()` and `dragRevealedSide()` in `SettingsLayout.kt` read
  the drag physically, the icon is aligned from the physical uncovered side,
  and the settle path now goes through `settledSwipeAction()`.
- JUnit: `RtlSwipeMappingTest` grew three cases (physical live drag, uncovered
  side, drag and settle agreeing on one gesture). Full suite green.
- `scripts/test-rtl-swipe-background.sh` (8): holds a real touch down, reads the
  icon label and x from a dump taken **while the row is still displaced**, and
  asserts Archive on the physical right for a leftward drag / "Mark as read" on
  the physical left for a rightward drag. 8/0 on the fix; 6 failures on the
  pre-fix build (the icon is absent from the tree because it is under the row).
  Labels are resolved from the app's own resources for the device locale.
- Observation gotcha: `uiautomator dump` cannot run during `adb shell input
  swipe` — the pointer keeps moving, the wait for idle never ends, and the
  dump is killed (rc 137) leaving `UiAutomationService ... already registered!`
  for every later dump until a reboot. The script injects raw `sendevent`s
  (DOWN, ten MOVEs, then stop) so the UI goes idle with the row still displaced.

## #408 and #406 verified against GM/Fossify and fixed (2026-11-04)

Compared on `emulator-5558` with Google Messages 2026.x and Fossify Messages,
device locale `fa-IR`/`he-IL` (RTL) and `en-US`.

**#408 (RTL layout)**

- Swipe actions ran the mirrored action. Compose's `StartToEnd`/`EndToStart`
  are layout-relative; the settings' "Swipe left/right" are physical. In RTL a
  leftward finger settles on `StartToEnd` and ran the action configured for the
  right. `SwipeToDismissBoxValue.travelsRight(isRtl)` now maps settle values to
  physical directions for both the enable flags and the action, and
  `SwipeActionPreview` uses the same physical side instead of logical Start/End
  (it previously advertised the mirrored action).
- The long-press reaction bar was placed from `isMe` alone, so in RTL its first
  three emoji were drawn off the left edge. Now `reactionBarX(isMe, isRtl, …)`
  keeps the bar inside the bubble's own edge in every combination.
- The Start-chat pill lost its 16dp end inset whenever the label was squeezed:
  a spacer collapses to zero under the width animation. It is now
  `padding(horizontal = 16.dp)`, which leaves exactly the 24dp icon collapsed.
- Checked and already matched GM: selection-toolbar order, the mirrored forward
  icon (`AutoMirrored`), and the archive block's edge behaviour.

**#406 (history/search)**

- `AUTO_CAP = 400` dead-ended scrolling in any longer thread. Removed: the pager
  grows by `AUTO_CHUNK` (40) until `totalCount`, and a `CircularProgressIndicator`
  sits at the top while a page is in flight.
- A search hit below the window now loads one direct page
  (`searchPageLimit` = newer rows + 60 context) instead of walking 200-row steps
  behind the scroll-up settling delay.
- Two cancellation races surfaced while testing. Assigning `pageLimit` inside
  the keyed `LaunchedEffect` relaunched and cancelled the run before its anchor
  restore and `loadingEarlier = false` (stuck spinner, no further preloads);
  and marking a request handled before the settling delay let a cancelled run
  swallow it. The restore is now a separate effect fed by `PendingLoad`, with a
  2.5 s watchdog, and `handledRequest` is written after the delay.

**Tests**

- JUnit: `RtlSwipeMappingTest` (10), `ReactionBarPlacementTest` (6),
  `ChatPagingTest` (8); full `:app:testDebugUnitTest` green.
- Scripts: `test-rtl-swipe-mirror.sh` 5/0 (4 failures on the pre-fix build),
  `test-rtl-reaction-bar.sh` 3/0 (1 failure pre-fix),
  `test-chat-history-paging.sh` 5/0 (4 failures with the old cap/stepping).
  Adjacent behaviour stayed green: `test-in-chat-search.sh` 8/0,
  `test-chat-search-scroll.sh` 6/0, `test-chat-opens-at-bottom.sh` 6/0.
- #405 re-run in its reporter configuration (`he-IL`): dialog 10/0, cards 12/0.
- #339 re-run after the control was folded into one per chat: 21/0. The script
  still looked for the removed "Custom notifications" switch; it now drives the
  Notifications switch through `tap_switch_layout` (the toggle has no
  accessibility node of its own, and the trailing side is physically left in
  RTL) and asserts the "Customize notifications" row that appears with it.

## #406 follow-up: the whole thread loads on open (2026-11-06)

The pager above is gone. Chunked history made scrolling stop at every page and
made a search hit walk toward itself; loading the thread in one query removes
both, and with them the prepend anchor and the spinner race that caused #406 in
the first place.

- `ChatScreen` requests `vm.messages(conversationId)` with no window and keeps
  no paging state: `pageLimit`, `pendingEarlier`, `loadingEarlier`,
  `grownPageLimit`, `PendingLoad`, the scroll-up effects, the watchdog and the
  spinner row are all removed. `Repository.messages()` already defaulted to
  `Int.MAX_VALUE`; it now also logs `ChatLoad ... rows=<n> took=<ms>`, which is
  the script surface for "the whole thread arrived".
- A focused search hit is always a row already, so the search-jump path is gone
  too; opening from the home list still scrolls to the hit.
- `ChatFullHistoryTest` replaces `ChatPagingTest`, `ChatOpenPreloadTest` and
  `ChatPagingFinishTest` (all three deleted with the machinery they covered).
- `test-chat-history-paging.sh` rewritten: 7/0 on the final build, and 4
  failures when temporarily reverted to a 40-row window (the red run).
  `test-chat-open-stability.sh` rewritten: 6/0, asserting one full-size load on
  open and no page request while scrolling to the first message.
- Measured on `emulator-5558` with `ChatLoad`: a 1,500-message thread opens in
  1.20 s (`TotalTime`, query 46 ms); a 20,000-message thread opens in 1.27 s
  (first query 146 ms, re-queries ~80 ms). The open cost does not scale with the
  thread the way the old page-by-page walk did.

## #405 fixed: dialog punctuation stays put, a card number cannot wrap (2026-11-03)

Two complaints from the issue's screenshots, both taken on an **RTL window with
English fallback copy** (the reporter's 1.0.31 predates `values-fa`, so dates are
Persian while the app's own strings are English):

- "Back up without a PIN?" put its "?" at the start of the title, and the body's
  sentence-final "." likewise. The default-SMS prompt did the same with "?app".
- "5022 **29 **** 9227" wrapped mid-card, so the second half appeared on the
  next line.

Root causes:

- Dialog copy painted with plain `Text` inherits the window direction; an
  English sentence in an RTL paragraph moves its trailing neutral punctuation to
  the visual start. Only the mark-read dialog had been treated before, and the
  backup warning had no treatment at all.
- An isolate fixes *order* only: LRI/PDI are formatting characters, not glue, so
  the spaces and hyphens inside a number run stayed ordinary break
  opportunities.

Fix:

- `DialogText` in `Components.kt` paints a string in the direction of its own
  first strong character (the same rule bubbles use) and logs `DialogBidi`.
  Every punctuated AlertDialog title/body in the new and legacy settings UIs,
  About's custom dialogs and `CrashReportDialog` now goes through it.
  `DialogDirectionTest.everyPunctuatedAlertDialogSlotPaintsDirectionally` fails
  the build when a new punctuated slot forgets it.
- `BidiText.isolateNumberRuns` paints a space inside a transformed run as
  U+00A0 and a hyphen as U+2011 — one character for one, so `remap()` and every
  span keep their offsets. `MessageSearch` folds both back, so a query typed
  with ordinary characters still matches a painted bubble.

Verified in the reporter's exact configuration — system locale `he-IL`
(untranslated → English copy, RTL layout) on `emulator-5558`:
`test-dialog-rtl-punctuation.sh` 10/10.

Tests:

- JUnit: `BidiTextTest` (#405 card cannot break; NBSP/U+2011 expectations),
  `MessageSearchTest` (ranges across NBSP), `DialogDirectionTest` (source sweep).
  Full `:app:testDebugUnitTest` green.
- Scripts: `test-bidi-card-numbers.sh` 12/12 (adds the #405 spaced-star card),
  `test-dialog-rtl-punctuation.sh` 10/10 (both UIs + default-SMS prompt + the
  backup warning), and updated expectations in `test-bidi-bank-time.sh`,
  `test-bidi-within-number.sh`, `test-persian-numbers.sh`,
  `test-bidi-persian-amount.sh` — all green.
- Both new script checks were seen failing on a build with the fix reverted
  (card: 8 FAILs, dialog: 2 FAILs), then passing after restoring it.

Script fixes the run exposed: `tap_layout_exact "Save"` (a contains-match hit
the "Save to" row behind the dialog and opened the SAF picker instead of
confirming the PIN), `close_documents_ui` before the backup case, a
`READ_PHONE_STATE` grant (its first-run dialog hid the default-SMS prompt), and
re-granting the runtime permissions after the SMS role is handed to Google
Messages (the system revokes them with the role). `test-bidi-card-numbers.sh`
now fails loudly when `dump_ui` fails instead of asserting against a stale
`ui.xml`.

## #362 fixed properly: the base direction is per line, not per message (2026-11-01)

Second follow-up on the issue, with two more real bodies that still came out
LTR on the 1.0.31 dev build:

```
60374356بنام امید / فرستنده: / +989015000000 / استفاده شده SIM: /
سیم ۱ / ارسال شده: / 18.06 / 11:24 PM
```

```
واريز400,000 / مانده1,165,755 / 050705-19:01 / کارت8217* / bki. ir
```

- **The last-strong rule was the bug.** `BidiText.direction()` decided *one*
  direction for the whole body and let the last strong character override the
  first — the rule the issue itself asked for in October. Both bodies end in
  Latin (`11:24 PM`, `bki. ir`; the space in `bki. ir` also slips past
  `LINK_RUN`), so both bubbles were painted LTR.
- **What GM and Fossify actually do** (verified side by side on
  `emulator-5558`): each *line* is laid out in the direction of its own first
  strong character, and aligned accordingly. In the receipt, `فرستنده:` and
  `سیم ۱` are RTL while `18.06` and `11:24 PM` stay LTR in the same bubble.
  Google Messages `20260827_01_RC03` and Fossify `1.10.2` agree pixel for
  pixel; ours differed on every Persian line.
- **Fix:** bubbles paint with `TextDirection.Content` (the platform's own
  per-paragraph resolution) instead of a direction computed in the app, and
  `BidiText.direction()` / the last-strong override are gone. `BidiText.lines()`
  is the per-line rule (first strong; links, emoji and digits never vote) and
  the isolate transform decides per line: number runs are isolated on RTL
  lines, and in a mixed message every LTR line is pinned as one run so a card
  mask or a timestamp cannot be dragged around by a Persian neighbour. An
  all-LTR message is still left untouched.
- **Masked card star:** `NUMBER_RUN` now swallows trailing `*`, so
  `کارت8217*` keeps the star attached instead of painting `کارت*8217` — the one
  pixel difference left against GM after the direction fix.
- **Assertion surface changed shape:** `BubbleDirection` logs per-line
  `dirs=Rtl,Ltr` and `BubbleBidi` logs `lines=Rtl,Ltr`; `ltrLines` is gone.
  `test-rtl-direction.sh` was rewritten around per-line lists (25 cases),
  including both issue bodies, the leading-amount and bare-domain lines, and
  the two flips the old rule encoded (`Order 48291 تکمیل شد` is now Ltr,
  `سلام OK` now Rtl). It fails **22 of 25** on the pre-fix APK — only the three
  composer cases pass — and 25/0 on the fix.
- **#345 re-verified, not regressed:** `test-bidi-card-numbers.sh` 9/0,
  `test-bidi-bank-time.sh` 7/0, `test-bidi-persian-amount.sh` 7/0,
  `test-bidi-within-number.sh` 5/0, `test-dialog-rtl-punctuation.sh` 6/0, and
  the whole unit suite (1197 tests) green. The card/timestamp lines those
  scripts assert on are still isolated — now because they are LTR lines of a
  mixed message rather than because a pin guessed the paragraph direction.
- **One-chat sweep:** 31 bodies (every #362 case plus the #345 bank/card/amount
  shapes) seeded into a single conversation, scrolled once, asserted from
  `BubbleDirection`/`BubbleBidi` and the `uiautomator` dump: 31/31.

## #354's avatar and Back fixes reach the bubble branch (2026-11-03)

Two follow-ups the reporter asked for were implemented on
`fix/345-bidi-dupes-badge` but never cherry-picked onto the bubble branch, even
though this repo's `test-notification-bubbles.sh` already asserted them — so it
sat at 13/4 on a branch that could never pass:

- `bf42b0f` — the chat's own picture. `ConversationAvatar` resolves the contact
  photo, else the same silhouette on the same palette colour the list uses, and
  the notification, shortcut and bubble metadata all take it. Photo-less senders
  log `source=AVATAR shade=#…` under `BubbleIcon`.
- `fbe2400` — Back no longer closes a bubble unless "Close bubble with Back"
  (default off) is on. The cherry-pick conflicted only on `MainActivity`'s
  `open`-class change and on the notification-icon wiring; both resolved by
  keeping this branch's `BubbleChatActivity` task and the avatar path. The two
  new strings gained `values-fa/` translations in the same commit, or
  `TranslationParityTest` would fail on the newly shipped locale.

`test-bubble-foreground.sh`'s Back case asserted the old "Back retires the
task" behaviour; it now asserts the task and notification survive Back by
default. The setting-on path stays in `test-notification-bubbles.sh`, which
already drives both.

Verified on `emulator-5558` with the rebuilt APK: `test-notification-bubbles`
**17/0** (was 13/4), `test-bubble-foreground` **11/0**, `test-app-lock-session`
**8/0**, `test-bubble-fullchat` **8/0**, `test-settings-bubbles` **6/0**,
`test-translations` **4/0** (13 locales, 586 keys), and `:app:testDebugUnitTest`
**1215/0** (including `ConversationAvatarWiringTest`, `BubbleBackTest` and the
Persian parity tests). One `test-app-lock-session` run reported 2/6 because the
emulator guest crashed mid-run (`activity` service gone, no FATAL EXCEPTION);
after restarting the AVD the same APK was 8/0, so that was the host, not the
fix.

## Persian (fa) ships, and every locale is verified complete (2026-11-02)

#345's follow-ups kept landing on a Persian-locale phone while the app had no
`values-fa` at all, so every window was RTL and the copy inside it English. The
Crowdin project already has Persian as a target language — `/project/git-messages/fa`
resolves exactly like the twelve shipped ones while `he`/`tr`/`it` are 404 — the
repo was the only thing missing it.

- `values-fa/` (the same ten `strings_*.xml` files, 584 strings) written
  complete, generated from the base files so key order, comments and
  indentation match by construction.
- `xml/locales_config.xml` declares `fa`, so Android offers it under Per-app
  language, and `crowdin.yml` pins `fa: fa` — the default resolution exports
  `values-fa-rIR` and leaves the shipped directory empty, exactly the trap that
  once produced the empty `values-ar-rZA` trees.
- The twelve other locales were audited: all 13 directories carry 584/584 keys.
  The handful of values identical to English are proper nouns (`font_*`,
  `Dragon Studio`, `Amoled`, `SMS`) or CLDR patterns, so no leftover English.

Tests: `PersianLocaleTest` (JUnit) asserts the locale is declared, matches the
base key-for-key, has no English sentence left in it (an 11-key allowlist covers
what stays Latin on purpose) and that every Persian sentence resolves RTL through
`BidiText.direction` — the same function the bubbles use, not a second rule.
`scripts/test-persian-locale.sh` reports all 13 locales at 584/584, checks the
APK's resource table really carries `(fa)` entries, then switches the AVD to
`fa-IR` (Android 12 has no per-app locale; `cmd locale` does not exist there, so
`persist.sys.locale` + a zygote restart is the only lever) and asserts the
configuration is `fa-rIR … ldrtl` and the app paints `پیام‌ها`, `جستجو`,
`بایگانی‌شده`. The original locale is restored on exit, interrupted or not.
Verified both ways: with `values-fa/` moved away, rebuilt and reinstalled the
script reports 5 FAIL (source, four APK strings, three on-screen labels); with it
back, 9 PASS. `:app:testDebugUnitTest` is 1209 tests green.

## Play listing screenshots are composited, not captured (2026-11-02)

The Play listing needs 9:16 frames, and the raw captures are 1080x2340 (20:9),
so Play rejects them. The listing set is now built from the raw captures:

- `take-fdroid-screenshots.sh` writes `screenshots/store-raw/` (git-ignored) and
  no longer touches the published listing. `FDROID_SHOTS_DIR` overrides it.
- `make-store-screenshots.py` frames each raw capture at 1080x1920 through
  `photocraft-cli`: seeded gradient backdrop, white headline + subhead, phone
  mockup with side buttons, screenshot clipped to the rounded screen. Colours
  are mixed from the seed parsed out of `Theme.kt`, so the listing cannot drift
  from the app's palette.
- `test-store-screenshots.sh` asserts the pixels: dimensions, backdrop blue and
  its gradient direction, white headline pixels, and that the phone is inset
  and reaches the bottom edge. `StoreScreenshotTest` (JUnit) holds the same
  1080x1920 contract at build time.

Two capture bugs surfaced and are fixed:

- **`su 0 <cmd>` is silently ignored on emulator-5558** (exit 0, no output), so
  `insert-demo-contacts.sh` seeded nothing: every avatar fell back to the
  silhouette and every root read looked like an empty table. Magisk needs
  `su 0 sh -c '<cmd>'`; that now lives once as `adb_su` in `env.sh`, and all ten
  call sites use it. `seed-demo-conversations.sh`'s system-SMS wipe had been a
  no-op for the same reason.
- The voice-message coach mark opens with the first chat of a session and
  covers the composer, so every chat shot after it was unusable. `open_chat`
  now dismisses it (`Got it`, alongside the existing `Not now`/`ALLOW` taps).

## An open bubble survived the screen lock (#354 round 6, 2026-11-02)

Reporter (comment 6563628919): "thank so much better now … the unlock is per
bubble which is great (am i right?) the bubble of a conversation, when it opens
once, won't get locked on screen lock, thats the issue about it, if i close a
bubble and open it again, it asks for password which is perfectly good".

- It was **per process**, not per bubble, and that is why the report looks
  contradictory: `LockSession` is a process-wide flag, and `BubbleChatActivity`
  runs in its own task, so closing the last window lets the process die and the
  next bubble genuinely starts locked. An *open* one never saw the lock at all.
- Root cause: `MessagesApplication` ends the session on `ACTION_SCREEN_OFF`, but
  a window read it **once**, in `remember { mutableStateOf(...) }` inside
  `setContent`. An activity that is already built is not rebuilt by a screen
  lock, so `appUnlocked` stayed `true` and the chat was readable straight after
  unlock. The same held for the full-screen app behind the keyguard.
- Fix: the rule is now `AppLockGate.allowsContent(appLockEnabled,
  sessionUnlocked)` (one place, read twice), and a `LifecycleEventObserver` in
  the composition re-reads the session on `ON_RESUME`, dropping back into the
  existing gate and its existing prompt. **Resume, not the screen-off broadcast
  itself**: flipping the state on the broadcast would raise a `BiometricPrompt`
  on a stopped activity, whose error path calls `finish()` — it would have
  closed the bubble on every lock. Nothing changes for a plain background
  return; the session still only ends with the screen.
- `appLockEnabled` became Compose state instead of a captured local, because the
  gate turns the setting off when the device has no credential and the new
  `--es app_lock_probe enable|disable` hook (debug builds only) has to reach the
  running window through `onNewIntent`. The probe writes the real setting; it
  never fakes an authentication.
- Unit: `AppLockGateTest` (4) + the existing `LockSessionTest` (3). Script
  `test-app-lock-session.sh` is now 8/0, with two new cases: an open main window
  re-arms after `KEYCODE_SLEEP`/`WAKEUP` (asserted both from the hierarchy and
  from the `regate=true` log), and the bubble's own activity class does the same.
  **5/2 with the `appUnlocked = false` re-check neutered**, so the assertions are
  not vacuous. `test-notification-bubbles.sh` stays 13/4 on this AVD, and those
  4 fail identically on the unmodified branch (avatar lookup and the Back case
  after a data wipe) — not caused by this change.

## A bubble tapped while the app is on screen opened blank (#354 round 5, 2026-11-01)

Reporter (1.0.31 dev build, comment 6555074162): "i experienced showing
buuble for a chat while i was in the app, i clicked the bubble, bubble opens
blank, but the app goes to that conversation."

- Bubbles floating over the app is **platform-standard**: Google Messages
  `20260827_01_RC03` floats the same collapsed bubble in the same place
  (`SkRegion((-41,335,190,566))`, notification flags `0x1010`) while its own
  conversation list is foreground. Fossify `1.10.2` has no bubbles at all
  (notification flags `0x10`, no `Bubbles!` window) — the two ends of the
  range, so the bug is ours, not the platform's.
- Root cause: the bubble `PendingIntent` targeted `MainActivity`, which is
  `singleTop`. With the app resumed the launch was delivered to the running
  instance (`onNewIntent` → `navRoute = "opening"`), so no task existed for
  the bubble host: the app navigated and the expanded bubble had nothing to
  render. Reproduced from `dumpsys`: `START … cmp=…/.MainActivity` and a single
  `Task … mode=fullscreen`. GM, same tap, creates a second
  `Task … mode=multi-window` hosting the chat and leaves its own task alone.
- `FLAG_ACTIVITY_MULTIPLE_TASK | FLAG_ACTIVITY_NEW_DOCUMENT` alone did **not**
  fix it (the flags reached the launch — `flg=0x18080000` — and the task was
  still reused), and an `<activity-alias>` cannot help either: `launchMode`
  and `taskAffinity` are not alias attributes, so it inherits `singleTop`.
- Fix: `BubbleChatActivity : MainActivity` as its own declared activity with
  `launchMode="standard"`, `taskAffinity="com.anindra.messages.bubble"` and
  `excludeFromRecents`, and the bubble/shortcut intent targets it. MainActivity
  is `open` for the subclass; no UI code changed.
- Also fixed: `ForegroundTracker` held one open address. With the app window
  and a bubble open on different chats, closing either cleared the other, so
  the next message could notify for a chat still on screen. It now counts
  registrations per address (`openConversation`/`closeConversation`).
- Unit: `ForegroundTrackerTest` (6), `NotificationBubbleWiringTest`
  (`theBubbleLaunchOwnsItsOwnTask`, `theBubbleActivityIsItsOwnTask`). Suite
  green.
- `scripts/test-bubble-foreground.sh` (7): app foreground on its list → SMS →
  BUBBLE flag → tap collapsed bubble → asserts a `mode=multi-window` bubble
  task **and** the app's task still fullscreen, the chat rendered rather than a
  blank window, the notification alive, and Back retiring the task.
- AVD note: this host's emulator could not reach its modem simulator
  (`qemu: Unable to connect character device modem … ::1:34709`), because qemu
  resolves `::1` with `AI_ADDRCONFIG` and glibc refuses that on a host with no
  global IPv6. Fixed with an `LD_PRELOAD` shim
  (`~/.local/lib/no-addrconfig.so`, recipe in the app repo's `AGENTS.md`):
  `gsm.sim.state` is now `LOADED` and `adb emu sms send` delivers again. The
  script still falls back to `scripts/lib/inject-sms/` (a GSM-7 PDU +
  `InjectSms` dex run through `app_process` as root, broadcasting a real
  `SMS_DELIVER`) for hosts without the shim.
- Verified on `emulator-5558`: 7/0 with the fix; reverting only the intent
  target (keeping the activity declared) gives 6/1, failing exactly
  "the bubble has no task of its own".

### Follow-up: the bubble asked for the app lock again (2026-11-01)

Reporter (6557380328, on the build with the fix): "unlock dialog appear when
I'm in the app, app is onced unlocked but opening that bubble asks for it
again". Correct — and caused by the fix above, not by the platform: the prompt
sat in `setContent` behind `remember { mutableStateOf(!appLockEnabled) }`, so
it was per activity, and a bubble is now always a second activity. Google
Messages does not re-ask.

`eff7cf5` ("one app-lock prompt per session, ended by the screen") already
existed on `fix/345-bidi-dupes-badge` and was never on `Develop`; it is
cherry-picked onto the bubble branch. `LockSession` holds the unlock for the
process, the gate skips the prompt when it is open, and a screen-off receiver
ends it (nothing persisted, so a restart asks again).

- Units: `LockSessionTest`. `scripts/test-app-lock-session.sh` 4/0
  (starts locked, survives a new activity, ends on screen off, never persisted).
- `scripts/test-bubble-foreground.sh` grew two cases: with the app lock on and
  the session unlocked, opening a bubble must not log `prompt=shown` (it fails
  on a build whose `isUnlocked()` is stubbed to false: 9/1), and the bubble must
  still open. 10/0 now.
- Verified end to end on `emulator-5558`: session unlocked → tap bubble →
  `BubbleChatActivity` in task `A=10122:com.anindra.messages.bubble`
  (`mode=multi-window`), no prompt, chat rendered; session locked → the same
  tap logs `prompt=shown` and shows the lock gate.

## #364 done: voice messages, sent and played (2026-11-01)

Reported: "be able to do voice messages … by default, if we do not have written
anything in the text bar, the send icon could be a voice message icon".

- Composer: an empty draft (and nothing staged) turns the 48dp send circle into
  an outlined mic. Press-and-hold records, sliding left/up past 72dp arms the
  cancel, releasing does one of the two. A recording bar replaces the field:
  red dot, `m:ss` timer, "Slide to cancel" (the string Google Messages uses).
- Recording stops on its own at the carrier's MMS size budget, read from the
  same `MmsFacade` profile the send path enforces (`VoiceNotePolicy`), so a note
  never reaches the radio oversized.
- Format: AAC-LC mono 32 kbps in MPEG-4, declared `audio/mp4` (Android's own
  alias `audio/mp4a-latm` is normalised). The `:mms` stack already had
  `SmilBuilder`/`ContentTypes` support; only the app refused to build one.
- Sending: `sendMediaMessage` no longer hardcodes `"image"`, `MmsSender`
  adopts the provider's part for audio as well as images (`adoptProviderMedia`),
  retry and forward handle audio, and `SmsSupport.sendMms` takes an explicit
  MIME.
- Receiving: `MmsSupport.content()` extracts an audio part instead of counting
  it as unsupported, the row imports as `media_type='audio'`, and the bubble
  decodes the note's own amplitude envelope for its waveform
  (`VoiceWaveform`) with play/pause and the length. Notifications label a
  voice-only MMS "Voice message" like they label a photo-only one "Photo".
- UI reference: Google Messages (`prefer GM`). Its composer here cannot be
  exercised live — the AVD's modem is down — so the interaction and wording
  come from GM's own `resources.arsc` ("Touch and hold to record audio",
  "Slide to cancel", "Swipe up to lock recording", "Audio waveform playback
  slider"). Fossify Messages 1.10.2 was checked too: it has no composer mic at
  all (recording lives in its attach sheet), so nothing there was copied.
- Composer geometry now matches GM's: one 48dp-tall pill with a 24dp corner,
  the same height as the 48dp circle beside it. The Material `TextField`'s 56dp
  minimum was what made the field taller than the button.
- Tests: `VoiceNotePolicyTest`, `VoiceWaveformTest`, `MmsSupportTest` (audio
  part, kind, alias, SMIL name), `ComposerSendTest` (mic/send swap),
  `NotificationHistoryTest` (audio line survives a blank body),
  `ForwardPlanTest`, `ComposerShapeTest` (corner = half the height). Full suite
  green.
- **First-run guide** (`VoiceGuideCard`, once per install, flag
  `voice_guide_seen` in `SettingsStore`): a card above the composer with the
  three gestures — hold to record, slide left to cancel, swipe up to lock — and
  a "Got it". A hold-to-record button with two hidden exits is not discoverable
  from its icon; the card is gated on the device actually having a microphone.
- The lock hint is WhatsApp's **stalk**: a light rounded column rising out of the
  record button, padlock at its top, chevron under it, in inverse ink — and it
  only exists while a note is running. Inside the pill it read as one more label
  in a row that already says "Slide to cancel". The bar keeps just
  `‹ Slide to cancel`. Two Compose traps on the way: a fixed 56dp slot coerces a
  plain `height()`, so the stalk needs `requiredHeight()`; and a child taller than
  its slot is measured anyway, so the offset (`-(height - overlap)`) is tuned
  against the drawn result (`overlap = 40dp`) rather than the arithmetic.
- **Motion**: the record/send swap cross-fades, scales 0.7→1 and turns ±45°
  (`AnimatedContent` plus the content scope's own `transition` — Compose 1.8.3
  has no `rotateIn`/`rotateOut`). While recording, a translucent red ring behind
  the disc breathes and also grows with the microphone level
  (`VoiceRecorder.level()` polled at ~12 Hz), so a quiet room still shows motion.
- Two exits from the recording, as in Google Messages: slide left to drop it
  (the hint says "Slide to cancel"), or swipe up to **lock** it and keep
  recording with the finger lifted. Locked, the bar's only control is a bin
  ("Cancel recording") and the circle becomes Send; while unlocked the bin is
  not drawn at all, because nothing can press it under a held finger. The arm
  decision is pure (`VoiceGesture.armFor`: a diagonal up-left counts as the
  cancel, since throwing a note away must be the easier accident).
- Palette measured off Google Messages' own composer, not guessed: idle the
  disc is the **pill's own fill** (#1A2025) with a #C0C7CD glyph, and recording
  repaints it **#DC362E** with white ink (`ColorScheme.recordActive` in
  `Theme.kt` — `error` in a dark M3 scheme is a pale salmon meant for text and
  read as a disabled button). The bar is GM's: a steady 12dp white dot, the
  `mm:ss` counter, the bin, a left chevron and "Slide to cancel" centred in the
  space that is left. The disc does **not** swell while recording — that painted a
  lighter arc over the pill's edge and read as a ripple around the button.
- The record button is a level-meter glyph (`ic_voice_wave`, six round-capped
  bars) rather than a microphone: the composer is asking for a voice note, not
  for microphone settings, and the same shape carries the bubble's waveform.
  The small button at the end of the recording bar uses it too.
- The recording bar is drawn *over* the composer instead of replacing the text
  field: taking the field out of the composition dropped its focus, so the IME
  closed under the finger that had just started recording. The overlay swallows
  taps, so the field cannot be edited mid-recording either.
- `scripts/test-voice-message.sh` (21 checks, incl. the keyboard): preflight
  refuses a `-no-audio`
  emulator, then records for real, asserts the bubble with its length, the
  `bytes=… mime=audio/mp4` log line, slide-to-cancel leaving no message,
  playback starting, and Diagnostics reporting `Voice note: audio/mp4 …` plus
  `Last voice note: N B`. Verified failing on a build with the mic swap
  disabled (3 failures: conversation could not open, composer showed Send,
  no voice button), passing after.

### #364 follow-up: the three things the reporter found (2026-11-01)

Grise3 verified a note arrives and sounds right, then reported:
"Save image" on a voice note fails, "slide to cancel" does nothing once the
note is locked, and hands-free recording is not obvious.

- **Save was the wrong action, not a broken write.** The overflow offered
  `chat_save_image` for any selected message with a `mediaUri`, and
  `saveMessageImage` always inserted into `MediaStore.Images` — an `audio/mp4`
  insert there throws, and `DownloadsStore` swallowed the exception, which is
  why logcat was silent. Even a successful insert would have named the file
  `.jpg`: `MmsSupport.EXTENSIONS` only knew pictures. Now
  `MmsSupport.saveTargetFor(mediaType)` is the one decision, read by the menu
  (`SelectionToolbar.saveLabelRes` → "Save voice message") and by
  `DownloadsStore.writeMedia`, which picks Images (`Pictures/Messages`),
  Audio (`Music/Messages`) or Downloads. Audio extensions were added, and the
  outcome is logged as `AttachmentSave: target=… mime=… name=… ok=…` so a
  script can tell success from failure.
- **The locked bar was describing a gesture nobody could make.** Its copy came
  from `arm` alone, so once `locked` the finger was gone but the bar still said
  "Slide to cancel" with a chevron. `VoiceBar.modeFor(locked, arm)` is now one
  value (`HOLD` / `CANCEL` / `LOCKED`) driving the hint, the chevron-vs-lock
  icon, whether the bin is a button, and a pulsing dot; locked reads
  "Recording hands-free". The bar's contents also follow the slide, so the
  gesture visibly does something.
- **Two gestures were too easy to trigger.** A tap on the mic opened
  `MediaRecorder` and left a note behind — the recorder now only starts after
  `VoiceGesture.HOLD_DELAY_MS` (260 ms) of held press, so a tap records
  nothing. Locking armed at a distance (72dp, then 1.75× that), so a hand
  drifting up mid-sentence dropped into hands-free no matter where it stopped;
  the maintainer's wording was "the hand should move from the record button
  till the lock icon", and that is now literal: `VoiceLockTab.reached()` hit
  tests the padlock, and the lock also needs `LOCK_DWELL_MS` (300 ms) resting
  on it, so a fast swipe that merely passes over the icon still sends. Crossing
  a distance never locks.
- **The target is measured, not derived.** The first positional version computed
  the icon from the button's position, and because the drawn stalk sat ~12dp
  higher than that arithmetic, the hit area still reached down into the button —
  the maintainer felt it as "still sensitive". `onGloballyPositioned` on the
  stalk feeds `VoiceLockTab.reached()` and the app logs the rectangle
  (`VoiceLock: icon=[x1,y1][x2,y2]`, from the same `iconBounds()` the gesture
  uses). `scripts/test-voice-message.sh` drags to exactly that rectangle, so it
  cannot pass while aiming somewhere a finger could not lock from — the repo's
  rule that a value only visible as pixels has to report itself as text.
- The stalk is **1.5× taller** (154dp, 114dp visible) at the maintainer's
  request, which also puts the padlock further from the button; the 0.5×
  misreading briefly tried the opposite and made the drift case worse.
- **The tall tab floated free of the disc.** A 2x zoom of the composer showed a
  24px dark seam between the tab's bottom and the disc: the tab's bottom sat
  *above* the button, so the "stalk" read as a white slab pasted over the chat.
  Three separate Compose traps produced that, all measured rather than guessed
  (`VoiceLockGeom: tabTop=… tabH=… micTop=…` on the device):
  1. `height()` is coerced to the parent's 56dp box, so the tab came out 38dp
     tall and lost its chevron; `requiredHeight()` is what keeps the length.
  2. `padding(top = …)` on the tab shifted everything `onGloballyPositioned`
     and the hit area saw, so the icon log and the button did not agree — it is
     a `Spacer` inside the column now.
  3. A `Box` **centres a child larger than itself**, so `.align(TopCenter)` plus
     `offset(y = -VISIBLE)` landed the tab 43dp too high; `OFFSET_DP` now
     subtracts `(BUTTON - HEIGHT) / 2` and a unit test pins that the tab's top
     is `VISIBLE_DP` above the button and its bottom `TUCK_DP` behind the disc.
  The visible height is 114dp (1.5x the original 76dp) and the bottom tucks
  28dp behind the disc, so the tab reads as rising out of the record button.
- **The disc lied before anything locked.** Screenshots at 140/220/300px of lift
  showed the record disc already wearing a padlock (the old `lockHint` fired at
  35% of the slide) while the bar still said "Slide to cancel" and nothing had
  locked — the "still sensitive" report was this, not the hit area. The glyph
  and the stalk's highlight now follow `arm == LOCK`, i.e. the finger actually
  being on the padlock; a lift short of it changes nothing on screen. The armed
  state has no text equivalent, so the app logs `VoiceLock: arm=…` on every
  recording, and the script asserts a 100px lift reports `arm=NONE` and never
  `arm=LOCK`.
- The dwell is committed by its own effect, not the drag loop: a finger that
  stops moving stops producing pointer events, which is exactly the case the
  dwell is waiting for.
- Trap worth remembering: `holding` was already taken by the send circle's
  schedule-hold further down `InputBar`, so assigning to it from the record
  gesture silently rebound to the other variable and the delayed start never
  fired. The mic's state is `micHeld` for that reason.
- Tests: `SelectionToolbarTest` (audio is never "Save image", text/files offer
  no save), `MmsSupportTest` (`.m4a` name and audio fallback MIME),
  `VoiceGestureTest` (drift does not lock, sideways swipe does not lock, lock
  costs more than cancel, hold delay ≥ 200 ms), `VoiceBarTest` (one hint per
  mode, chevron/lock swap, bin only pressable when locked, slide offset
  clamped).
- `scripts/test-voice-message.sh` grew from 21 to **48 checks**: a tap records
  and sends nothing, a drift up does not lock, a dwelled swipe does, the locked
  bar says "Recording hands-free" and drops the slide hint, and a long-pressed
  voice note offers "Save voice message" (not "Save image"), saving with
  `target=AUDIO … ok=true`, a `.m4a` name and a row in the audio collection.
  Verified against the shipped build first: 9 of the new assertions failed
  (menu said "Save image", no `AttachmentSave` line, no audio row) while the
  liveness ones passed, as expected; 48/48 after.
- Two script traps found here: `input swipe x y x y` is a **tap**, not a hold
  (the old build recorded on it, which is exactly the "starts recording too
  easily" report), so holds and dwells use `input motionevent DOWN/MOVE/UP`;
  and both readings of a "did this send anything?" comparison have to be taken
  in the same section, because a stale dump from the previous one misses the
  bubble it just sent. The selection toolbar's overflow also has to be awaited
  — it fades in, and a tap a frame early hits the chat's own "More options".

### #364 code-review round 2 (2026-11-03)

A second review of the #364/#398 diff, done on code alone because another agent
held `emulator-5558` (and that instance runs with `-no-audio`, so the voice
script would refuse it anyway):

- **The advertised cap did not fit the send path.** The recorder stopped at
  `MAX_SECONDS` (120 s) or `carrierCap / 5024`, but the MMS budget is
  `carrierCap − 12 KiB PDU/SMIL − (2 × 512 B parts)`. At the default 307,200 B
  the app advertised and recorded 61 s, while the fitter would only accept
  58 s; at 614,400 B it said 120 s but the budget ends at 119 s. The cap now
  comes from `BudgetPolicy.attachmentBudget()` through
  `VoiceNotePolicy.maxSecondsForCarrier()`, used by both the composer and
  Diagnostics (307,200 → 58 s, 102,400 → 17 s, 614,400 → 119 s).
- **The import gate advanced after a failed pass.** `mmsImportVersionAfter()`
  only moves to `MMS_IMPORT_VERSION` when the rescan reports complete; a
  revoked `READ_SMS` now rethrows from `MmsProviderReader` instead of looking
  like one unreadable row, so the next pass retries.
- **Backfilled MMS bumped the unread badge.** `countsAsNewUnread()` gates the
  bump on a genuinely new inbound unread row, not a re-import of something
  already stored.
- **An album split when a scheduled row sorted into it.** `foldAlbums()` now
  groups every picture of a provider MMS across the whole list and emits one
  `ChatRow.Album` at the first of them, so no message can sit between two
  pictures of the same album (and the duplicate LazyColumn keys are gone).
- **Select-all could take half an album.** Selection works in album-sized
  groups now (`SelectionToolbar.selectAllCandidates`), skipping a group whole
  when any of its rows is locked.
- **A caption was copied onto every picture.** `captionForAttachment()` keeps
  the draft on the first attachment only, in the staged-composer and
  share-intent paths alike; retry also no longer drops the caption.
- **Blocked numbers could still send media.** The voice, staged-picture,
  share-intent and forward paths now check `isNumberBlocked()` like the text
  path does.
- **The save failure named the wrong thing.** When a voice note's row could
  not be read, the toast said "Could not save the image"; it now picks the
  voice string from the message's own kind.
- Tests: `VoiceNotePolicyTest` (budget-derived caps and fit),
  `MmsSupportTest` (import version only after a clean rescan, unread gate),
  `ChatAlbumTest` (non-adjacent pictures, interleaved albums),
  `SelectionToolbarTest` (album-atomic select-all), `ComposerSendTest`
  (caption on the first attachment), and `scripts/test-voice-message.sh`
  asserts the advertised seconds fit `carrierCap − 12288 − 2×512`.
- **Still open:** a multi-picture send still produces one MMS per picture
  (`sendPendingMedia` loops `sendMediaMessage`) — a multi-part outbound PDU is
  a `:mms` change, not a #364 fix, and it needs the maintainer's approval
  before the UI contract changes.
- **Device run (2026-11-03, `emulator-5558`, AOSP 12, audio enabled):**
  `test-voice-message.sh` **54/54**; `test-mms-multi-image.sh` **13/13** after
  fixing its own Diagnostics navigation (it tapped the "Advanced settings"
  screen title forever instead of scrolling to the row two swipes below);
  `test-mms-import.sh` **5/5**. `test-pending-media.sh` cannot reach its photo
  picker on this image: `android.provider.action.PICK_IMAGES` has no activity,
  so `PickMultipleVisualMedia` falls back to DocumentsUI and the script's
  "Photo taken" tiles never exist — an image limitation, not a regression
  (the caption split it would exercise is covered by `ComposerSendTest`).
- **The multi-select script was red for its own reasons.** It seeded a number
  it never searched for, relied on `adb emu sms send` (this image has no SIM,
  so nothing is delivered), and asserted `deleted_at IS NULL` against a
  `NOT NULL DEFAULT 0` column, which counted every live row as trashed. It now
  seeds through `run-as sqlite3`, uses `deleted_at=0` / `>0`, and expects Copy
  for multi-select (`SelectionToolbar.showCopy` is `count >= 1`, pinned by
  `SelectionToolbarTest`). The restore step restores every trashed row instead
  of assuming the first Restore button is the one under test
  (`test-multi-select-actions.sh` **15/15**).
- **Final build re-verified (2026-11-03, `emulator-5558`):** after reinstalling
  the current `assembleDebug` APK, `test-voice-message.sh` **54/54** and
  `test-mms-multi-image.sh` **13/13** again; `test-multi-select-actions.sh`
  **15/15**.

### #364 code-review round 3: four silent failures (2026-11-03)

A third pass over the #364 diff, checked against the device rather than code
alone. Each fix ships a JUnit test and a device assertion.

- **M4 — Save on an album saved one picture.** The toolbar took
  `selectedMessages.first()`'s media URI and saved only that, so a three-picture
  MMS reported success after writing one file. `SelectionToolbar.saveTargets()`
  now returns every selected row that carries a file, and the Save action loops
  them; `test-mms-multi-image.sh` asserts one `AttachmentSave:` outcome per
  picture (**17/17**).
- **M8 — a send that stored nothing still ate the tray and caption.**
  `sendPendingMedia` removed the picture and cleared the draft from the send
  *callback* regardless of the result. It now removes only stored URIs and
  clears the composer only through `mayClearStaged(remaining, unstored)`, so a
  conversation the MMS path refuses leaves both for a retry. The AVD has no
  photo picker, so `MainActivity` gained a debug-only `mms_stage` probe (with
  `ChatScreen.initialStagedMedia`) that opens a chat with a picture in the
  composer. `scripts/test-staged-media-retry.sh` renames the open conversation
  externally (the app's conversation flow only re-reads after its own
  `notifyChanged()`, so the composer keeps its stale valid address) and proves
  the refused send stores no row and keeps both: **8/8**, and **6/8** with the
  old unconditional clear put back.
- **M10 — a too-short voice hold failed silently.** `VoiceRecorder.finish()`
  returned null for a recording under `MIN_RECORD_MS` and for a genuine failure
  alike, so neither showed a toast. It returns `FinishResult`
  (`Recorded`/`TooShort`/`Failed`); `test-voice-message.sh` holds for ~500 ms
  and asserts the `chat_voice_too_short` path (**55/55**).
- **M11 — a refused outbox hand-off left a dead part URI.** `sendStarted`
  adopted the provider media before the platform had accepted the PDU. The
  outcome now goes through `handoffAction()`: `not_started` unlinks the row and
  the `message_provider_ids` entry instead of adopting it; anything else
  adopts. `MmsSenderTest` covers both, `test-mms-send.sh` asserts the linked
  row and the `content://mms/part/*` URI (**17/17**).

### #364 B2/M5 + M2/M3: one MMS for several pictures, and an import with no version gate (2026-11-03)

Round 2 left multi-part outbound open pending the maintainer's approval; the
maintainer then selected it together with the MMS import refactor.

- **B2/M5 — three staged pictures used to leave as three MMS.** The composer
  called the send path once per picture, so each got its own PDU, provider row
  and bubble. They now leave in one PDU and one SMIL slideshow:
  - `:mms` carries `OutgoingMessage.attachments: List<OutgoingAttachment>`;
    `SendReqBuilder` writes one part per attachment under unique names
    (`image`, `image2`, …), `partCount(caption, n)` counts them, and
    `BudgetPolicy.perAttachmentBudget()` splits the carrier cap between them.
    Every attachment must fit: one refusal fails the whole message. SMIL puts
    each picture in its own `<par>`; the caption stays in the first.
  - `Repository.sendMediaAlbum()` writes one row per URI under one transaction
    (caption on the first row); `MmsSender.send()` reads them all into the one
    PDU and links every row to the one outbox row; `adoptProviderMediaRows()`
    assigns each row its own part in `seq` order; `markMessageStatusSuspend()`
    settles the album rows together through `sys_id`.
  - The composer and the share-intent path call `sendMediaAlbum` once. Retry
    resends the whole album (`repo.messagesBySysId`), and forwarding groups a
    selection by provider id (`forwardMessages`), so an album whose rows are all
    selected is forwarded once, as an album.
  - `captionForAttachment()` and `mayClearStaged()` are gone: the album call
    reports one stored count, and the repository owns the caption rule.
- **M2/M3 — the one-time import gate is gone.** `SettingsStore.mmsImportVersion`
  and `MmsSupport.MMS_IMPORT_VERSION` no longer exist. Every sync reads the
  stored part URIs per provider message and the provider's media parts in one
  cursor (`MmsProviderReader.mediaPartsById()`), skipping only a row that
  already has *every* media part (`MmsSupport.completeMmsIds`). A row that lost
  pictures, whatever version imported it, is backfilled on the next pass; a
  provider that cannot be read returns null and nothing is skipped.
  - A refused hand-off marks every row of the album failed. A refusal happens
    before any row is linked to the provider, so the `sys_id` status cascade has
    nothing to follow; the hand-off itself (`handOff(rowIds, …)`) settles them
    and the forwarded album's caption also goes through `hideLinks`.
- **The stale notice survived the gate's removal.** A row backfilled with every
  picture is *complete*, so the per-part skip stopped re-reading it — and the
  notice an older import wrote (`[MMS: 2 additional/unsupported attachment(s)
  not displayed]`) stayed under the album forever. The reporter's 2026-11-03
  screenshot showed the grid fixed but the notice still there, because they
  upgraded from a build before the one-shot re-scan straight to the no-gate
  import. `MmsSupport.skippableMmsIds` now subtracts every `sys_id` whose stored
  body still carries the notice, so those rows are read again and
  `refreshedBody` rewrites them; a genuinely unsupported part (a video)
  reproduces the same notice and is left alone. Tests: `MmsSupportTest` (a
  complete MMS with the notice is read again; the notice body is recognisable),
  **new** `scripts/test-mms-legacy-notice.sh` **4/4** (fail-before: **3/4**, the
  notice assertion red). Re-ran `test-mms-import.sh` **5/5** and
  `test-mms-multi-image.sh`, whose import/notice assertions stayed green; its
  Save/Diagnostics taps were flaky while another agent was using the emulator.
- Tests: `SendReqBuilderTest` (part count, one slide and one part name per
  picture, every SMIL src resolves), `MmsFacadeTest` (three attachments share
  the split budget and reach the transport in one PDU; one bad attachment sends
  nothing), `SmilBuilderTest` (pictures never share a par), `MmsSupportTest`
  (a provider row is complete only when every part has a row),
  `AlbumRetryForwardTest` (retry/forward act on the whole album, and a refused
  album hand-off fails every row),
  `ComposerSendTest`/`PendingMediaWiringTest` re-anchored to the album send.
  `./gradlew testDebugUnitTest` green (app 1271, mms 319).
- Device (`emulator-5558`, AOSP 12): **new** `scripts/test-mms-album-send.sh`
  **10/10** — stages three pictures through the debug `mms_stage` probe (now
  accepts `--esa` for a list), sends them, and asserts three stored rows, one
  shared non-zero `sys_id`, three distinct `content://mms/part/*` URIs, the
  caption on exactly one row, one `content-desc="3 photos"` bubble and an
  empty tray. With the per-picture composer put back it is **8/10** (three
  `sys_id`s, no album bubble).
- Re-ran the affected suites on the same build: `test-staged-media-retry.sh`
  **8/8**, `test-mms-send.sh` **17/17** (its log anchor followed `MmsSender`
  from "linked to message" to "linked to N message(s)"),
  `test-mms-multi-image.sh` **19/19**, `test-multi-select-actions.sh`
  **15/15**, `test-voice-message.sh` **55/55**.
- **M6 — a multi-picture bubble can carry a reaction.** The long-press bar was
  gated on the bubble being one row (`rowIds.size == 1`), and an album's
  long-press selects all of its rows, so reactions could never be added to one.
  The gate is now "this bubble is the whole selection": an album counts as one
  message, while selecting a second message still hides the bar (5c7e694, which
  `test-reaction-cases.sh` pins and the album change had regressed). The
  reaction is stored on the album's first row, which is the row the bubble
  reads and the caption lives on.
- Tests for M6: `AlbumReactionBarTest` covers the gate (single, album, partial
  album, album plus another message); `MessageReactionsTest` re-anchored to it.
  `./gradlew testDebugUnitTest` green (app 1275, mms 319).
- Device for M6: **new** `scripts/test-album-reactions.sh` **6/6** on the final
  build (fail-before: **2/6**, the four reaction assertions red). Also re-ran
  `test-reaction-cases.sh` **9/9** (its multi-select/deselect cases caught the
  gate regression above), `test-message-reactions.sh` **6/6**,
  `test-forward.sh` **8/8**, and `test-media-uri-survives-restart.sh` **5/5**
  after switching its share source from `file:///sdcard/...` (unreadable under
  targetSdk 36 scoped storage, so the share never reached the picker on this
  AVD) to the app's own FileProvider `content://` URI.
- Environment limits on `emulator-5558`, not code failures:
  `test-reaction-roundtrip.sh` cannot deliver inbound SMS because the AVD's
  modem is down (`gsm.sim.state` unset, radio OUT_OF_SERVICE; `adb emu sms
  send` returns OK but nothing reaches the framework), and
  `test-pending-media.sh` expects the API-35 system Photo Picker ("Photo
  taken" tiles / "Add (N)"), while API 31 falls back to DocumentsUI — it was
  written for the historical API-35 AVD.

## #398 follow-up done: a multi-picture MMS is one message again (2026-11-02)

Reported (with a screenshot of three pictures and the notice between them): the
fix shipped every picture, but "as if they were separate messages (even though
there is only one message containing the images)", and the conversation still
printed `[MMS: 2 additional/unsupported attachment(s) not displayed]` "but they
are all displayed".

- **One bubble, picture grid.** The rows were never grouped: `Message` had no
  `sys_id`, so the chat drew each attachment as its own message with its own
  timestamp, long-press and delete. `Message.sysId` is read now, and
  `ChatRow.foldAlbums` folds consecutive picture rows of one provider MMS into
  `ChatRow.Album`, which `ChatBubble` draws through the new `AlbumGrid` — two
  tiles per row, at most four, the last one a "+N" scrim. A lone picture stays a
  plain `ChatRow.Sent`, so an ordinary photo MMS renders exactly as before.
- The album is one message for everything else too: long-press or tap selects
  every row it holds (delete, star, lock, forward act on all of them), it has
  one timestamp/status line, and the caption stays under the grid. Reactions
  stay on single messages, since a reaction is sent per message.
- **The stale notice.** A picture-only MMS has an empty body, so the notice an
  old import wrote is not "overwritten" by the current import — it is the only
  thing in the body. The provider is now the authority: a re-scan rewrites the
  first row's body from `MmsSupport.content()` (`refreshedBody`), keeping the
  stored text only when the provider row yields nothing at all (its parts were
  deleted after import).
- The one-time backfill became a **version** (`SettingsStore.mmsImportVersion`
  against `MmsSupport.MMS_IMPORT_VERSION = 2`): 1 filled in the extra pictures,
  2 also rewrites the bodies. An install already on 1 pays for exactly one more
  pass over the provider, not two.
- Message ordering is now `ORDER BY timestamp DESC, id DESC`, so an album's
  pictures keep provider order instead of relying on SQLite's tie-breaking.
- Tests: `ChatAlbumTest` (fold, two albums, singleton, SMS/audio never fold, a
  message between pictures breaks the album, a scheduled row breaks it, grid
  counts, ids), `MmsSupportTest` (a notice-only body is cleared, a caption
  survives, a still-true video notice is kept, an emptied provider row keeps
  its text). `scripts/test-mms-multi-image.sh` (13) now also puts the old notice
  back on an imported row, rolls the version back, asserts the re-scan clears
  it, and asserts the conversation has one `content-desc="3 photos"` album and
  no lone "Photo" bubble. Verified 9 failures before the change (album and
  notice both missing), 13/13 after.

## #398 done: a multi-picture MMS shows every picture (2026-11-01)

Reported: a received MMS with several pictures showed one and
`[MMS: 2 additional/unsupported attachment(s) not displayed]`. The reporter's
Diagnostics showed the import taking one `imageUri` per provider row, so the
pictures were being dropped at import, not lost on the way to the screen.

- **One message row per attachment.** `MmsSupport.content()` now collects every
  image part (`imageId` + `extraImageIds`) and exposes `mediaRows()`; `omitted`
  counts only media the app cannot show at all (video, documents, a second
  voice note). The import writes a row per part, all with the same `sys_id`, so
  they group as one MMS in the conversation. The caption stays on the first row.
- **Schema.** `messages` was unique on `(transport, sys_id)`, which forbade a
  second row for the same provider message. DB v31 drops that index and
  recreates it as `(transport, sys_id, media_uri)`; the legacy `dedupeSysIds()`
  migration had to change too — grouping by `sys_id` alone would have deleted
  every picture but the first on upgrade.
- **Backfill.** MMS imported before this change would otherwise stay
  single-picture forever, so one re-scan runs once per install
  (`SettingsStore.mmsPartsBackfillDone`, now the versioned
  `mmsImportVersion` — see the follow-up above): every provider row is
  re-examined and the missing parts are inserted. No notifications fire for them
  — they are old messages.
- **Diagnostics** (added at the maintainer's request, so the next report carries
  the answer): an `--- MMS ---` block with
  `Imported: N row(s), K from multi-part MMS (max P row(s))` and
  `Provider MMS: newest multi-part #id, N part(s)` plus one `seq=… mime` line
  per part, read from the store and from `content://mms` respectively; and
  `Voice messages: N sent, M received`, `Voice playback: idle|playing|paused`
  and `Voice waveform: none|decoded|placeholder`.
- Tests: `MmsSupportTest` (three pictures → one row + two extras, no notice;
  media order; text-only MMS has no media rows; picture + voice note now keeps
  both), `DiagnosticsReportTest` (store/provider wording, voice lines).
- `scripts/test-mms-multi-image.sh` (7): seeds one MMS with three image parts
  into the provider, then asserts three imported rows, three distinct part URIs,
  no notice, idempotent re-sync, a conversation without the notice, and the two
  Diagnostics lines. Verified **6 failures on the shipped build, 7/7 after**
  (the app has to be reinstalled fresh: a downgrade from DB v31 is rejected).
- Trap: provider `pdu._id`s are reused after a delete, so an app row left behind
  from an earlier run can be counted as one of the fixture's parts — the script
  deletes app rows for that `sys_id` before importing.

## #339 done: the app no longer keeps a notification tone of its own (2026-11-01)

Reporter asked for the in-app sound setting to go, so a chat's tone can only
come from its notification channel. Done in full: the picker is gone, and the
three category channels are the only ids a category can own now.

- What was wrong: the tone lived in `SettingsStore` and in the channel id
  (`messages_direct_dragon`). Changing it minted a new channel and deleted the
  old one, so the user's importance, vibration and pop-on-screen tuning went
  with it. If the tone was changed in Android instead, the picker kept showing
  the stored value — two sources of truth for one sound.
- Now: `messages_<category>_default` while receive sound is on,
  `messages_<category>_silent` while it is off, and the tone is set once at
  creation from the system default. The retired per-tone ids (`_app`,
  `_dragon`, `_uf09`, `_uf062`) are swept on every launch. The row that remains
  is **Manage in system settings**, which opens Android's channel page — the
  same hand-off the per-chat switch already used.
- Removed: `notificationSound`, `notificationSoundFor`/`setNotificationSoundFor`
  and `hasNotificationSoundOverride` from `SettingsStore`, the picker in both
  settings trees, `NotificationHelper.previewNotificationSound`, four bundled
  tone files (`dragon_studio`, `universfield_09`, `universfield_062`; the send
  sound keeps `notification_sound.mp3` and the silent channel keeps
  `silent.wav`), and 8 string keys × 13 locales.
- Verified: `./gradlew testDebugUnitTest` green (1185 tests);
  `scripts/test-notification-sound.sh` rewritten — **4 failures on the pre-change
  APK** (picker present, `messages_direct_dragon` minted from the stored pref,
  `messages_direct_default` deleted, channel sound changed), **22 passed / 0
  failed** after. The heads-up half of that script skipped on this run because
  the AVD's modem is down (`Unable to connect character device modem`,
  `gsm.sim.state=NOT_READY`); the silent-clip assertion still ran and passed.

## #395 verified fixed: a grouped amount in an RTL message (2026-10-31)

Reporter (1.0.30, F-Droid): "20,980.01" in an RTL message paints as
"980.01,20". Confirmed as a 1.0.30-only bug and confirmed fixed on HEAD
(`1.0.31`), verified on `emulator-5558` against Google Messages
`20260827_01_RC03` and Fossify `1.10.2`.

- Root cause: the 1.0.30 run regex had no `,` in its middle character class,
  so `مبلغ 20,980.01 ریال` matched as two runs (`20`, `980.01`). Each was
  isolated on its own and two adjacent isolates in an RTL paragraph paint
  right-to-left — exactly "980.01,20". The same split turns `20 980.01` into
  "980.01 20" today, since a space is a neutral rather than a number
  separator.
- All three apps paint `مبلغ 20,980.01 ریال` identically on the AVD. GM
  additionally wraps the list preview in `BidiFormatter` (LRM … RLE/PDF) where
  we derive the base direction from the first/last strong character; same
  result on screen.
- Unit: `BidiTextTest.aGroupedAmountWithDecimalsIsIsolatedWhole`,
  `theGroupedAmountPaintsInReadingOrderInAnRtlBubble` (asserts the painted
  order through `java.text.Bidi`, so a future regex that drops `,` cannot pass
  by looking isolated), `aSpaceGroupedAmountIsIsolatedToo`. Suite green.
- `scripts/test-bidi-within-number.sh` (5): Persian, Hebrew and
  space-grouped bodies each render inside one LTR isolate. Verified failing on
  a build with `,` removed from the run regex (3 failures) and passing after
  reinstalling the fixed APK.

No code change was needed — nothing to fix, only tests to pin the behaviour.
Ask the reporter to confirm on 1.0.31, then close.

## #362 verified: emoji, links, numbers and per-line direction (2026-10-31)

The reporter's four raw broadcast samples and the "emoji are seen as LTR"
follow-up were re-run on `emulator-5558` against Google Messages
`20260827_01_RC03`, Fossify `1.10.2` and our HEAD. Nothing reproduces.

- Sample 1 (`📣… / l.tpshp.co/3lDXoA / لغو 11r.eu/t`) renders pixel-identically
  in GM and ours: emoji at the right, link line LTR, `لغو` to the right of the
  link.
- Sample 4 (`کد ورود… / 85904 / @tabdeal.org #85904 / لغو11`) is the same in
  both; GM isolates the number after `#`, we isolate the whole line — same
  result on screen.
- Emoji never vote: `📣📣 سلام، خوبی؟`, `سلام ❤️`, `سلام 🎉 ممنون از پیامت`
  and `👍` all stay Persian in ours and in Fossify
  (`BidiTextDirectionTest.emojiNeverVote` already pins the rule).
- Fossify differs only cosmetically: it left-aligns pure-number lines inside the
  bubble, where GM and ours keep them at the paragraph start.
- Not measured: GM with a *trailing* emoji. Emulator SMS injection is GSM 7-bit
  and mangles emoji, and GM imports provider rows only on first run, so that case
  needs a data clear + restore to test.

Ask the reporter to confirm on a current build, then close.

## #394 Starred messages (2026-10-31)

Asked for: star/unstar from the long-press menu, a star action on notifications,
a dedicated Starred section (feed, or a pseudo-contact pinned at the top with a
star avatar), the source chat and timestamp shown when opening a starred
message, and a star badge on starred bubbles "like Google's".

Verified on `emulator-5558` against Google Messages `20260827_01_RC03`,
Fossify `1.10.2` and our HEAD:

- **Google Messages**: stars from the selection toolbar (long-press → star icon),
  paints a star chip on the starred bubble's bottom-right corner, and browses
  them through **Search → Starred** (message + chat + time). It has **no** star
  action on notifications — the row is `Mark as read` + `Reply`
  (`dumpsys notification`). It also does **not** pin a pseudo-contact; that part
  of the request is the reporter's own design, not GM's.
- **Fossify 1.10.2**: none. Toolbar is copy/share/delete; overflow is forward,
  select text, select all, properties.
- **Ours**: none. Toolbar is copy / forward / move to trash; overflow is select
  all / select text / share / view details / lock.

Not started. If built, copy GM's shape: star in the selection toolbar, star chip
on the bubble (the reaction pill already provides the styling), and a browse
surface. Our search has **no filter chips at all**, so that surface needs a home:
either a filter row (Starred / Unread / Links) or a "Starred" row above the
conversation list. The pseudo-contact idea collides with list semantics (unread
counts, archive, spam, row actions) and is not what GM does. Skip the notification
action: no competitor has it and the row is already spent on Reply / Mark as
read.

Before coding: decide where the flag lives. Messages are imported from the
telephony provider, so a `starred` column must survive re-import — key it to
`message_provider_ids`, or a re-sync silently drops people's stars. Needs JUnit
coverage of star → import → delete, and a `test-starred-messages.sh` (star → chip
appears → Search → Starred lists it with its chat and time → unstar → gone).

**Shipped, then the reporter's badge follow-up (2026-11-03).** Star/unstar is in
the selection toolbar, the Starred scope in home search lists message + chat +
time, and unstarring clears the flag (commit `2ca1a8a`). The reporter then said
the marker should be a badge, not the bare 14.dp star glyph. `StarBadge()` in
`ChatScreen.kt` now draws a 20.dp framed circle — surface fill, 1.dp
`outlineVariant` border, 2.dp shadow, 12.dp star — with the content description
on the Surface, so accessibility reports the badge's own size. It is drawn for
media bubbles too, not only text ones. `StarBadgeTest` pins the source shape;
`test-starred-messages.sh` asserts the "Starred message" node is at least 48px
wide (the old glyph was 39px on this 440dpi AVD) and still covers star → search
→ unstar. The notification star action stays skipped, as above.

Two harness bugs surfaced while proving the regression on `emulator-5558`:
`dump_ui` piped `uiautomator dump` into `grep -q`, whose early exit killed the
remote process before it released its UiAutomation registration, so every later
dump died with "already registered" until a reboot; and this script mixed the
`android` CLI's `layout_json` — which leaves
`com.android.cli.interact.instrumentation` holding the same registration — with
uiautomator. `dump_ui` now captures the output before grepping (`grep -c`), and
the script is uiautomator-only. UI sequences also retry the long-press: the
first touch after a cold launch used to land while the chat was still settling.

## #339 follow-up 3: per-chat channels became opt-in (2026-10-31)

The reporter's last comment asked for the opposite of what shipped: create a
channel for every chat at first launch, and drop the in-app row because it
disagreed with the chat's channel. Half of that was right — the disagreement was
real — but the fix is not more channels.

Checked both apps the reporter cites, on a device rather than from memory.
Google Messages creates **no** per-chat channels (one "Incoming messages"
channel; a chat's Notifications row opens Android's own page). Fossify Messages
creates **none** at install, and one only when you turn on "Enable custom
notifications" for that chat, with its "Customize notifications" button opening
Android's channel page. Neither creates channels in bulk, and neither keeps a
second copy of the tone.

What changed here:

- Per-chat channel id is now `messages_convo_<id>` — **stable**, no tone suffix.
  The old id carried the tone, so changing it deleted the channel and everything
  the user had tuned in Android.
- A chat gets a channel only when the user switches **Custom notifications** on
  in its details; off deletes it. The **Customize notifications** row opens
  `Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS` for that channel.
- The in-app per-chat sound picker is gone, and with it
  `setConversationNotificationSound` / `conversationNotificationSoundFlow` /
  `ConversationChannelTarget.overrideSound`. The `conversation_notifications.sound`
  column stays (restores from old backups still carry it) but nothing reads it.
- No bulk creation: `syncConversationChannels` and its launch/import/requery
  call sites are gone. `syncNotificationChannels` now only re-titles channels
  that exist, prunes deleted chats, and **deletes** the old per-tone ids.
- The three category channels are created **at launch**, so a fresh install's
  notification settings are not empty. `ensureChannels(context, recoverDemoted)`
  skips the demotion repair there: launching must not rebuild a channel the user
  muted, only a post may.
- Posting picks the per-chat channel only when it exists, so removing it falls
  back to the category channel instead of dropping the notification (the bug
  Fossify has).

A clean install was then checked end to end: `pm clear` → launch → exactly
`messages_direct_default`, `messages_group_default`, `messages_unknown_default`
and no `messages_convo_*`, which is the summary the reporter signed off on.

That check is also how a **fresh-install crash** surfaced, unrelated to this
issue: `2ca1a8a` added `starred` to `CREATE TABLE messages` while `onCreate`
still ran `ALTER TABLE messages ADD COLUMN starred`, so every clean install died
with "duplicate column name: starred". Nothing caught it because every
development device already had a database. The ALTER was removed in the same
commit's follow-up; `SchemaCreationTest` (which exists for exactly this) was
still green on the broken code because its SQL parser stopped at the first `)`
— `REFERENCES conversations(id)` — so it checked a truncated column list. It now
walks brackets, and reports `messages.starred is in CREATE TABLE and in an
onCreate ALTER` on the broken tree.

Tests: `NotificationCategoryTest` (stable id, opt-in selection, variants) and
`NotificationChannelWiringTest` (poster checks existence, no bulk creation,
the three channels exist at launch, the customise row opens the system page,
13 locales) — both green in the full 1185-test run. `test-notification-channels.sh` rewritten to 21 cases, 21/0 on
`emulator-5558`. Non-vacuity: with `conversationChannelExists()` forced to
`true`, the fallback case fails — "the message was dropped instead of falling
back" — 13/8.

Traps met on the way:

- The first run showed ~85 `messages_convo_<id>` channels on the device: an
  intermediate build of this change had already converted the old per-tone ids
  into stable ones, which cannot be told apart from an opted-in chat. The
  upgrade path now deletes per-tone ids instead of converting them; a device
  that ran that intermediate build keeps the channels it converted.
- `dumpsys activity activities` has **no `topResumedActivity`** line on API 31
  (only `mResumedActivity`), so the "did the row open Settings?" helper silently
  matched nothing and the case failed on a build that worked. Match
  `ResumedActivity`, not the newer line.
- Tapping the chat title opens details, but the title is the locale-formatted
  number; the script goes Chat → ⋮ (content-desc "More options") → "Details".
- `pm clear`-free idempotency: asserting "no `messages_convo_*` anywhere" fails
  on any device that ran an older build. Count them instead, and assert that the
  conversation which just received a message has none.

## F-Droid screenshots refreshed for the 1.0.31 UI (2026-10-30)

Shot set re-cut against `Develop` @ `acd8b24` (the merge of #392) on
`Pixel_7_AOSP_35` (1080x2400 @ 420dpi, `emulator-5554`), the size the existing
files use. Requested set:

| # | File | Screen | Theme |
|---|---|---|---|
| 01 | `01-home.png` | Conversation list | Dynamic, dark |
| 02 | `02-settings.png` | General settings (new UI) | Dynamic, dark |
| 03 | `03-advanced-settings.png` | Advanced settings | Dynamic, dark |
| 04 | `04-contact.png` | Contact details | Dynamic, light |
| 05 | `05-reaction.png` | Long-press reaction picker | Dynamic, light |
| 06 | `06-typing.png` | Composer with a draft | Dynamic, light |
| 07 | `07-import-messages.png` | Import messages → "Choose backup to import" | Dynamic, dark |
| 08 | `08-new-chat.png` | New conversation / contact picker | Dynamic, light |

- The **chat thread** and **SIM switcher** shots are gone (replaced by
  Advanced settings and Import messages). `README.md` was updated to the new
  filenames; the `03-chat`/`07-sim-switcher` files no longer exist.
- **Theme is Dynamic for every shot**, with the device night setting deciding
  dark vs light: `Theme.kt` resolves Dynamic + night → dynamic dark. `set_theme`
  writes `theme_mode` into `shared_prefs/messages_settings.xml` through
  `run-as` and restarts the process, because the picker's current value
  ("Dynamic") also appears as the row subtitle and a text matcher cannot tell
  the two apart.
- 07 is the import source dialog (`settings_import_source_title`), opened from
  General settings → Import messages, and is cancelled afterwards so the run
  leaves no state behind.

What broke the re-run, and the fixes:

- **The first pass captured the lock screen.** A freshly booted headless AVD
  comes up with the keyguard up; `am start` does not raise it, so every shot
  was the clock. Clear it before shooting (`locksettings set-disabled true`,
  plus wake + swipe); the script leaves it alone.
- **The chat header lost its avatar.** The old step 4 tapped a clickable node
  to the right of Back, which no longer exists; the new header is Back · avatar
  · name · call · overflow. `tap_chat_avatar`/`chat_avatar_xy` became
  `tap_chat_title <name>`, which taps the name in the header band (bounds
  `y2 < 400`) and opens the same details page.
- **A wiped app has no database to seed into.** `pm clear` removes
  `databases/messages.db`, and `run-as … sqlite3` then writes nothing — the
  seeder reports `conversations: 0` and the shot set is empty. Launch the app
  once after a clear, then seed.
- **A polluted system SMS store leaks into the list.** Threads left by earlier
  test sessions are imported on launch and push the demo roster off-screen.
  Clear `content://sms` and `content://mms` as root before seeding; the app's
  own `sweep_stray_threads` then only has to remove the app-side leftovers.
- **A night-mode switch recreates the activity**, so the tap that follows can
  land while the window is rebuilding; `light` now waits and re-homes before
  the next step. Step 8 relaunches rather than assuming the previous step left
  the inbox in front — the run before it found the notification shade open.

Result: 8/8 checks pass (`verify` matches on every shot), no `MISS` lines.

## The composer's attach dot follows the theme (2026-10-30)

Reported: "in light mode in + icon one dot color not looks good?"

The attach button's badge dot was the one fixed colour in the composer:
`#76D1FF`, sampled from Google Messages' **dark** composer and pinned by
`ComposerAttachDotTest`. On a light pill that pale cyan is nearly the colour of
the field it sits on, so the badge read as a smudge.

It is now a scheme role (`ColorScheme.composerAttachDot = primary`), which also
retires the last hardcoded hex outside the seeds and the avatar palette. Light
gives #0B57D0, dark #A8C7FA, and under Dynamic it follows the wallpaper accent.

A dot colour has no text equivalent, so the composer logs `ComposerDot
color=#RRGGBB` and `test-composer-dot.sh` opens a chat in both themes and compares
them: green reports #0B57D0 and #A8C7FA; the mutation (dot back to the cyan) fails
with "the dot is still the dark-composer cyan in light mode".

## Opening a long chat no longer flashes (2026-10-30)

Reported twice: "in one chat screen I have so many messages ... when I open chat I
see chat flickering every time I open chat". Not reproducible on the emulator —
swiftshader at 60 Hz swallows a one-frame flash — so this was fixed from
measurement, not from watching it. Confirm the visual result on a real phone.

Instrumented cold open of a 300-message thread:

```
7 chunk loads, 8 bottom snaps, 0 anchor restores, in 2.5s
```

Each preload inserted 40 rows above the viewport while the list was parked at the
bottom: the visible rows shift for a frame, then the follow-bottom snap pulls them
back. One flash per chunk, seven per open.

Two changes:

- **Older history loads when the reader reaches the top** of the loaded window
  (`shouldLoadEarlier`, three rows of slack), not while parked at the bottom. A
  reach at the top loads one chunk, capped as before; the "load earlier" button
  still covers the cap.
- **The follow-bottom effect stopped being a 4-second wall clock.** It re-snaps
  only while the newest row's bottom is below the viewport, then stops (10s
  safety cap). That removes the twitch after a picture decodes, and fixes a race
  the old window masked: a slow first query outlived the 4s window, so the chat
  opened at the *top* of the loaded rows.

Script: `test-chat-open-stability.sh` seeds 300 messages and asserts the open
prepends nothing (`ChatPreload` stays silent), lands on the newest message, and
that scrolling to the top does load. Mutation — back to "load whenever parked" —
restores the 7 preloads and the script fails.

## Legacy settings share one sheet colour (2026-10-30)

Reported: "in old UI General settings and Advanced setting background colour is
different".

Only `LegacySettingsScreen` set the Scaffold's `containerColor` to the settings
sheet; `LegacyAdvancedSettingsScreen` and `LegacyAccessibilityScreen` fell back
to the theme background, so opening either changed the page colour under the rows
— the mismatch was one tap deeper than the screen that looked right.

The colour now lives in `LegacySettingsScaffold`, which paints the page for all
three screens, and the app bars keep the same role.

**A per-screen report was tried first and was useless.** Each screen logged
`MaterialTheme.colorScheme.surfaceContainer` itself, so removing the Scaffold's
colour left the report saying the right thing — the same duplication that once
had Diagnostics agree with a broken theme. Now the shared scaffold is the only
place that colour exists: a screen that goes back to its own `Scaffold` reports
nothing at all, and `test-legacy-settings-colours.sh` fails on the missing line.

Testing a pixel value without a screenshot: the scaffold logs
`SettingsColors screen=<name> page=#RRGGBB row=#RRGGBB`, and
`test-legacy-settings-colours.sh` opens both screens and compares the two page
colours (green: `page=#1E1F20` twice; mutation, Advanced back on a plain
`Scaffold`: "no colour reported by advanced settings").

## Regional calendars in every date (#363, 2026-10-30)

Dates can now render in Jalali (Persian), Umm al-Qura Hijri, Hebrew, Buddhist,
Japanese, Indian (Saka) or Coptic, chosen in **Advanced settings → Calendar**,
with "Automatic" as the default: `fa` phones get Jalali, `ar` phones Hijri,
everyone else Gregorian. The picker keeps Automatic first (it is the default,
not a calendar) and sorts the rest by the label on screen, so each language gets
its own alphabet.

No dependency was added. Android ships `android.icu.util` with no
`PersianCalendar` *class*, but `Calendar.getInstance(TimeZone, ULocale)` still
builds one from the `@calendar=persian` keyword: `getType()` returns "persian",
the CLDR month names come out per language, and the digits localize on their own
(۱۴۰۵ for `fa`, ١٤٤٨ for `ar`). Verified on both AVDs, so API 30 (ICU 66) and
API 31 (ICU 69) agree.

Four decisions worth keeping:

- **Gregorian stays on `java.time`.** It is the only path whose CLDR behaviour
  the JVM tests can reach; ICU takes every other calendar. `CalendarSystem`
  encodes this as `icuKeyword == null`.
- **The era is stripped.** CLDR appends one to every non-Gregorian date ("Aban 4,
  1405 AP", "Jum. I 15, 1448 AH"), which is a suffix on every timestamp for
  information the chosen calendar already carries. Japanese is the exception
  (`keepsEra`): its year *is* an era year, so "Oct 26, 8" without "Reiwa" reads
  like a bug.
- **"Same year?" is asked in the displayed calendar** (`displayYear`), not the
  Gregorian one. Around Nowruz the two disagree, and a group label that dropped
  the year on a message from another Jalali year reads as if it belonged to the
  neighbouring label.
- **The picker is its own composable** (`CalendarPickerDialog`). It scrolls, and
  a route screen must never create its own scroll state — `SettingsScrollStateTest`
  catches exactly that.

Deliberately not shipped: the issue also asked for a secondary calendar beside
the primary one on every date. That doubles the width of every timestamp in a
list built for one; defer until someone asks again.

The schedule dialog keeps Material3's month grid, which is Gregorian by
construction — it has no calendar parameter at all. Instead of rebuilding a grid
per calendar, the dialog names the picked day underneath it: "In your calendar:
Kartika 8, 1948" (`chat_schedule_calendar_hint`, hidden for Gregorian, formatted
in UTC because the picker hands back UTC midnight).

Also not wired: **Legacy settings** (`use_new_ui = false`) has no Calendar row.
The choice still applies — rendering is shared — but a legacy-UI user cannot
change it. Add the row there if the legacy surface is ever revived.

Tested by `test-calendar.sh` (14 assertions, green on `emulator-5557` and
`emulator-5558`): seeds a pinned conversation at a fixed instant (2026-10-26,
1405-08-04 Jalali / 1448-05-15 Umm al-Qura), asserts Gregorian by default, then
Jalali in the chat label, the list date and the Diagnostics sample, then Hijri,
then back to Gregorian. `CalendarDatesTest` pins the pure decisions
(storage values, language mapping, era stripping) because ICU cannot run
off-device.

Limitation: `cmd locale` does not exist on either AVD, so per-app language
switching cannot be exercised on-device — the `fa → Jalali` and `ar → Hijri`
mappings are covered by the unit test only, and the script can only walk
Automatic → Gregorian.

## Chat opens from the bottom, like GM (2026-10-30)

Recorded GM opening a chat (`screenrecord` + frame diff): the chat panel rises
**vertically** over the still-visible list with rounded corners — it does not
slide sideways. Ours pushed horizontally like a page change, which is what the
"different from GM" note was about.

`MainActivity`'s `AnimatedContent` now special-cases `list -> chat` as
`slideInVertically` from the bottom, and `chat -> list` as the reverse slide-out.
The incoming chat does not fade while it rises: with `fadeIn` the list showed
through the chat's own bubbles, because the fade applies to the whole layer,
background included.

Still different from GM: GM rounds the chat's top corners for the duration of the
transform; ours is square. That needs an animated clip shape, so it is left out
of this change.

## TODO: bubble sides collapse into one hue under a monochrome wallpaper (open)

Sampled from the reviewer's screenshot (#347, 2026-10-30):

```
bubble fill #FD8D94  (48,993 px)   one side
bubble fill #ED8087  (30,330 px)   the other side
text        #4C0312 / #5D101C
```

Two fills, ~6% lightness apart, **identical hue** — under a salmon/red wallpaper
palette both sides read as "the pink bubble".

Cause: both sides come from wallpaper-tinted roles.

```kotlin
val ColorScheme.outgoingBubble: Color get() = primaryContainer        // accent
val ColorScheme.incomingBubble: Color get() = surfaceContainerHighest // also tinted
```

GM never hits this: outgoing is its accent, incoming is a **neutral grey**, so the
pair is always colour-vs-grey. Fix is to strip the chroma from the incoming fill
(keep its lightness and its `onSurface` ink) so the distinction survives any
palette; outgoing keeps following the accent.

Not done yet — it changes bubble colours under Dynamic, so it needs a decision.
Test when it is done: incoming chroma ≤0.08 and outgoing ≥0.12 across a matrix of
monochrome seeds (salmon, blue, green), plus a readability check on the pair.

## Avatars match Google Messages exactly (2026-10-30, decision)

Raised by the #347 review ("contacts colors not adaptive"). A contrast floor on
the fill was implemented, measured and **removed**: keeping a contact's palette
colour only when it clears 3:1 against the page turned every light-mode chip into
a saturated mid tone (cyan, green, amber, teal, pink, coral, orange and blue are
all below 3:1 on white), and it stopped looking like Messages.

Measured on GM instead: the fills are identical in light and dark
(`#FF63B8` in both), there is no ring, and its own white glyph on pink is
2.58:1. GM leans on chromatic contrast and the silhouette rather than luminance,
and the low-chroma entries (brown, indigo, blue-grey) that genuinely blend on
dark are the price of that look.

So: the palette, the hash-based choice and the night-mode ink stay as they are.
`Components.kt` carries that reasoning, `AvatarThemeResolutionTest` pins it (no
surface-dependent selection may reappear), and the contrast work is reverted in
`6f4f3b7` / `1804388`.

## Themed app icon: filled bubble, lines cut out (2026-10-30)

Two rounds of feedback. First: "in system dynamic the app icon lines are not
showing". The `<monochrome>` layer pointed at the **coloured** foreground, which
draws a filled white bubble with blue strokes for the message lines; a themed
icon tints the whole drawable one colour, so the strokes merged into the fill and
the icon rendered as a blank shape. It was changed to line art — which then read
as the wrong way round: "outside of line be fill with color it was before, lines
should be light color".

Reviewed decision (option A of three rendered): a **filled** bubble with the
three lines **cut out** of it. A monochrome layer is a mask, so "light lines on a
filled plate" can only be expressed as holes — one `evenOdd` path whose line
capsules (the 2.5dp strokes expanded to their outer edge) subtract from the
bubble. Nothing is stroked in that layer; an opaque stroke is exactly how the
blank-shape bug happened.

Limits that are not fixable in the app: the launcher picks both colours (plate
and tint), so in a dark-theme launcher the pair inverts — light bubble, dark
lines. The rendered comparison lives at
`/tmp/opencode/icons/icon-option-a-final.png` (light and dark faces). Verified by
rendering the real `pathData` with `fill-rule=evenodd`, not by mock-up art.

Not reproducible on emulator-5558: themed icons arrived in Android 13 and this
AVD is API 31, so the layer is only exercised on a 13+ device. `ThemedIconTest`
pins the wiring, the `evenOdd` fill, the three capsules at the coloured icon's
line positions, and the absence of strokes. The coloured icon is untouched.

## Chat-details switches match settings (#347 review, 2026-10-30)

## Chat-details switches match settings (#347 review, 2026-10-30)

The reviewer's second point: "switch in chat details is not follows style of other
switches in settings (badly maintained colors)".

They were right about the inconsistency, but the settings rows were the correct
side. Material's default pair in this scheme resolves to a light track with a
dark thumb — which is exactly how Google Messages draws a switch — while the
details screen overrode it with the *inverse* (thumb = primary, track =
primaryContainer). The overrides are gone, so both screens now draw the same
control.

## Hold-Send shrinks the circle, then the calendar (2026-10-30)

Scheduling is reached by holding Send, and the press used to give no feedback:
the calendar simply appeared under the finger. Now the send circle shrinks to
45% over `DURATION_MEDIUM1`, sits small for a beat (the picker opens at
`DURATION_MEDIUM1 + 220ms`), and then the date picker animates in. With the
`Scheduled messages` setting off, holding does nothing at all.

The first attempt at this — a "Schedule" label bubble above the button — was
wrong and was reverted without being pushed; the built behaviour is the shrink,
as described.

Refinements after looking at it: the shrink went from 0.45 (the button nearly
vanished) to 0.8, and the picker now animates itself — `ScheduleDialog` scales
and fades from `TransformOrigin(1f, 1f)`, the corner the send button sits in,
instead of a centred `DatePickerDialog` that just appeared. Making it a plain
`Dialog` needed `usePlatformDefaultWidth = false`: the platform cap is below the
DatePicker's 360dp minimum, which cut the Saturday column off the calendar.

Tests: `ScheduleHoldAnimationTest` (6); `ScheduleLongPressTest` re-pinned to the
hold state. Script `test-schedule-hold.sh` (5) replaces
`test-schedule-affordance.sh`, which pinned the clock button that no longer
exists.

## Owner avatar, and two settings rows without descriptions (2026-10-30)

**The app's own avatar reads the device profile.** The header avatar and the
empty-state avatar were a fixed silhouette with `"sms-launcher"` as a contact
key, so a profile picture set on the phone was never shown. `OwnerAvatar` reads
`ContactsContract.Profile.CONTENT_URI` (`CommonDataKinds.Photo.PHOTO_URI`) and
draws the photo; with no profile photo, or without READ_CONTACTS, it falls back
to the silhouette in the colours each site already used.

**Backup messages lost its description; Import messages keeps its own**
("Restore a backup"), as asked — only the backup row is a bare label.

**Owner avatar testing, honestly:** the fallback was verified on the device (no
profile photo → the same silhouette in the same colours). The photo path could
not be exercised on this AVD: `content query content://com.android.contacts/profile`
returns a *virtual* profile row and `raw_contacts` is empty, and the AOSP Contacts
editor offers "Saving to My Google profile" but never writes a raw contact
without an account. So the positive path rests on the query plus
`OwnerAvatarTest`; set a profile photo on a real phone to see it.

## The conversation list blinked; the cross-fade is gone (2026-10-30)

Reported after installing the build: "sometimes I open chat screen and all chats
become blinking".

The cause was mine: the motion pass wrapped the whole conversation surface —
skeleton, list and empty panel — in a `Crossfade`. A cross-fade keeps both
states composed and draws them at partial alpha, so every row is painted twice
while it runs. Replacing the skeleton with the list, or closing a chat back into
it, therefore looked like the list blinking rather than a transition.

The surface swaps instantly again. Row-level motion stays: `animateItem` on the
conversations, chat rows and the other lists is per-row and does not double-draw
the screen. `MotionPolishTest` now asserts the whole-list surface is *not*
cross-faded, so it cannot come back.

## Cleared notifications stayed cleared; per-conversation bubbles (2026-10-30)

Reported after installing a build on a real device: cleared notifications came
back, and "Mark all as read" left the shade untouched. Two independent causes,
both real:

1. **The re-post had no idea a notification had been dismissed.** `BootReceiver`
   fires on `ACTION_MY_PACKAGE_REPLACED` as well as boot, and `repostUnread`
   re-posted every unread conversation — including ones the user had swiped away.
   It now records the dismissal: every conversation notification carries a
   delete intent (`NotificationDismissReceiver`) that stores "dealt with up to
   now" (`SettingsStore.notifClearedUpTo` / `markNotifCleared`), and the re-post
   skips a conversation whose marker is at or past its newest message. A newer
   message still posts.
2. **Mark all as read never cancelled anything.** `markAllReadSuspend` zeroed
   `unread_count` in the database only, so the notifications for the messages it
   had just read stayed on screen. The ViewModel now calls
   `NotificationHelper.cancelAll` after the update.

**Per-conversation bubbles** are back, as a switch in the chat's details screen
("Show in a bubble", on by default). Android's per-app Bubbles page remains the
app-wide switch; this is the per-thread one, which is what GM offers. It is a
plain `bubble_off_<id>` preference read by
`SmsSupport.show` before attaching bubble metadata.

**Mark all as read vs a live bubble — measured in GM, not assumed.** GM's
notification has a MARK AS READ action, and while a bubble was floating for that
chat: tapping it cleared the row's unread badge, and the notification stayed
posted (`flags=0x1010`, `shortcut=73`) with the bubble still on screen. GM has no
"mark all as read" command in this build (the list has no overflow; the profile
avatar is account-gated), so the per-conversation action is the closest analogue,
and it keeps the bubble. Our sweep therefore skips notifications a live bubble
host owns — a blanket cancel would collapse the bubble, because cancelling a
notification is what closes it.

Tests: `NotificationDismissTest` (5) and `PerConversationBubblesTest` (4);
`BadgeRepostWiringTest` re-pinned to the new `show(context, row.address, …)` call.
Script `test-notification-repost.sh`: message → notification → swipe it away →
`install -r` → still gone → a newer message still posts → Mark all as read
clears the shade.

## QUIK import, pinch-zoom option, list animations (2026-10-30)

**QUIK (QKSMS) backup import.** QUIK 4.3.7 was installed on emulator-5558 and a
real backup taken through its own *Backup and restore* screen — 101 messages,
23 KB, at `/sdcard/Download/quikbackup/backup-20261030003332.json`. The format is
a single object, not an array:

`{"messageCount":N,"messages":[{"type":1,"address":"…","date":…,"dateSent":0,
"read":true,"status":0,"body":"…","protocol":0,"locked":false,"subId":-1}]}`

Three things differ from the sms-ie records the importer already reads: the
messages sit under a wrapper object, `read` is a boolean rather than 0/1, and
`serviceCenter` is omitted when null. `QuikBackup` converts each message to the
sms-ie shape (read → 0/1, type kept as `Telephony.Sms.TYPE`, `date_sent` kept
when non-zero) and `Repository.importQuikFrom` hands the converted records to
`importStaged`, so dedupe, merge/replace, the provider mirror and the transfer
log are shared with the existing importer rather than reimplemented.

QUIK's own screen says "Currently, only SMS is supported by Backup and Restore":
there is nothing else in the file — no MMS, no settings, no blocked numbers — so
"import everything" means every field it does write, which the conversion keeps.

It is the third option inside **Import messages**, not a second row: one import
entry, three formats.

**Pinch to zoom** moved to Inbox settings as a bare switch (no description), sitting
directly above Forwarding. Off means the pointer
handler is not installed at all, so a two-finger drag scrolls the list instead of
being captured by a gesture that would then do nothing.

**Animation** added to the lists that still jumped: Add people, New chat,
Scheduled messages, Spam & Blocked (conversations and messages), Trash
(conversations and messages) and the transfer log. Every list that shows rows
now animates placement.

## Composer pill and the attach badge (2026-10-30)

Two visual matches to Google Messages, both measured off the running app rather
than eyeballed.

**Pill.** GM's composer field is 154px (56dp) tall and rounds to 28dp — half its
height, i.e. a true pill. Ours was already the same height but rounded to 24dp,
which reads as a rounded rectangle next to it. `ComposerShapeTest` pins the pair.

**Attach badge.** The "+" in GM carries a dot on the ring's top-right: `#76D1FF`,
~10dp, overlapping the ring so the ring reads as broken at that point. Ours draws
the same dot with a ring of `inputPill` around it (that ring is what cuts the
icon). The colour is the one composer colour that is not a scheme role, so it
lives in `Theme.kt` as `ComposerAttachDot`; `ComposerAttachDotTest` pins the hex,
the top-right placement, the cut-out ring, and that the badge stays decorative.

## Scheduling is discoverable again (#386, 2026-10-29)

The report: "the app claims you can schedule messages … but I don't see any UI
indicator to do so", from an F-Droid install of 1.0.30. Two things were wrong,
and the second was worse than the report knew:

1. The only way to schedule was a **long-press on Send**, with no hint anywhere.
2. `SettingsStore.scheduledMessagesEnabled` was written by the *legacy* settings
   toggle and **read nowhere** — flipping it changed nothing, which is what
   "even after enabling the option" was hitting.

Hold-Send stays the only way in, as before #386: the answer to the report is
that the gesture exists, not another button in the row. What was actually broken
is still fixed — the preference now gates the gesture instead of being written
and never read, and it is exposed in the new Advanced settings screen rather
than only the legacy one.

The composer's Send circle is **always** on screen, dimmed (alpha 0.38) and
inert while there is nothing to send, rather than shrinking away: round 2 of
#347 hid it and the empty chat row read as unfinished.

Tests: `ScheduleLongPressTest` (3) pins hold-Send, the absence of a clock
button, and the setting that gates it. `AppearanceOptionsTest` now pins the
always-visible dimmed Send.
`AppearanceOptionsTest`'s send-button anchor became a regex instead of the exact
one-line `combinedClickable(...)`, since that call is now multi-line. Script
`test-schedule-affordance.sh`: an empty composer shows no control, typing shows
one, tapping opens the picker, and turning the setting off removes it.

## Bubbles is Android's page again (2026-10-29)

The in-app Bubbles page is gone. Android's per-app Bubbles screen
(`ACTION_APP_NOTIFICATION_BUBBLE_SETTINGS`) already offers the same All /
Selected / Nothing choice for this app, and its answer is what the platform
actually enforces, so keeping ours meant two places deciding the same thing —
exactly the kind of drift that put `#000000` in Diagnostics while the theme
painted `#131314`.

Removed: `ui/BubblesSettingsScreen.kt`, its previews, `sms/BubblePolicy.kt`,
`SettingsStore.bubblesMode` / `bubbleSelectedConversations` (+ their keys),
`SmsSupport`'s gate (back to `NotificationBubble.shouldAttach`), the
per-conversation "Show in a bubble" row in `ContactDetailsScreen`, the
`bubbles` route and its strings. The General settings row keeps GM's label-only
look and now calls `openSystemBubbleSettings(context)`.

Tests: `BubblePolicyTest` and `SettingsBubblesTest` deleted with the feature;
`MotionPolishTest` and `PreviewCoverageTest` no longer reference the page.
Script `test-settings-bubbles.sh` rewritten around the system hand-off: the row
must land in `com.android.settings/*Bubble*`, and flipping the platform switch
off must remove the BUBBLE flag from a real notification.

## Bubbles page polish; one sheet colour for every settings screen (2026-10-29)

Three fixes after looking at the page on the emulator next to GM.

**The icon is the app's own.** It was `ic_launcher_foreground` tinted with
`primary`, which is a monochrome glyph, not the launcher icon. The page now asks
`PackageManager.getApplicationIcon` for the real adaptive icon and draws those
bitmap pixels, keeping the bundled foreground only as a fallback for previews
where there is no launcher icon.

**The cards are GM's size.** Measured off the running GM page: 52dp tall with a
16dp gap. Ours were 68dp with a 12dp gap — the row padding drops 22dp → 14dp
(24dp icon + 14 above and below = 52dp), the gap becomes 16dp, and the title
moves up to `displayMedium` to match GM's oversized heading.

**Every settings screen is the same sheet.** General settings had been
re-skinned to GM's colours while Advanced/Accessibility/Inbox and the
`SettingsScaffold` sub-screens still used the default roles, so the page colour
changed as soon as you navigated. A settings row is now *always* the page
background and a settings page *always* paints `surfaceContainer` behind itself
and its app bar; `LocalSettingsRowColor` (the per-screen override) is gone, so no
screen can drift from another. Verified: Advanced settings measures `#1E1F20`
sheet / `#131314` rows, identical to General settings.

The three choices are real, not decorative — measured from `dumpsys notification`
on emulator-5558 with the platform bubbles permission ON: under "All
conversations", `flags=0x1010` (BUBBLE|AUTO_CANCEL) and `shortcut=conversation_61`;
under "Selected conversations" with 61 picked in its details screen, the same
`0x1010`, while an unpicked conversation gets `flags=0x10` and `shortcut=null`;
under "Nothing", no bubble at all. The details switch also wrote
`<set name="bubble_selected_conversations"><string>61</string></set>` when
toggled, which is the value the policy read.

## Bubbles page, settings colours, GM-per-conversation bubbles (2026-10-29)

Three rounds of feedback, each checked against Google Messages on emulator-5558
rather than guessed.

**The settings sheet was too black.** GM paints its General settings as a raised
sheet (`#1E1F20` — verified pixel-for-pixel) with the rows *inset darker*
(`#131314`) and a 2dp gap between them. The page and row roles were already
right; the black band was the **top app bar**, which Material 3 defaults to the
page background (`#131314`). It now takes `surfaceContainer` too, so the title
band, the gaps and the status bar are all `#1E1F20` and only the rows are
`#131314`. Both colours are logged as `SettingsColors page=#… row=#…`.

**"Bubbles" is a page, not a dialog or a subtitle.** GM's row is the bare label
and opens a full sub-screen: back arrow, oversized title, the app's own icon and
name, then three outlined choice cards with no descriptions — the selected one
filled `#2E3133`, outlined in the accent and tinted. Ours mirrors that
(`ui/BubblesSettingsScreen.kt`), on a `bubbles` route at depth 3, and the row
carries no subtitle.

**All three choices work**, not just on/off:
`SettingsStore.bubblesMode` is `all` / `selected` / `none`, and the set is read
through one function — `sms/BubblePolicy.allows(mode, selected, conversationId)`
— which `SmsSupport.show` consults before attaching bubble metadata. Under
`selected`, the conversation's own details screen grows a "Show in a bubble"
switch (`ContactDetailsScreen`), shown only in that mode so it is never a dead
control. The platform's bubbles permission remains a separate gate.

Tests: `BubblePolicyTest` (6) pins the three modes, the empty pick, a null
conversation and an unknown future mode; `SettingsBubblesTest` (9) covers the
label-only row, the route and depth, the three choices, the per-conversation
switch and string parity across all 13 locales; `BubblesSettingsPage` is
state-hoisted so `BubblesPreviews.kt` can render it without a ViewModel and
`PreviewCoverageTest` stays green. 1053 tests, 0 failures. Scripts:
`test-settings-bubbles.sh` drives the page (three options, `Nothing` stored,
bubble flag gone with the platform permission still ON) and
`test-fresh-defaults.sh` covers the new-user defaults.

## New-user defaults, a Bubbles row, and Google Messages' settings colours (2026-10-29)

Four things, all from comparing against Google Messages on emulator-5558.

**Defaults for a fresh install.** A first-time install now starts on the
redesigned UI and **DM Sans**. The UI switch already defaulted to the new
screens (`prefs.getBoolean(KEY_USE_NEW_UI, true)`) — only its doc comment
claimed legacy was the default, so that was corrected rather than the code. The
font needed a seed: `SettingsStore` is now told apart a *new* install from an
*updated* one by `firstInstallTime == lastUpdateTime`, and writes
`font_family=dm_sans` once when the package is new and nothing is stored. An
update therefore never restyles the app under someone who never touched the
setting, and an explicit choice always wins. The getter's fallback stays
`FONT_SYSTEM` so only the seed moves a new user.

**"Bubbles" in General settings**, as GM lists it under the notification rows.
`SettingsStore.bubblesMode` (`all` | `none`, default `all`) gates the bubble
metadata in `SmsSupport.show`: `convoId?.takeIf { bubblesWanted &&
NotificationBubble.shouldAttach(…) }`. The platform's own bubbles permission is
a separate gate and still applies. GM's third choice ("only selected
conversations") is not implemented — it needs a per-conversation opt-in that has
no UI yet.

**Settings colours.** Measured off GM's General settings: the sheet is a raised
page `#1E1F20` with rows inset at `#131314` (dark), the inverse of our previous
look (page `#131314`, rows `#1B1B1D`). The screen now paints
`surfaceContainer` behind rows and publishes `background` to `SettingsRow`
through `LocalSettingsRowColor`, so the legacy settings screen keeps its old
role. Both colours are logged as `SettingsColors page=#… row=#…` — pixels have
no text equivalent, so the script asserts the pattern from logcat instead of a
screenshot.

Tests: `FreshInstallDefaultsTest` (7), `SettingsBubblesTest` (7) covering the
pref default, the notification gate, the row + chooser, the colour roles, the
log line, and string parity across all 13 locales. Scripts
`test-fresh-defaults.sh` (fresh install seeds dm_sans + new settings UI; a
reinstall over the package does NOT) and `test-settings-bubbles.sh` (row and
subtitle, `#1E1F20`/`#131314`, bubble flag with the choice `all`, no bubble
flag after `none`, choice survives a restart).

Answering a side question while doing this: Google Messages' own settings could
not be opened from its UI because (a) another app held the default-SMS role, so
GM showed "To use Messages, make it your default SMS app" and disabled its
menus, and (b) even with the role, the profile avatar that now hosts Settings is
an account gate and this AVD has **0 accounts**. `am start -n
com.google.android.apps.messaging/.ui.appsettings.ApplicationSettingsActivity`
opens it regardless, which is how the colours above were measured.

## Pill and avatars re-based on Google Messages' measured colours (#347 round 3, 2026-10-29)

The round-2 palette read as ugly on a muted wallpaper: the Start chat pill went
`primary` — a solid accent slab that turns dead grey when the wallpaper's
primary is dim — and Dynamic harmonized every avatar 25% toward that accent,
which desaturated the bright GM chips into near-black mud on a slate wallpaper.

Both were re-measured off Google Messages running on emulator-5558, sampled
from screenshots rather than eyeballed:

| Element | GM light | GM dark |
|---|---|---|
| Page background | `#FFFFFF` | `#131314` |
| Top bar | `#F0F4F9` | `#1E1F20` |
| Start chat pill fill | `#D3E3FD` | `#0842A0` |
| Start chat pill ink | `#0842A0` | `#D3E3FD` |
| Avatar fills | `#AF5CF7` `#FA903E` `#4ECDE6` `#FF63B8` | identical |
| Avatar glyph | `#FFFFFF` | `#202124` |

So the pill is the scheme's **primaryContainer** (GM's pill is exactly our light
`primaryContainer` and our dark `primaryContainer`/`onPrimaryContainer` pair),
with `primary` as the ink on a light container and `onPrimaryContainer` on a
dark one. Confirmed pixel-exact after the change: the app paints
`#0842A0` + `#D3E3FD` in dark and `#D3E3FD` + blue ink in light.

Avatars are back to the fixed GM palette in every mode — the theme only flips
the silhouette ink, white on a light scheme and `#202124` on a dark one, through
one function (`ui/Components.kt: avatarGlyphInk`). `avatarsFollowTheme`,
`LocalThemedAvatars`, the HSL harmonizer and `avatarFill`/`avatarOnFill` are gone;
Diagnostics now reports `Avatar ink: #RRGGBB on the fixed GM palette`, resolved
through that same function, so the report cannot disagree with the paint.

Tests: `StartChatPillColorTest` (9, pins the GM hex values per theme),
`AvatarThemeResolutionTest` (6, rewritten: fills fixed, ink flips, one rule),
`ConversationListWiringTest` anchor updated, `DynamicAvatarHarmonizeTest`
deleted with the feature. Scripts re-pinned: `test-start-chat-colours.sh`,
`test-avatar-theme-dynamic.sh`, `test-347-dynamic-colors.sh` (its three seeded
pairs and its avatar line).

Still open for a decision: the palette list still carries 11 Material-500 fillers
(`#FF9800`, `#2196F3`, `#4CAF50`, `#607D8B`, …) that GM never shows. GM appears
to use only the first five entries, so trimming to those would match GM exactly
at the cost of more contacts sharing a colour.

## Opening a chat full-screen retires its floating bubble (#354 round 3, 2026-10-28)

The reporter's third follow-up: with a conversation bubbled and then hosted
collapsed (open the bubble once → Home collapses it to a floating icon while
its activity task keeps hosting), opening that conversation full-screen left
the bubble floating over the chat it duplicated. Root cause: the chat's
mark-read dismissal (`clearConversationNotification`) is *deferred* for any
conversation a live bubble host owns, and the ordinary launch-path clears —
by conversation id in the list, by address hash on `open_conversation_address`
launch — never touch the hosted bubble either.

New `NotificationHelper.retireBubbleForFullChat(context, conversationId)`
(SmsSupport.kt): releases the held conversation from `BubbleHost`, then
cancels the notification (plain id + `"failed"` tag) — cancelling a
notification is what collapses its bubble. Wired into both in-app open paths
in MainActivity: the list row's `onOpenConversation` (both UIs) and the
`open_conversation_address` launch, each called only after the conversation id
is resolved and only on non-bubble launches.

Tests: `NotificationBubbleFullChatRetireTest` (BubbleHost lifecycle + wiring
anchors). Script `test-bubble-fullchat.sh`: bubbles on → message → bubble
floats → hosted → Home-collapse → full-screen open by address → asserts the
bubble surface AND its notification are gone; pre-fix it fails both
(verifed via probe on the stashed build: `bubbles=3 notif=live`).

Pre-existing on emulator-5558 this round (not touched by the change, present
on the pre-fix build identical): `test-notification-bubbles.sh` FAILs on
largeIcon/BubbleIcon (logcat `-s BubbleIcon:D` shows no record for a fresh
sender) and on "Back leaves the bubble open" (Back collapses/resolves the
bubble to gone instead of its floating icon). Both emulated flows worked 2
days ago; treat as AVD drift and re-verify before debugging app code.

## Badge survives reboot and app update; card-mask digits; dialog punctuation (#345 round 2, 2026-10-26)


Three fixes for the follow-up comments on #345 (Samsung A54, Persian locale,
One UI 8.5):

1. **Badge dies after reboot / app update.** A boot and an app update wipe the
   notification shade, and the launcher badge sums the numbers of the app's
   live notifications — unread messages survived in the database but lost
   their badge ("the phone turned off and on again; the counter no longer
   shows any number"). New `sms/BootReceiver` (non-exported,
   `BOOT_COMPLETED` + `MY_PACKAGE_REPLACED`, `RECEIVE_BOOT_COMPLETED`
   permission) calls `NotificationHelper.repostUnread`: one **silent**
   re-post per unread conversation, via `show(silentRepost = true)` (no
   sound, no full-screen wake). It is deliberately NOT wired to onResume —
   a re-post there would resurrect notifications the user dismissed.
   `Repository.unreadForRepostBlocking` selects the same rows the receive
   path posts for (not deleted, not blocked, unread, non-empty snippet).
2. **Card-mask digits reorder inside Persian text.** `5022-29xx-xxxx-9227`
   broke into fragments around the strong-LTR `x` masks and only read
   correctly once selected. `BidiText.NUMBER_RUN` now swallows `xX*` so a
   masked card stays one LTR isolate (verified against the reporter's
   verbatim Pasargad body).
3. **Dialog punctuation parked at the visual start.** On a Persian-locale
   device every window is RTL while this app's strings are English (no
   values-fa yet), so the mark-all-read dialog's trailing "?" painted at the
   visual start. New `directionalStyle()` in `Components.kt` paints dialog
   copy in the string's own strong direction (both settings UIs) and logs
   `DialogBidi dir=Ltr|Rtl` — the paint order itself is invisible to a
   dump, so the direction is reported like BubbleDirection/ComposerDirection.

Tests: `BadgeRepostWiringTest`, `DialogDirectionTest`, and two new
`BidiTextTest` cases (masked cards, the verbatim Pasargad body). Scripts:
`test-badge-reboot.sh` (real arrivals → `adb reboot` → shade re-posted with
the same per-conversation numbers → `adb install -r` → re-posted again),
`test-bidi-card-numbers.sh`, `test-dialog-rtl-punctuation.sh`;
`test-notification-badge.sh` gained the reporter's "6 messages from one
number" case (six arrivals leave `number=6` on the sender notification, so
a launcher-side 0 with the in-app row at 6 is the launcher's rendering, not
the app's count). Pre-fix build: bidi script 4 FAIL, dialog script 2 FAIL,
reboot script FAIL on both re-post assertions (after reboot AND after a
same-version reinstall, verified by updating the device with the pre-fix
APK). Post-fix: all green on emulator-5558, plus 11 PASS
(test-notification-badge), 16 PASS (test-mark-all-read-confirm), and
test-blocked-badge / test-bidi-persian-amount / test-bidi-bank-time /
test-rtl-direction / test-no-network-permission all pass.

Not fixed in this round (reporter follow-up needed): the missing-SMS +
~7h timestamp skew (needs the reporter's logs and a default-handler
confirmation — suspect a non-default-handler import gap or SMSC skew;
`requeryFromSystem` only runs when `needsInitialImport`), and
"6 messages → badge 0" on the launcher side (the app-side number is now
proven correct). values-fa translation would fix the whole English-in-RTL
window class at the root.

## Blocked senders no longer leak into the icon badge (#345, 2026-10-25)

A launcher badge sums the numbers the app's live notifications carry, and the
count a thread publishes is its own unread total. Blocking a sender left its
notification alive: the messages it counted stay unread in Spam & blocked, and
the messages that follow a block are never posted (the receiver files them
silently), so nothing ever replaced or cancelled the number. The icon kept
counting a sender the user had explicitly silenced.

`Repository.blockNumber` now cancels every notification the sender owns —
one per matching conversation row (both address spellings, the same rows
`setConversationBlockedForAddress` flags, via `blockedConversationIds`) plus the
address-hash id `NotificationHelper.show` falls back to when no conversation row
existed — through the new `NotificationHelper.clearBlockedConversationNotifications`.
Both the plain id and the `"failed"` tag are cancelled, and an id a live bubble
host owns is skipped, exactly like `clearConversationNotification`.

Tests: `BadgePolicyTest` pins `idsToDismissOnBlock` (every conversation id, the
hash fallback, dedupe of Long→Int collisions, empty input) and
`BlockedBadgeDismissTest` anchors the wiring (blockNumber calls the helper,
the helper cancels both tags, skips held bubbles, and queries the same address
rows the flag uses). Script `test-blocked-badge.sh` receives two SMS, blocks the
sender from the conversation row sheet (not the chat — opening the chat would
mark it read and dismiss the notification, masking the bug), then asserts the
live notification id is gone, a later SMS from the blocked sender posts no
number, all messages survive in the folder, and the flag is set. Pre-fix build:
2 of 6 FAIL (`notification for id N still live`, `posted number=2`). Post-fix:
6/6 PASS on emulator-5558.

AVD note from this session: `Pixel_AOSP12_AOSP31`'s ramdisk.img had been
re-patched as a **gzip** cpio; this kernel accepts only the legacy-LZ4 framing,
so first-stage `init` aborted with `Failed to mount required partitions early`
and the guest reboot-looped forever (gray window, adb permanently `offline`).
The pristine `x86_64/ramdisk.img` from `x86_64-31_r05.zip` boots fine, and this
image's adbd works without the `persist.sys.usb.config=adb` rewrite — so leave
the stock LZ4 ramdisk in place. `adb root` gives uid 0 (userdebug) which covers
the `su -c` paths, and `run-as` covers the rest.

### The other half of #345 — Saman's split balance — verified against the report

The screenshots on the issue (which only became readable late, from the
`user-attachments` URLs in the issue body) show two distinct problems on
**v1.0.30**: a launcher badge of 4 while the inbox sums 30 unread messages
(the per-conversation count), and a Saman balance painted as
`78,556 مانده ,010`. The badge half is the `BadgePolicy.badgeCount` change
already on `Develop` (v1.0.31); the balance half is `BidiText.isolateNumberRuns`,
which already permits ASCII **and** Persian digits with ASCII, Arabic and
Arabic-Indic separators — but the issue's own string was only covered in the
Persian-digit form. `BidiTextTest.isolatesAPersianLineBalanceWrittenInAsciiDigits`
and the new section of `test-bidi-persian-amount.sh` (seeded with the
photographed body verbatim, 7/7 PASS) pin the ASCII form, so the label cannot
land inside the amount again. What is left for #345 is a release: `9e63840`,
the v1.0.31 badge change and this block fix are all unreleased.


## Start chat pill back to the v1.0.30 colours (2026-10-25)

Feedback: the "Start chat" pill's background and text no longer matched the
v1.0.30 design. That was true — #347 had moved it from `secondaryContainer` +
`primary` to Material's FAB pair `primaryContainer`/`onPrimaryContainer` to fix a
wallpaper palette that made it dark-on-dark. In the seeded themes that swap is
plainly visible: light went from blue-on-pale-blue to near-black navy on a
slightly different blue, dark from light-blue-on-grey-blue to near-white on a
vivid blue.

The pill is back on the v1.0.30 pair: container `secondaryContainer`, content
`primary`. The legibility fix moved into the content rule instead of the pair —
`startChatContent` falls back to `onSecondaryContainer` only when `primary` on
`secondaryContainer` drops below 3:1 (the AVD wallpaper palette: 2.14:1 before).
Seeded light/dark/AMOLED/high-contrast themes all keep `primary`, and
Diagnostics still reports the pair the FAB paints with.

Tests: `StartChatPillColorTest` (5: seeded themes keep the v1.0.30 pair, high
contrast too, a dim wallpaper primary falls back, every resolved pair >= 3:1,
contrast helper sanity). `ConversationListWiringTest` now pins the new
definition. Script `test-start-chat-colours.sh` reads Diagnostics for
light/dark/amoled and compares against the exact seeded pairs — 3/3 FAIL on the
pre-fix build, 3/3 PASS after. `test-dynamic-theme.sh` still passes 5/0, so the
wallpaper fallback is covered too.

## Undo follows LIFO after consecutive swipes (#374, 2026-10-25)

Issue #374: archive six chats in a row and the one Undo snackbar you can see
restores the *first* one. Root cause was Material's `SnackbarHostState`: every
swipe launched its own `showSnackbar` call and those queue **FIFO**, so the
visible snackbar described the oldest action (and the remaining five appeared
one after another, oldest first). The screen now owns the order:

- `UndoStack<T>` (`ui/UndoStack.kt`) is the LIFO stack of pending actions.
- One presenter coroutine shows only the newest entry, cancelling the snackbar
  it replaces (`cancelAndJoin`), so a new swipe never queues behind the old one.
- Undo pops the newest action; the next entry is then offered, so repeated
  Undo keeps walking back. Closing the snackbar (timeout or swipe-away) clears
  the whole window, so stale actions cannot resurface later.
- Every swipe action (archive, delete, mark read/unread, pin, block) and both
  bulk actions go through the same stack.

Tests: `UndoStackTest` (LIFO order, peek does not consume, clear) and
`UndoSnackbarWiringTest` (one snackbar call, replacement cancel, all five swipe
handlers record through `showUndo`). Script `test-undo-lifo.sh` archives two
seeded chats back to back and asserts the *newer* one returns from a single
Undo — it fails 2 assertions on the pre-fix build and passes 8/8 after.

The script reads archive state from sqlite instead of negative uiautomator
dumps: a "row is gone" check costs three dumps (~10s) and outlives the snackbar,
which is what made the first draft report "no Undo snackbar" on a working app.

## Pinch-to-zoom that feels like Google Messages (#348, 2026-10-24)

The report: "not working like GM — I am not able to zoom pinch easily". Two
separate faults, both reproduced with a real two-finger gesture on the emulator:

- **The list ate the pinch.** `Modifier.transformable` on the LazyColumn lost the
  gesture to the list's own scroll: as soon as one finger moved, the scrollable
  consumed the pointers, and `detectTransformGestures` cancels when its changes
  are consumed — for the entire touch sequence. A real pinch starts with one
  finger landing a few milliseconds before the other, so that was the *normal*
  case: the chat only zoomed when both fingers landed on the same frame. The
  handler now watches in `PointerEventPass.Initial`, where it sees two-finger
  events before the scrollable can take them, and consumes them while zooming.
  Two-finger events that keep the finger distance unchanged are not consumed, so
  a two-finger drag still scrolls.
- **The magnitude was thrown away twice.** `transformable` only counts from the
  frame that beats the touch slop, and the start spread lived inside the
  `pointerInput` block, which Compose restarts whenever its lambda changes — and
  this chat recomposes on every zoom step. A 3.3x finger spread therefore moved
  the text 1.19x. `ChatZoom.pinch` measures the ratio from the spread at the
  moment the second finger landed, and `ChatZoom.Pinch` keeps that baseline
  outside the restartable block.

Measured against Google Messages (messages 2023.05.29 on a `google_apis` AVD,
same 1080x2400@420 screen, same injected gestures):

| gesture | Google Messages | Messages before | Messages now |
|---|---|---|---|
| both fingers land together, spread 3.3x | text 112px -> 346px (≈3.1x) | 119% | 250% (the ceiling) |
| one finger drags first, then pinch 3.3x | text 112px -> 346px | no zoom at all | 250% |
| 1.5x spread | — | 105% | 150% |
| pinch in | no change observed | 100% | 70% (the floor) |

So the gesture now matches GM on the two cases that were broken. The remaining
difference is the ceiling: GM reaches at least 3.1x where this app stops at
2.5x, so the same pinch grows visibly less. GM also did not shrink on a
pinch-in in that build; the 70% floor and the one-tap reset stay as they are.

Tests: `ChatZoomTest` (+3: spread, pinch ratio, the baseline surviving a restart),
`ZoomWiringTest` (the transformable assertions now assert the Initial-pass
handler and the consumed two-finger events). Script
`test-chat-pinch-zoom.sh` finally tests the *gesture*: `adb shell input` can only
inject one pointer, so it writes a real two-finger pinch to the emulator's
touchscreen node with `sendevent`. Fails 4/4 of the pinch cases on the old build
(1.19x and no zoom at all).

Emulator gotcha for the next person: the AVD exposes `virtio_input_multi_touch_1`
… `_11`, and **only `_1` is the touchscreen**. Writing to any other node is
silently ignored, which looks exactly like a broken pinch — half an hour went
into that. The script picks `_1` explicitly.

## Per-message RTL/LTR text direction (#362, 2026-10-24)
Issue #362: Persian messages in an English-locale app were laid out as if they
were English — lines hugged the left of the bubble and mixed Persian/English
text did not match Google Messages. Two different rules, because the two places
answer different questions:

- **Message text** — `BidiText.direction(text)`: the first and last strong
  characters decide. Weak characters never vote, so a trailing "!" or a phone
  number at the end is ignored; when the two ends disagree the **last** one
  wins, so "Order 48291 تکمیل شد" is laid out as Persian and "سلام OK" as
  English. The bubble paints through that value (`TextStyle.textDirection`).
- **Composer** — `BidiText.firstStrongDirection(text)`: Unicode P2, the first
  strong character alone, so the caret and the lines flip as soon as a Persian
  word is typed and do not flip back when an English word is appended.

`isolateNumberRuns` now decides through `direction()` too, so the isolate
transform and the painted base direction can never disagree (first strong was
Latin but last strong Persian used to render RTL with no isolates). Also fixed:
`BidiText`'s direction helpers are now unit-testable rather than a private
boolean.

Tests: `BidiTextDirectionTest` (9) — both rules, punctuation/digit immunity,
mixed ends, no-strong-character fallback, and the isolation/direction
agreement; `BidiTextTest.remapShiftsStyledRangeOverIsolates`'s fixture now ends
in Persian (it was mixed, so the new rule lays it out LTR and correctly
isolates nothing). Script `test-rtl-direction.sh` (10/0) drives the real UI and
asserts the `BubbleDirection` / `ComposerDirection` logcat markers the app emits
from the exact `TextStyle` it paints with. Fails 4/10 with the old
first-strong-only rule and a pinned-LTR composer. The composer case enters
Persian through the `sms:?body=` share path, since `adb shell input text` is
ASCII-only — a DB-seeded draft does not work, see below.

**Found, not fixed (separate bug):** `ChatScreen`'s draft restore is a lambda
literal that is never invoked — `if (convo != null && !draftLoaded) { { … } }` —
so a saved draft is never put back in the composer on re-open. It is why the
script seeds the composer through a share intent instead of the database.

### Follow-up from the issue thread (#362, 2026-10-26)
The reporter came back with real Persian broadcasts where the rule above still
picked the wrong direction:

- **Links voted.** `📣ارسال تپسی‌شاپ رایگان شد … l.tpshp.co/3lDXoA` is Persian,
  but the link's Latin letters are strong and sat last, so the *last*-strong
  rule laid the whole bubble out LTR. `direction()` now ignores link ranges:
  `BidiText.linkRanges` recognises both shapes an SMS carries — with a scheme
  or `www.`, and bare like `11r.eu/t` / `l.tpshp.co/3lDXoA`. A bare host needs
  a dot and a two-letter TLD, so "e.g" is not a link and still votes.
  `Linkify.WEB_URLS` remains the authority on what is *tappable*; this is only
  the direction side of the same question.
- **A line of nothing but numbers or a link was still laid out in the
  paragraph's direction.** `کد ورود …\n85904\n\n@tabdeal.org #85904\nلغو11`
  pushed the OTP and the handle line to the wrong edge and reordered them
  against their own reading order. `isolateNumberRuns` now pins any line with
  no strong character outside a link as one LTR run, and skips the per-number
  isolates inside it (the line isolate already covers them — nesting a second
  one changed nothing).

- **Emoji voted LTR.** A second comment on the same thread: "it also sees
  emoji as LTR characters, so it gets whole of my 100% Persian message as an
  LTR message". It does — `Character.getDirectionality(char)` reports a *lone
  surrogate* as `DIRECTIONALITY_LEFT_TO_RIGHT`, and an emoji is a surrogate
  pair, so `📣` at the end of a Persian line was the last strong character.
  Flags are worse: two regional indicators, which Unicode really does class
  `L`. Only letters vote now (`Character.isLetter(codePoint)`), and the scan
  walks **code points**, so a whole emoji is neutral instead of two LTR
  halves. Reproduced with a throwaway `java Dir.java` before changing anything:

      D83C L  HIGH SURROGATES D83C
      1F4E3 . CHEERING MEGAPHONE      (only via the int overload)

`Isolated` now carries `direction` and `ltrLines`, so the count the script
asserts is the one the transform actually produced instead of a second,
re-derivable guess. `styledBody` logs it as
`BubbleBidi: dir=Rtl|Ltr ltrLines=<n>` (the layout itself is unreadable from a
dump, same reason `BubbleDirection` exists).

Tests: `BidiTextDirectionTest` (+3: links don't vote, both link shapes, `e.g`
still votes; emoji at either end; the composer's emoji trap) and `BidiTextTest`
(+3: the issue's OTP/handle message, the bare-link broadcast with its
`ltrLines` count, an emoji-only line). `test-rtl-direction.sh` grew from 10 to
**20** cases — three "link does not vote" bubbles, three "emoji never vote"
bubbles and four `bidi_case` assertions on `BubbleBidi`'s `ltrLines`, one of
which must stay at 0 so the pinning cannot be over-applied. Reverting just the
three rules gives **14 passed / 6 failed**, and exactly the new cases fail;
with the rules back, 20/0.

**Unrelated trap found while running it:** `scripts/env.sh` still defaulted
`ANDROID_SERIAL` to `emulator-5554`, the retired 1080x2400 AVD, while both
AGENTS.md files document `emulator-5558` as the standing default. Every script
therefore sat silent on `adb wait-for-device` — no error, no output, forever.
Default is now 5558 and `env.sh` fails loudly with the connected-device list if
the serial is not attached.

## "Mark all as read" asks first (#355, 2026-10-23)

Issue #355: a user tapped the row while reaching for Notifications and every
unread badge vanished with no way back. The row acted immediately and only
toasted afterwards.

- Both settings UIs (`ui/SettingsScreen.kt` and the legacy `SettingsScreen`)
  now open a confirmation instead of marking read: title "Mark all as read?",
  body "Unread badges will be cleared on every conversation. This can’t be
  undone.", Cancel / Mark all as read. `vm.markAllRead()` and the success toast
  moved into the confirm branch, so backing out changes nothing.
- Two new strings in `strings_settings.xml` × 13 locales
  (`settings_mark_read_confirm_title`, `..._message`).

Tests: `MarkAllReadConfirmTest` (4) — the row only opens the dialog, the single
`markAllRead()` call sits in the confirm branch, cancelling has no side effects,
and the dialog carries its title + body. `test-mark-all-read-confirm.sh`
(16/0) seeds an unread conversation and, in **both** settings UIs, asserts the
dialog appears, the DB badge is still 1 while it waits and after Cancel, and 0
after confirming. Fails on the pre-fix build ("tapping the row marked read
without asking").

## "Theme colours for avatars" switch removed (2026-10-23)

Follow-up to #347. The dynamic (wallpaper) theme made the fixed per-contact
palette the only thing on screen not derived from the wallpaper, so dynamic now
always themes avatars: `avatarsFollowTheme(mode)` in `ui/theme/Theme.kt` is the
one rule, `MessagesTheme` publishes it through `LocalThemedAvatars`, and every
fixed mode (light/dark/amoled/system) keeps the Google-Messages palette.

Since that left the switch dead under dynamic and marginal elsewhere, the row,
the `avatarThemeColors` preference, its `SettingsSearch` entry and its two
strings (× 13 locales) are gone. Diagnostics gained `Avatar fill: theme
(dynamic)` / `Avatar fill: palette (per contact)`, read through the same
function the theme paints through, so the rule stays assertable without a
screenshot.

Tests: `AvatarThemeResolutionTest` (5) — dynamic only, fixed modes keep the
palette, the theme and Diagnostics both go through the shared function, and the
switch is gone from both UIs, search and `SettingsStore`. `AppearanceOptionsTest`
dropped its three avatar-toggle assertions. `test-avatar-theme-dynamic.sh`
asserts no avatar row in either UI and reads the Diagnostics line under dynamic,
system and amoled.

## Send circle is permanent again (2026-10-23)

Feedback after the rc2 build: "how send button was showing in v1.0.30 build,
change it to that — currently when I am typing then only send button showing but
I want to show it everytime". So the #347 decision to drop the button from an
empty composer is reversed:

- `InputBar` always draws the 48.dp circle in `primary`/`onPrimary`, exactly the
  1.0.30 look; nothing shifts when the first character is typed.
- It is only *live* when there is something to send
  (`canSend(draft, hasAttachments)` in `ui/ComposerSend.kt`), so an empty tap
  cannot fire a send and long-press-to-schedule stays text-only. The dump
  reports the difference as `enabled="false"` on the node carrying `content-desc="Send"`.

Tests: `ComposerSendTest` (6) — empty/whitespace false, text or a staged picture
true, cleared false again; `AppearanceOptionsTest` and `PendingMediaWiringTest`
keep watch on the wiring. `test-composer-and-appearance.sh` — 6/0, and it fails
on the pre-change build ("Send is missing from an empty composer").

## Native conversation bubbles (#354, 2026-10-23)

A user asked for Google Messages-style chat bubbles: open a conversation in a
floating bubble from its notification, read and reply there, one bubble per
conversation, on/off through Android's own notification settings.

What the platform actually requires, checked against the AVD (`dumpsys
notification`, `dumpsys shortcut`) rather than assumed:

- The launched activity must be `allowEmbedded` **and** resizable. `MainActivity`
  now declares both; it hosts the chat already, so there is no second chat
  activity to keep in step with the theme/lock/nav decisions.
- A notification only bubbles when it references a **published long-lived
  shortcut**. `NotificationBubble` publishes `conversation_<id>` (short label =
  sender, `Person`, `setLongLived`) and the poster sets `setShortcutId` +
  `addPerson` + `setBubbleMetadata`.
- **The app cannot set `NotificationChannel.setAllowBubbles`**: the platform
  overrides it with `DEFAULT_ALLOW_BUBBLE` for every channel an app creates
  (`PreferencesHelper.createNotificationChannel`), which is why an initial
  attempt to force it produced `mAllowBubbles=-1`. Bubbles are enabled by the
  user (notification's "bubble" chip, or Settings → Notifications → Bubbles),
  which is exactly what the issue asked for. The notification stays a normal
  one until then.
- `BubbleMetadata`'s PendingIntent **must be mutable** — an immutable one makes
  `notify()` throw `IllegalArgumentException: PendingIntents attached to
  bubbles must be mutable`, and `SmsReceiver` swallows receiver exceptions, so
  every message notification silently vanished. The launch intent is explicit
  (component + package + per-conversation data URI) to keep the mutable flag
  safe, and shortcut updates are rate limited (10/interval here), so a shortcut
  is published at most once per conversation and a failure degrades to a plain
  notification instead of losing it.
- **Cancelling a notification cancels its bubble**, and the chat dismisses its
  notification as soon as it is read. `BubbleHost` records the conversations a
  live bubble is showing; `clearConversationNotification` defers the dismissal
  until the bubble host finishes (its `onDestroy` with `isFinishing`).
- In a bubble the chat is the root, so back finishes the activity (collapsing
  the bubble) instead of navigating to the conversation list, and the route
  starts at `"opening"` so the inbox never flashes inside the bubble window.

Tests: `NotificationBubbleTest` (policy: id required, sender must be
replyable) and `NotificationBubbleWiringTest` (manifest flags, shortcut +
metadata wiring, the mutable PendingIntent trap, the deferred dismissal,
Diagnostics reporting). Diagnostics now prints
`Bubbles: allowed by <channels>` and `Bubble shortcuts: <ids>`, read from the
platform instead of re-derived.

Script `test-notification-bubbles.sh` — **12/0** on `emulator-5554` (SDK 35):
notification carries `shortcut=conversation_<id>`, the shortcut is published
and long-lived, bubbles-off leaves an ordinary notification, bubbles-on flags it
`BUBBLE` and shows a bubble surface, the bubble intent opens the chat without
cancelling its notification, and back dismisses both. **3 FAILs** with the
metadata attach removed (rebuild + reinstall) and **1 FAIL** with the
`BubbleHost` guard removed, so the assertions are not vacuous.
`test-notification-actions.sh` 11/0, `test-notif-dismiss.sh` all pass,
`test-grouped-notifications.sh` 18/1 (the pre-existing "number is not 1" badge
assertion, identical on the pre-change APK).
`test-notification-channels.sh` is 7/7 failing before and after: the script
submodule already describes the not-yet-implemented "every conversation owns a
channel" work, unrelated to bubbles.

Not done, deliberately: the bubble's avatar is the app icon, not the contact's
picture. Shortcut and bubble icons have to be bitmaps
(`TYPE_URI`/adaptive-bitmap is what the platform asks for), so a per-contact
avatar means drawing the existing letter avatar into one; the bubble's title
already carries the contact name. Android 10 (API 29) also stays
notification-only: bubbles there need `documentLaunchMode="always"`, and on the
launcher activity that spawns a duplicate task on every launcher tap.

## Appearance feedback on the rc2 build (2026-10-21)

From @Astrid-starr on #347, after trying the dynamic theme:

- **The "Start chat" pill was the wrong colour.** It used
  `secondaryContainer`, which a wallpaper palette can turn into a dark slab. It
  now uses Material's FAB pair, `primaryContainer`/`onPrimaryContainer`
  (`startChatContainer`/`startChatContent` are still defined once and reported by
  Diagnostics). On the AVD's palette that is 13.29:1.
  *(Reverted 2026-10-25: the settled design is v1.0.30's pair — see the top
  entry. The wallpaper legibility fix is now the content fallback.)*
- **A faded send button read as broken.** With nothing to send there is now no
  send button at all, like Google Messages; it appears the moment there is text
  or a staged picture.
- **Avatars can follow the theme.** New setting "Theme colours for avatars"
  (`avatar_theme_colors`) paints them in `primaryContainer`/`onPrimaryContainer`
  instead of the fixed per-contact palette. Provided through `LocalThemedAvatars`
  from `MessagesTheme`, so every avatar in both UIs agrees.
- **The redesigned interface is the default.** `useNewUi` now defaults to true;
  the legacy screens stay reachable, but a fresh install gets the new one (which
  is also where the appearance rows look right).

Tests: `AppearanceOptionsTest` (5) plus `PendingMediaWiringTest` updated for the
new send gate; script `test-composer-and-appearance.sh` — 6/0 (no Send while
empty, appears on typing, disappears when cleared, the avatar row exists and the
switch persists). `test-dynamic-theme.sh` 5/0, `test-chat-pinch-zoom.sh` 9/0,
`test-conversation-multi-select.sh` 10/0 unchanged.

Not done, deliberately: no RC tag was pushed for this batch.

## Issue batch #340–#348 (2026-10-20)

The four actionable reports from the tracker, plus the automation that was
failing on every new issue. Every change ships with JUnit + a script; all of
them were run on `emulator-5554` (SDK 35) against the fixed build.

- **#341 — a conversation emptied from its notification stayed in the inbox.**
  `DeleteMessageReceiver` trashed the message but nothing pruned the thread,
  because the empty-chat prune (`trashConversationIfEmptySuspend`) only ran on
  chat exit and a notification delete never opens a chat. The receiver now
  prunes the conversation it just emptied, and skips the chat the user is
  looking at (`repo.viewedConversationId`) so the open screen is not pulled out
  from under them. Tests: `NotificationDeleteActionTest` (two new assertions);
  script `test-notification-delete-empty-chat.sh` — 4/4 pass, and **2/4 with the
  prune call disabled**, so it is not vacuous.
- **#345 (badge) — the number counted conversations, not messages.** Every
  notification carried `number=1`, so a launcher that aggregates the app's live
  notifications showed the unread *conversation* count while the inbox showed
  unread *messages*. Each notification now carries its own conversation's
  unread count (`Repository.unreadCountFor`), which aggregates to the message
  total. `BadgePolicyTest` rewritten; `test-notification-badge.sh` now asserts
  the published number equals the seeded `unread_count` per conversation (10/0).
- **#345 (bank SMS) — a Persian amount was reordered.** Java's `\d` is
  ASCII-only, so `۱۲۳٬۴۵۶٬۷۸۹` was never recognised as a number run and the
  following word ("مانده") was dropped into the middle of it by the bidi
  algorithm. `BidiText` now matches Arabic-Indic and Extended Arabic-Indic
  digits plus the Arabic thousands/decimal separators and the Arabic comma.
  Tests: three new `BidiTextTest` cases; script
  `test-bidi-persian-amount.sh` (5/0).
- **#340 — several conversations can be selected and deleted at once.**
  Long-press keeps the action sheet it always had (Pin / Archive / **Multi
  select** / Delete / Block); the new "Select more" row, placed right after
  Archive and carrying the dotted-square select-all glyph (the bar's own
  "select all" uses the same glyph, so one icon means one idea), switches the
  inbox into a selection bar. Long-press was briefly made to start a selection
  instead, which read as "the options disappeared", so the sheet is the entry
  point and the bar has Delete, Archive, Select all and Close (no overflow
  submenu). The title row and the bar share `ConversationHeader.HEIGHT`, so the
  list does not move when the bar appears (it used to jump 30px); the script
  compares the same row's top edge before and after. The bar is shared by **both** conversation lists — the
  legacy one is still the default, so a fix in only the redesigned list would
  have missed most users. Bulk delete goes to Trash with one undo; permanent
  delete stays a per-conversation choice because its dialog names one thread.
  Pure set arithmetic lives in `ConversationSelection`, tested by
  `ConversationSelectionTest`; wiring pinned by `ConversationListWiringTest`;
  script `test-conversation-multi-select.sh` (10/0 on the legacy list and 10/0
  with `use_new_ui=true`). Preview added for the bar, so `PreviewCoverageTest`
  stays green.
- **#347 follow-up — the "Start chat" pill painted itself black under a
  wallpaper palette.** `StartChatFab` drew `primary` on `secondaryContainer`,
  which is not a pair Material defines. The seeded scheme made it look fine by
  luck; the AVD's wallpaper palette hands back `secondaryContainer=#6E7488` and
  `primary=#2A4174`, so the pill became dark-on-dark (2.14:1) and read as a
  black blob. The pair now lives in one place (`startChatContent` /
  `startChatContainer`), the FAB paints with it, and Diagnostics reports it as
  `Resolved Start chat colours: #content on #container` — the script computes
  the contrast from that line (4.65:1 now, **2.14:1 with the old pairing**, so
  it fails on the bug). `ConversationListWiringTest` pins the wiring.

- **#347 — Material You wallpaper colours.** New `dynamic` theme mode, offered
  on Android 12+ only: `dynamicSchemeOrNull()` feeds `schemeFor()`, which is
  still the only place a mode becomes a scheme, so Diagnostics reports the
  colour that is actually painted. High contrast and AMOLED still win over the
  wallpaper. Tests: `DynamicThemeWiringTest` (10 cases); script
  `test-dynamic-theme.sh` (4/0, device resolving `dynamic` to `#FAF8FF` rather
  than a seed). AMOLED/light/dark still resolve as before
  (`test-amoled-theme.sh` 10/0).
- **#348 — pinch-to-zoom on the conversation.** The pinch scales the chat's
  font density, not a graphics layer, so text grows and bubbles re-lay out
  instead of being cropped; bounds are 0.8x–2x (`ChatZoom`), remembered per
  conversation while it is open. `adb` cannot inject two fingers, so the
  gesture is driven through the `--ef chat_zoom` hook and the script asserts the
  rendering half. **Refined after tester feedback on rc1** ("works but takes too
  much work"): the range widened from 0.8–2x to 0.7–2.5x, and a pill shows the
  current zoom ("150%") with one tap back to 100% — before that the only way
  back was pinching the other way. Script now 9/0: 252px at 1.0x, 618px at 1.8x,
  the pill appears and resets, and 9x renders exactly like 2.5x.
  **Second pass after the reporter's follow-up** ("takes too much work", with a
  recording next to Google Messages): the pinch now anchors on the two-finger
  centroid — `ChatZoom.anchorAt`/`anchorScroll` read the row under the finger
  before the scale change and scroll it back under the finger afterwards, so the
  message no longer slides away mid-gesture. A **double-tap** zooms in/out in one
  gesture on an empty patch of the list, and the zoom is **persisted per
  conversation** in `SettingsStore` (`chat_zoom_<id>`), so it survives leaving
  the chat and a process kill instead of dying with the screen's saved state.
  Tests: `ChatZoomTest` anchor maths + double-tap target, `ZoomWiringTest`
  centroid/double-tap/persistence wiring, `ChatZoomPersistenceTest` key naming;
  script `test-chat-pinch-zoom.sh` now 14/0 (adds reopen-at-180% after
  `force-stop`, no leak into a second conversation, and a real adb double-tap),
  and **fails 10/2 with the persistence restore and the double-tap handler
  removed**, so those assertions are not vacuous.
- **#346 — the "Issue TODO" workflow was failing on every run** (16/16 since it
  was added, always `HTTP Error 403: Forbidden` from the model endpoint, which
  also emailed a failure notice to whoever filed the issue). Removed rather than
  patched: the credentials live in repository settings the code cannot verify,
  and re-adding it is one file once the endpoint answers. Committed on
  `chore/remove-issue-todo-workflow-main` (based on `main`, because `issues`
  workflows only run from the default branch).

Note for the next run: the emulator's database was at schema **29** (from the
unmerged #339 branch) and this branch is 28, so the app crashed on launch with
`Can't downgrade database from version 29 to 28` until app data was cleared. The
old database was copied to `/sdcard/db-backup-v29/` first.

## #339 channels merged into Develop (2026-10-21)

The channel work had never been merged, so a tester on `v1.0.31-rc1` still saw a
single "Messages" channel. Merging it also merged `scripts` (both sides had
diverged: the channel tests existed only on the feature branch, the
select-more/badge/bidi/zoom tests only on the batch branch). Schema 28 → 29;
`test-notification-channels.sh` is 11/0 on the merged build.

## #354 follow-up: bubbles show the person, not the app (2026-10-26)

Three asks from the reporter on the bubble build, all three done.

**1. The picture.** `NotificationBubble` drew `R.mipmap.ic_launcher` once into a
process-wide cache and reused it for every conversation, and `groupedStyle`
built each `Person` on `R.drawable.ic_stat_message` — so every bubble was the
app's icon and the notification panel had no picture at all (it never set a
large icon). `ConversationAvatar.forAddress()` now resolves, per chat, the
contact photo or the same silhouette-on-palette-colour that `PersonAvatar`
draws in the list, and hands it over as an *adaptive* bitmap so the platform
applies its own icon shape. The poster uses the same icon for `setLargeIcon`,
the MessagingStyle sender and the added `Person`; privacy mode skips it. The
photo cache has a TTL, so a picture added later is picked up.
`ConversationAvatarWiringTest` (3) + `test-notification-bubbles.sh` (17/0, and
13/2 with the poster and bubble reverted).

**2. Back.** Back inside a bubble called `finish()`, which cancelled the
bubble's notification in `onDestroy` and took the bubble with it.
`bubbleBackAction()` + a "Close bubble with Back" setting (default off, as
asked) decide: off means Back shows the chat list and the bubble stays —
collapsed to its floating icon, which is the platform's own Back gesture and
not something the app can keep expanded. Both settings UIs, 13 locales, and the
legacy settings search index. `BubbleBackTest` (3);
`test-notification-bubbles.sh` covers both directions (15/2 with the old
`if (bubbleMode) finish()`).

**3. Fingerprints.** The app-lock prompt lived in `setContent`, so it ran once
per activity creation — cold start, share, rotation, and every bubble open.
`LockSession` keeps the unlock for the process, and an `ACTION_SCREEN_OFF`
receiver ends it, which is where the device lock re-arms anyway. No more
"unlock once until screen lock" guessing: that is what it does now, and nothing
is persisted. `LockSessionTest` (3) + `test-app-lock-session.sh` (4/0) drives
the session through a debug-gated `--es lock_session_probe` because an emulator
has no enrolled fingerprint; 3/1 with the screen-off receiver disabled.

Traps met on the way, for the next person:

- The bubbles script asserted `flags=[^ ]*BUBBLE`, which is what API 35 prints.
  **API 31 prints the mask** (`flags=0x1010`), so the assertion had never held
  on `emulator-5558`; it now reads the mask and tests `FLAG_BUBBLE`.
- `NotificationBubbleWiringTest` anchored on the literal `if (bubbleMode)
  finish()` and `LegacySettingsIndexTest` demanded the new row in
  `SettingsSearch` — both are source-text tests, and both broke on a rename,
  exactly as documented above.
- The new `lock_session_probe` verbs tripped `NavTransitionDepthTest`, which
  reads every `"key" ->` branch in `MainActivity`: they are intent extras, so
  they belong in `NON_ROUTE_WHEN_KEYS`.
- `emulator-5558` itself crashed mid-run (swiftshader, as the root AGENTS.md
  warns). Nothing was lost: restart, reinstall, re-run.

## #339 follow-up 2: channels after the first import (2026-10-26)

The reporter confirmed per-chat channels work, then added: "app creates message
channels for each conversation I have *after* I receive a new SMS after
installing. I think it should do it after installation."

They were right, and it was an ordering bug, not a missing feature. A fresh
install has an empty database, so `MessagesApplication.onCreate` ran
`syncConversationChannels` against nothing; the whole history is imported
afterwards — by `syncFromSystem` there, or by `requeryFromSystem` in
`MainActivity.onResume` once the SMS role and permissions land — and nothing
synced again. Each chat then got its channel only when its first new message
arrived, which is exactly what they saw.

- The launch sync now runs **after** the import, at the end of the same IO
  coroutine.
- `onResume`'s first-run import triggers `syncConversationChannelsAsync`, which
  is new: the same work off the main thread.
- Restore and sms-ie import (`importDatabase`, `importSmsIe`) call
  `syncChannelsAfterBulkImport()` on success. Both land hundreds of rows at
  once, so they had the same gap.

Tests: `NotificationChannelWiringTest.channelsAreCreatedAfterTheImportThatFillsTheDatabase`
pins the ordering by source index (launch sync after `syncFromSystem`, resume
sync after `requeryFromSystem`, both import callbacks syncing). The device case
in `test-notification-channels.sh` imports a chat through the real sms-ie probe
and asserts `messages_convo_<id>_*` exists **without a single inbound SMS**:
16/0 with the fix, and 15/1 with the three sync points reverted (the imported
chat gets no channel), so it is not vacuous. Note what it does and does not
cover — the device case proves the *import-after-launch* class through the
ViewModel hook; the `MessagesApplication` ordering on the system-import path has
only the JUnit source-order guard, because the emulator cannot seed
`content://sms` (`content insert` exits 0 and stores nothing, same as AOSP-11).

## #339 follow-up: every conversation owns a channel (2026-10-23)

The reporter on Pixel 8 Pro / Android 17 still saw a single "Messages" channel
and asked for one per chat. The shipped design only created
`messages_convo_<id>` once a per-chat sound override was picked, so chats with
no override stayed hidden behind the category channels.

Checked how the apps the reporter named actually behave:

- **Fossify Messages 1.10.1 (F-Droid, installed on `emulator-5554`)** exposes
  exactly one channel: `fossify_messages` / "Received SMS". Its source
  (`ConversationDetailsActivity.createNotificationChannel`) creates a
  `<threadId>` channel only after the user turns on "Custom notifications" for
  that conversation; posting then uses `threadId.toString()` as the channel id.
  So it is opt-in there too, just surfaced on the conversation screen.
- The reporter's expectation (a row per conversation in system settings) is
  therefore a superset of both apps, not a regression fix.

What changed:

- **Every conversation gets its own channel**, created on the first message and
  for the 100 most recent threads at launch (`syncConversationChannels`), titled
  `ContactDetails.listLabel(...)` (group name, contact name, or formatted
  number). Older threads get one the moment they receive a message.
- **The sound is part of the conversation channel id**
  (`messages_convo_<id>_<suffix>`), matching the category channels. Android
  reserves a deleted channel id — recreating it restores the old sound and
  importance — so a selection change must move to a new id; the previous
  variant is deleted. This was caught by `test-notification-sound.sh`: a
  delete-then-recreate on the same id silently kept the old tone.
- **The poster always uses the conversation channel** when the sender has a
  conversation row; the category channel is only the fallback for a sender with
  no row yet.
- **Changing a sound reconciles channels** (`syncNotificationChannels`, IO
  thread) for conversations that already own one, so a long history does not
  dump hundreds of rows into system settings at once. The old sound variant is
  deleted, not edited.
- **Deleting a conversation deletes its channels**; the launch sync also prunes
  channels whose conversation row is gone.
- `NotificationChannels.conversationIdOf` parses the id back for pruning.
- Also fixed while here: the global sound dialog's option rows were not
  clickable — only the radio dot responded, so tapping the label did nothing.
- JUnit: `NotificationCategoryTest` (conversation id wins without an override,
  id round-trip, sound-suffixed ids) and `NotificationChannelWiringTest`
  (target query wiring, launch sync, settings-screen reconciliation, deletion).
- One query decides everything a channel needs: `ConversationChannelTarget`
  (`Repository.conversationChannelTargetBlocking` / `...TargetsBlocking`) carries
  the label parts, member count and override tone, so the poster and both syncs
  cannot label or tone the same chat differently. `categoryFor(target)` is the
  single category decision; the poster no longer resolves it separately.
- The launch sync reads the desired channel id first and returns on a match, so
  a steady-state cold start is one binder read per conversation instead of six
  writes; a tone change is what triggers the delete of the stale variant.
- Scripts: `test-notification-channels.sh` rewritten for the new invariants
  (14/0; **7 FAILs** against the pre-change APK after a rebuild+reinstall, so it
  is not vacuous). `test-notification-sound.sh` updated for conversation
  channels and the new Settings → Advanced settings → Notifications route
  (23/0). Its navigation now uses the `android layout` CLI instead of
  `dump_ui`/`tap_text`: on this AVD `uiautomator dump` started returning
  `rc=137` and every navigation assertion failed while the app was fine. The
  settings list also remembers its scroll position, so the helper scrolls it to
  the top and retries instead of assuming "Advanced settings" is on the first
  screen. `test-notification-wake.sh` channel grep now accepts digits.

Verified on `emulator-5554` (SDK 35) against the rebuilt app: channels 14/0,
sound 23/0, bubbles (#354) 12/0, actions 11/0, dismiss all pass, grouped 18/1
(the pre-existing "number is not 1" badge assertion, identical on the pre-change
APK), `testDebugUnitTest` green.

## Granular notification channels per category and conversation (2026-10-17)

Feature request #339: users want per-chat / per-category control of sound,
vibration and importance. Android only lets an app set those when it creates a
channel and hands them to the user afterwards, so the only real lever is
**distinct channels**. The app previously kept one channel (chosen by the global
sound setting) and deleted every other variant, which is exactly what this
removes.

- **Three category channels**, one per sound selection because a channel's
  sound is fixed once it exists: `messages_direct_*`, `messages_group_*`,
  `messages_unknown_*` (suffixes `default/app/dragon/uf09/uf062/silent`).
  `NotificationCategory.resolve` decides — group wins, then unknown for
  alphanumeric/short-code senders and numbers not in Contacts. Changing a
  category's sound switches to the matching id and deletes the stale variant.
- **Per-conversation override**: a `sound` column on `conversation_notifications`
  (schema **v29**). Setting one creates `messages_convo_<id>`; clearing it deletes
  the channel. Empty means "inherit the category/global sound".
- **Per-category default** in `SettingsStore` (`notificationSoundFor` /
  `setNotificationSoundFor`), surfaced in the new UI's Notification settings
  screen, plus a "Manage in system settings" deep link.
- The old single-channel ids are deleted once the category channels exist
  (soft-deleted by the OS, so dumpsys still lists them with `mDeleted=true`).
- Backup is a raw DB copy, so the new column rides along on export; import reads
  it only when the backup actually has the column (`backupHasColumn`).
- Diagnostics now lists every channel the app created, read from the
  NotificationManager (not re-derived).
- JUnit: `NotificationCategoryTest` (category precedence, stable channel ids,
  no legacy collision) and `NotificationChannelWiringTest` (schema, backup
  import tolerance, poster wiring, every locale defines the new keys).
- Script: `test-notification-channels.sh`. **Verified** on `emulator-5554`
  (SDK 35): 11/11 pass; with `NotificationCategory.resolve` broken back to a
  single category it reports 2 FAILs, so it is not vacuous.
- New strings shipped in all 13 locales (`notification_channel_direct_title`,
  `_group_title`, `_unknown_title`, `_convo_desc`, `contact_notification_sound`,
  `contact_notification_sound_default`, `settings_notif_manage_channels`,
  `settings_notif_manage_channels_subtitle`).

## MMS that arrives with mobile data off: wait for data, then a deferred re-check (2026-10-15)

Follow-up to #328, after @Zokii0's report that an MMS does not fetch when mobile
data is off. MMS requiring data is expected; what was wrong is what the app did
about it.

- **`MMS_ERROR_NO_DATA_NETWORK` (8) and `MMS_ERROR_DATA_DISABLED` (11) fell
  through `MmsRetry.classify()`'s `else` to `MANUAL_RETRY`.** There is no UI to
  retry one, and the state was dropped. They now classify as a new
  `MmsRetry.WAIT_FOR_DATA` that is retryable and, in `MmsDownloader.onComplete`,
  gives the attempt back (`attempt.count = (attempt.count - 1)`) so three data
  outages cannot burn the automatic budget.
- **After `MAX_AUTO_ATTEMPTS` a transient failure was never retried again.**
  `shouldRetryNow()` returned false at the limit and the map entry was never
  removed, so the row was stuck until the process died. Past the budget it now
  retries on the longest cooldown (`MAX_DELAY_MS`); `requestPending()` also
  drops any budget-exhausted entry, so opening the app gives it a fresh one.
- **New deferred re-check (`MmsRecheckScheduler` + `MmsRecheckWorker`).** The
  on-open sweep only runs in the foreground and the in-process retry is a
  `Handler` that dies with the process, so an MMS with data off waited for the
  next open. A unique `OneTimeWorkRequest` with `NetworkType.NOT_REQUIRED` and
  WorkManager exponential backoff (15 min, doubling) now re-runs `requestPending`
  and retries while a row is pending, stopping when nothing is left. **No new
  permission** — option 2 (`registerNetworkCallback` / `ACCESS_NETWORK_STATE`)
  was rejected to keep #332 intact.
- Debug probe `--ei mms_recheck_probe <resultCode>` (MainActivity) hands the
  downloader a synthetic completion, since the real one only comes from the
  non-exported `MmsDownloadReceiver`.
- JUnit: extended `MmsRetryTest` (WAIT_FOR_DATA classification, retryable and
  budget-independent, post-budget cooldown) and new `MmsRecheckSchedulerTest`
  (permission-free, backoff not reset, bounded retry, downloader wiring).
- Script: `test-mms-recheck.sh`. **Verified** on `emulator-5554` (SDK 35): 6/6
  pass; with the classify change reverted it reports 3 FAILs, so it is not
  vacuous. `test-mms-retry.sh` (7/7) and `test-no-network-permission.sh` (4/4)
  still pass.

## "Highlight links" over-rounded in the new UI (2026-10-14)

- **On Link behaviour, "Highlight links" had the group's outer 12dp bottom
  corners while it still sat above "Link open warning".** Its position was
  `if (hideLinks) MIDDLE else LAST`, so with hiding off it rounded like the
  last row. The row always has the warning below it, so it is now
  unconditionally `RowPosition.MIDDLE` — all four corners at the inner 4dp,
  matching "Hide links from messages".
- Corner radii are pixels with no text equivalent, so `SettingsRow` now emits a
  `SettingsRowShape` logcat marker (`title position topStart topEnd bottomStart
  bottomEnd`), the same idea as the chat `BubbleShape` marker. It reads the
  rows' actual `rowCorners(position)`, so it cannot drift from what is drawn.
- `LinkSettingsRowPositionTest` pins the group: three rows, FIRST/MIDDLE/LAST,
  and no `RowPosition.LAST` for the highlight row.
- `test-link-row-corners.sh` opens the page and asserts the three markers —
  fails pre-fix (`Highlight links position=LAST bottomStart=12.0 …`), passes
  after.

## Delay-before-sending picker clipped in the new UI (2026-10-14)

- **The redesigned "Inbox settings → Delay seconds" picker showed only `1s`**
  (plus Cancel); `3s/5s/10s/30s` were missing. Each option row in
  `InboxSettingsScreen`'s delay dialog used `Modifier.fillMaxSize()`, so every
  row claimed the dialog's whole height and all but the first were laid out
  below the window. It is a **single-line** fix: `fillMaxWidth()`.
- The row also regressed two details against the legacy dialog: it was no
  longer `clickable` (only the radio selected) and the
  `settings_choose_delay` hint had been dropped. Both restored; keep the two
  dialogs in step.
- `DelayDialogOptionsTest` pins the option rows to `fillMaxWidth` (and no
  `fillMaxSize`), the option list, the hint, and the row-level click.
- `test-delay-dialog-options.sh` drives the real dialog and asserts every
  option via `android layout` (uiautomator segfaulted on this AVD) — fails on
  the broken APK with 5 missing options, passes after.

## Adding people to an existing group; stale group-test fixes (2026-10-14)

- **Adding people to a group created a second group.** `AddPeopleScreen` always
  called `createGroupFrom`, so adding Dad to "Alex + Bank" produced a separate
  "Alex + Dad" and left the original at two members. `AppViewModel.finishAddPeople`
  now branches: a group gets `repo.addParticipants` (append in place) and keeps
  its id; a 1:1 still starts a new thread. The send path is untouched — it still
  reads `conversation_recipients`, which now has the extra member.
- **The automatic group name now grows with its members.** `ensureGroupTitle`
  recomputes unless a name was typed. A new `conversations.group_title_custom`
  flag (DB v28) records which is which, set by `setGroupTitle`, so a user's name
  survives a later add.
- `addParticipants` already existed and had no callers; it is the append path now.

Test fixes (all pre-existing, unrelated to the feature):
- `test-group-chat.sh` §7/§8 assumed `conversations.address` was unique; the
  migration that dropped it (`dropConversationAddressUnique`) means `insert or
  replace` adds a row, so `make_group` returned a multi-line id and the section
  could never build its group. `make_group` now takes `max(id)`, and §7 leaves a
  single conversation at the address so §8's "open by address" is unambiguous.
- `test-group-create.sh` still expected the "Group name" field that moved to the
  group's page. Rewritten for the current flow: the picker creates a group named
  from its members, lands in the group chat, and the empty group survives leaving.
- `test-group-send-duplicates.sh` tapped the composer via uiautomator (unreliable
  on this AVD) and matched "Send" as a substring — which hit the probe message
  body `GroupSendProbe…`. It now focuses the EditText through the layout dump and
  matches "Send" exactly.

New regression `test-group-add-member.sh`: adding to an existing group keeps one
group, appends the member, grows the auto name, and leaves a typed name alone
(fails pre-fix — a second group is created).

## Group creation outcome, empty groups, multi-select pictures (2026-10-14)

Follow-ups to the #326/#327 batch, from the same tester:

- **Finishing "Add people" landed on the contact details page**, so Back walked
  into the old 1:1. `MainActivity` now opens the *new group's chat*
  (`chatId = newId; navRoute = "chat"`), and Back from there goes to the list.
- **An empty group vanished** from the conversation list. `trashConversationIfEmptySuspend`
  trashed any conversation with no messages/scheduled/draft on leaving the chat;
  a group is a thread the user built on purpose, so `ConversationLiveness.keepAlive`
  now takes `recipientCount` and keeps a conversation with more than one member.
  A 1:1 with nothing in it is still trashed.
- **The gallery was single-select.** Google Messages lets you pick several photos
  in one pass; `ChatScreen` now uses `PickMultipleVisualMedia` (confirm with
  "Add (N)"), de-dupes against what is already staged, and the whole set still
  waits in the composer until Send.

Tests: `ContactDetailsWiringTest.creatingAGroupDropsYouIntoTheNewChat`,
`ConversationLivenessTest` (+2). Regression script
`test-group-add-people-outcome.sh` — lands in the group chat, Back reaches the
list, and an empty group survives leaving its chat. It scrolls the list to the
top first: the list keeps its scroll position across navigation and the new
group is newest. `test-pending-media.sh` was updated to the multi-select flow
and now asserts two staged thumbnails and two sent pictures.

Note for scripts: `uiautomator` on this AVD started failing with
"UiAutomationService already registered" and returning **stale** dumps; the
`android layout` CLI stayed reliable. `test-group-add-people-outcome.sh` uses
the `layout_*` helpers throughout. If a list assertion looks wrong, check the
list is scrolled to the top before believing it.

## Add people from a chat, staged pictures, triage workflow (#325/#326/#327) (2026-10-14)

Three user reports, fixed together on `fix/issues-325-326-327`:

- **#327 "Add people" did nothing.** The chat overflow item was wired to
  `onAddPeople = { /* no-op: MMS group chat, stub */ }`. `ChatScreen` now takes
  an `onAddPeople` callback; `MainActivity` opens the existing `add-people`
  picker for the chat's own conversation (`detailsId = chatId`) and remembers
  where it was opened from (`addPeopleReturn`), so the picker's back returns to
  the chat instead of the contact details. The details path still opens the
  same picker.
- **#326 pictures sent on pick.** The gallery and camera launchers called
  `vm.sendMediaMessage(...)` the moment the picker closed. They now stage the
  `Uri` in a `pendingMedia` list; the composer shows a removable thumbnail strip
  and the send button enables for an attachment with no text. `sendPendingMedia()`
  sends them on Send, with the draft as the first picture's caption. `InputBar`
  gained `hasAttachments` so an empty draft can still be sent with a picture.
- **#325 triage failed every comment.** `crmne/copilot-triage` rejects any
  `reasoning-effort` outside `none/low/default` (`ArgumentError in reasoning_flag`,
  `assessment.rb:834`), and the workflow forwarded `vars.TRIAGE_REASONING_EFFORT`
  bare — an unset repo variable is an empty string, i.e. a *present* input, so it
  overrode the action default. `model`, `reasoning-effort` and `dry-run` now each
  carry a fallback (`|| 'low'`, `|| 'gpt-5.6-luna'`, `|| false`).

Tests: `AddPeopleFromChatWiringTest`, `PendingMediaWiringTest`,
`TriageWorkflowDefaultsTest` pin the wiring; `ContactDetailsWiringTest`'s
Add-people anchor was widened to allow the return-route reset. Regression
scripts: `test-chat-add-people.sh` (fails pre-fix — the menu did nothing),
`test-pending-media.sh` (seeds a MediaStore picture, drives the system picker,
asserts 0 outgoing images while staged then 1 after Send; fails pre-fix),
`test-triage-workflow.sh` (static — the workflow has no runtime path).

Known pre-existing: `test-group-create.sh` fails on Develop unchanged (it still
expects a "Group name" field that `AddPeopleScreen` no longer has); not caused
by this batch.

## Legacy "Swipe actions" master switch (2026-10-14, #331)

`SettingsStore.swipeActionsEnabled` read as a hardcoded `true`, so the legacy
settings toggle was always checked and its writes to the old
`swipe_actions_enabled` key were ignored — the per-direction actions
(`swipe_left_action` / `swipe_right_action`), which the list actually reads, never
changed. It is now a view over that pair: off sets both directions OFF, on
restores the pre-de-per-direction archive/delete pair (honouring legacy reverse).
New `SwipeAction.anyEnabled(left, right)` carries the predicate.

- JUnit: `SwipeActionTest.anyEnabledIsFalseOnlyWhenBothDirectionsAreOff`,
  `theMasterSwitchFollowsTheLegacyPairItWrites`.
- Script: `test-swipe-master-toggle.sh`. Verified on `emulator-5554` (SDK 35): it
  fails on the old `get() = true` code and passes with the fix.
  Note the AVD trap — the row is the last one and its switch sits under the
  gesture inset, so the script taps the switch's own top edge, not the label.

## No-network permission + picture-MMS notification (2026-10-14)

Two fixes on the app branch `fix/332-remove-internet-permission` (based on `Develop`).

### #332 — drop the network permissions (no INTERNET, like Fossify/QUIK)

Between 1.0.27 and 1.0.29 the `:mms` rewrite added a direct-MMSC HTTP client
(`MmscHttpClient`/OkHttp, `MmsNetworkBinding`/ConnectivityManager) whose module
manifest merged `INTERNET`, `ACCESS_NETWORK_STATE` and `CHANGE_NETWORK_STATE`
into the APK — the F-Droid permission diff the reporter saw. It was never wired
in production (only `SystemMmsTransport` is), so the whole direct path and the
three permissions are removed. SMS stays offline and MMS runs through the
platform service, matching Fossify Messages and QUIK, both of which ship MMS
without `INTERNET`.

- Removed `MmscHttpClient`, `MmsNetworkBinding`, `ApnProfile`, `ApnResolver`,
  `MmsRetryScheduler`, `DirectMmscTransport`; trimmed `MmsRequest` to
  `MmsResultCode`; removed `TransportChoice.DIRECT`.
- Dropped the `okhttp` and `androidx.work` deps from `:mms`.
- `ACCESS_NETWORK_STATE` is also merged in by `androidx.work:work-runtime`
  (WorkManager declares it for its network `Constraints`), so the app strips it
  with `tools:node="remove"`. The app never asks for a network constraint —
  `PeriodicBackupScheduler` uses `NetworkType.NOT_REQUIRED` — and WorkManager
  was verified to initialise and run on the emulator without it.
- JUnit: `app/src/test/java/com/anindra/messages/NoNetworkPermissionTest.kt`
  (ignores `tools:node="remove"` entries, since those are not requested).
- Script: `test-no-network-permission.sh` — asserts the **installed** APK
  requests none of the three (and still has the SMS set, so a clean read cannot
  be vacuous). **Verified** on `emulator-5554` (SDK 35): it reported
  `[FAIL] … ACCESS_NETWORK_STATE` before the strip and `4 passed, 0 failed`
  after, so it is not a vacuous pass.

### #328 — picture-only MMS notification is empty

A picture-only MMS is stored with a blank `body`, so the collapsed notification
was blank; the picture also sat behind `content://mms/part/<id>`, which SystemUI
cannot read. `NotificationHelper.show` now labels a blank-body image as
`notif_photo` ("Photo"), attaches the picture as `MessagingStyle` data via the
new `NotificationImage` (copied into the app cache and granted to SystemUI), and
`NotificationHistory.window()` keeps picture lines with blank text. New string
`notif_photo` in the default values and all 12 locale folders.

- JUnit: `NotificationHistoryTest.keepsAPictureLineWithBlankText`.
- Device regression: **blocked** — the only MMS-notification trigger is the
  non-exported `MmsDownloadReceiver`, reached only by a real MMSC download, so
  adb cannot drive it. Needs a test seam (a debug hook) or a manual device check.

## Security-scan cleanup: zip-slip, app-lock auth, overflow (2026-10-12)

The code-scanning page runs CodeQL (`security-and-quality`), Semgrep and Trivy.
Semgrep and Trivy are clean; CodeQL had 20 open alerts. This batch takes the two
security findings and the correctness/dead-code notes (the deprecated-call notes
are left for the `targetSdk 37` migration).

| Alert | Where | Change |
|---|---|---|
| #489 high zipslip | `data/SmsIeReader.kt` | the entry name is reduced to its final component by `File(entry.name).name`, and a bare `..`/`.` is rejected before `File(partsDir, name)` |
| #490 medium insecure-local-authentication | `ui/AppLockVerification.kt` | the prompt is tied to `MessageLockCrypto`'s auth-bound key via a `CryptoObject`, and the returned cipher must pass `proveAuth()` before `Verified` |
| #494 int-multiplication-to-long | `mms/.../AttachmentFitter.kt` | `partCount.toLong() * 512` |
| #491-493 whitespace-precedence | `mms/.../pdu/Wsp.kt` | parenthesise infix `and` before the comparison |
| #80 #81 #496 #498 unused locals | `Repository`, `SettingsScreen`, `LegacySettingsScreen`, `ScheduledMessagesScreen` | dropped |

The zip-slip entry name was already flattened, so #489 was not exploitable on
Android (backslash is not a separator), but CodeQL did not treat
`substringAfterLast('/')` or a `canonicalFile` equality as a sanitizer. The code
now uses `File(entry.name).name` plus a `..` check, which the query's
`DotDotCheckSanitizer` recognises; a local CodeQL run of
`java-security-and-quality` reports **0 errors / 0 warnings** for the touched
alerts (10 notes remain: 7 deprecated-call, left for the SDK 37 migration, and
3 sealed-class `tmp0_other_with_cast` false positives). The staging tests in
`SmsIeReaderStagingTest` pin it (`../../pwned.bin`, a bare `..`).

Root cause for #490: the `BiometricPrompt` callback was applied as a bare
boolean, which a UI-hooking tool can flip. It now runs a real crypto operation
with the authenticated Keystore cipher, the same pattern `ChatScreen` already
uses for message locks. A null cipher stays accepted so an API 29 PIN-only user
is not locked out.

Tests: `SmsIeReaderStagingTest` (+2), `AppLockVerificationWiringTest` (+3, incl.
the verdict table), `BudgetPolicyTest` (+1, fails pre-fix). The source-pinning
regression is `test-codescan-security-cleanup.sh` — fails 9/12 pre-fix, 12/12
after, on `emulator-5554`.

`test-app-lock-verification.sh` needed two harness fixes. "The prompt was
satisfied but App lock was not enabled" was a race: the setting is written
through SharedPreferences, which applies asynchronously, so the script read the
pref before the commit landed — a log from the callback showed
`succeeded cipher=true proof=true` and the pref was `true` a moment later. The
"could not reach the App lock row" sections were the emulator screen sleeping
under the app. The script now wakes the device before navigating and polls for
the expected app-lock state instead of reading once.

## #317 A conversation sent from another app never reaches the list (2026-10-12)

Reporter sends an SMS from Contacts to a number never messaged before; the
message delivers, but the conversation is in no page of the list. Opening the
contact again makes it appear.

| Test | Script |
|---|---|
| `MmsSupportTest` | `test-mms-timestamp-units.sh` |

**The list has no paging.** `conversations()` returns every row with no
`LIMIT`, so "not on any page" cannot mean pagination.

**The real cause was the unit of the timestamp.** The list is
`ORDER BY timestamp DESC`, and two rows on the device held
`1791706107000000` — a date in the year 58000 — so they sorted above everything
else *permanently* and every conversation sent afterwards sat beneath them.

Two opposite unit errors, both from reading a provider date without
normalising:

- `MmsSupport.milliseconds` multiplied every value by 1000. Some carriers store
  the MMS `date` in **milliseconds** already (`content://mms/117` carried
  `date=1791706107000`), so those rows were scaled twice.
- The **SMS** import stored `m.date` raw (the `INSERT INTO messages` in the
  sync path). The SMS provider date is in *seconds*, so 275 imported rows read
  as 1970.

The app treats every timestamp as milliseconds — `TimeFormat` renders them with
`Instant.ofEpochMilli`.

Fixed on both ends: `milliseconds()` is unit-aware (and rejects values outside a
plausible date range rather than storing them), the SMS import normalises, and a
v27 migration heals rows already written.

**The migration crashed the app on the first attempt**, which is the reason to
run it on device: deriving the conversation timestamp from its newest message
yields NULL for a conversation with nothing left, and `timestamp` is NOT NULL.
Both tables are now fixed in place. A second trap sat behind it — scaling
seconds up first pushed them above the floor, so the very next statement divided
them straight back and the migration was a silent no-op. Both are recorded in
the code.

Verified failing on the pre-fix build with 5 red checks, the last of which is
the reported symptom: the new conversation does not reach the top of the list.
Passes 6/6 after.

Still worth asking the reporter: whether conversations showing "Photo" sit at
the very top of their list above everything recent. That is the fingerprint of
this bug.

### #317 follow-up: the contact-name refresh delay (2026-10-12)

The reporter's later comments separate a second symptom from the timestamp bug:
after sending from Contacts the row appears with the **number**, and the saved
name only catches up after 20 minutes to 2 hours. Renaming or deleting a contact
also kept the stale name.

| Test | Script |
|---|---|
| `ContactNameCacheTest` | `test-contact-name-refresh.sh` |
| `ContactRefreshWiringTest` | `test-contact-name-refresh.sh` |

Root cause: the app watched only the SMS/MMS provider (`observeProviderChanges`)
and re-resolved names only from `MainActivity.onResume` behind a 5-minute gate.
A contact edited while Messages was in front (and no SMS/MMS touching the
provider) was invisible until a resume happened to clear the gate.

The in-memory `contactCache` (5-minute TTL) moved to `ContactNameCache`, and a
new `ContactsContract` `ContentObserver` (`observeContactChanges`) drops the
cache and re-runs `refreshContactNames` on a 500 ms debounce. It is registered
from `MessagesApplication` and unconditionally from `onResume` (outside the
gate).

Regression: the script seeds a conversation with a fresh number and no contact,
leaves the app on the list, then inserts and renames the contact underneath it
without ever leaving the screen. Fails 1/3 pre-fix (the two refresh checks red),
passes 3/3 after, on `emulator-5554`.

## Image auto-scroll when picture arrives in open chat (2026-10-11)

A picture row has no height until Coil decodes it, so the scroll that reaches a
newly arrived row lands on the bottom as it was *before* the bitmap existed; the
row then grows downward out of sight. The follow window that fixes this was
keyed only on `conversationId`, so it opened when the chat opened and expired
four seconds later — a picture arriving afterwards found every window closed and
stayed clipped. The follow is now keyed on `newestId`, so each arrival opens its
own window. The two duplicated follow effects were folded into one, and the
redundant `lastVisible` guard went with them.

Tests: `ScrollFollowGuardTest` (5 unit tests).

**No `test-image-auto-scroll.sh`.** One was built and discarded: it delivers a
real picture through the provider (a downloaded `m_type=132` row with a real
part file, imported via the app's own resync) and asserts the decoded bubble
clears the composer. It passes on unfixed code, because on the AVD Coil has the
bitmap within ~1s of the row appearing — there is no zero-height phase for the
race to be lost in. Enlarging the picture 20x changed nothing (identical bounds
before and after). On a real device the load is a network download measured in
seconds, which is what opens the gap this fix closes; that timing cannot be
reproduced against a local provider read. Per the rule that a script which
passes on broken code is worse than no script, the fix ships with the unit test
alone and needs an on-device check before it is trusted.

## Unread badge + stale snippet when a picture arrives in an open chat (2026-10-11)

A received picture while its chat is open left an unread badge of 1 after
going back to the list, and the list line still showed the previous text
instead of "Photo".

Two causes: `receiveMessage` and `importProviderMms` counted the message as
unread unconditionally, so the screen's reactive `markRead` lost the race
against the asynchronous MMS import. And `importProviderMms` never updated
the conversation's snippet, timestamp, or direction.

Fix: `Repository.viewedConversationId` (volatile) is set by ChatScreen on
ON_RESUME and cleared on ON_PAUSE/dispose. Both unread bumps now skip the
front conversation. `importProviderMms` collects affected conversations and
calls `refreshConversationSnippetFor` after the loop.

Tests: `ViewedConversationTest` (4) and `test-unread-while-viewing.sh` (4/0),
`test-mms-snippet.sh` (5/0).

## Picking someone opens them, not a group (2026-10-10)

Tapping "Alex" in the new-chat list opened the **Roadtrip** group. A group
carries its primary contact's address, so when the person has no private
thread of their own there was nothing better to return.

`ORDER BY (SELECT count(*) FROM conversation_recipients ...)=1 DESC` sorts
groups *last*, but `LIMIT 1` still takes one when there is nothing else —
ordering was never going to fix this. The picker now passes
`privateOnly = true`, which excludes groups from the query outright and
creates a fresh 1:1 instead.

Inbound deliberately keeps the looser rule: a text from a group member who
has no 1:1 of their own belongs in the group.

Tests: `NewChatSkipsGroupTest` (4) and `test-new-chat-skips-group.sh`
(9/0 after, 6/3 with `privateOnly` removed).

## A group is listed by its own name (2026-10-10)

The home list filed "Sarah + Dad" under "Sarah". A group's `address` is its
primary contact's, so the ordinary "known contact shows their name" rule
picked the wrong name — and the label a screen reader announced for the row
had it too.

The legacy list had the group branch and the redesigned one never did, which
is why only the redesigned UI showed it. The rule now lives once, in
`ContactDetails.listLabel`, and both lists call it; the visible title in each
was a third copy of it and now reuses the same `senderLabel` the row is
announced with, so the two cannot disagree.

Tests: `ContactDetailsListLabelTest` (5) and
`test-conversation-list-group-title.sh` (4/0 under either UI flag, and 3/1
with the redesigned list's group branch removed — which reproduces the
reported symptom exactly).

## One contact-details page (2026-10-10)

The contact page existed twice — `ui/ContactDetailsScreen.kt` and
`ui/legacy/LegacyContactDetailsScreen.kt` — and `use_new_ui` picked between
them, so anything fixed in one stayed broken in the other. The legacy page is
deleted; the redesigned one carries its behaviour and both flag values render
the same page.

Kept from the legacy page, because it was the better one:
  - the group name is edited in place, pencil below the name, caret at the end
  - a group shows no Call/Info, no number under the name, and no Block row
  - the notifications switch uses the brand thumb/track colours

Regained from the redesigned page: the hoisted `scrollState`, so returning to
the page keeps its position.

Tests: `ContactDetailsWiringTest` (12) and `test-contact-details-single-page.sh`,
which asserts the page renders the same with `use_new_ui` off and on.

Two things this uncovered, still open:
- **The redesigned conversation list still titles a group by its primary
  contact**, so a "Sarah + Dad" thread reads as "Sarah" in the home list. The
  legacy list prefers `groupTitle`; the redesigned one does not. The regression
  script finds the group row by a snippet marker because of this.
- `use_new_ui` still forks the conversations, settings, advanced and
  accessibility screens. Those are four more pages to merge, the same way.

## MMS observability (2026-10-10)

The `:mms` stack reported nothing: every `MmsDiagnostics` callback is a no-op
by default and `MmsFacade` built the stack without a recorder, so "nothing
arrived" and "nothing was reported" were indistinguishable. MMS debugging now
has one surface, and it is plain text.

| Change | Where |
|---|---|
| `MmsDebugRecorder` wired in as the process-wide diagnostics | `sms/MmsFacade.kt` |
| New events: fit outcome, download request/completion, pending sweep, logged lines | `mms/spi/MmsDiagnostics.kt` |
| Logcat mirror under tag `MmsTrace` | `mms/debug/LogcatMmsDiagnostics.kt` (new) |
| `MmsTrace` — the one logging call MMS code uses | `sms/MmsTrace.kt` (new) |
| All 29 `Log.` calls in the 5 MMS files routed through it | `MmsDownloader`, `SmsSupport`, `MmsComposer`, `SmsStatusReceiver`, `MmsReceiver` |
| MMS provider import traces offered/imported/already-present counts | `data/Repository.kt` |
| Download result now carries the HTTP status (Phase A) | `MmsDownloadReceiver` -> `MmsDownloader.onComplete` |
| "MMS activity" block in the report | `diagnostics/DiagnosticsReport.kt` |
| Carrier facts + derived `imageLimitsReported` | `sms/SimMmsProbe.carrierFacts` |

The `MmsImport` counts are the duplicate-picture evidence: "offered" growing
while "already present" does not is exactly what an unlinked outbox row looks
like.

Tests: `test-mms-diagnostics.sh` (8 checks) plus JUnit in
`mms/.../MmsDebugRecorderTest`, `LogcatMmsDiagnosticsTest` and
`app/.../MmsDiagnosticsWiringTest`.

The "no bare `Log.` in MMS files" guard lives in the script, not in JUnit: the
test JVM's `File.exists()` disagreed with the directory listing and the shell
for `SmsSupport.kt` in this environment, so asserting on file contents from a
unit test is not reliable here.

Still to do: Phase B (blurry picture in `:mms`, `imageLimitsReported` +
size x quality ladder), then the `:mms` send migration.

## MMS send path moved to the :mms package (2026-10-10)

Sending no longer goes through `MmsComposer` on the vendored AOSP stack. The
whole vendored module is gone: `android-smsmms`, its gradle include, its five
ProGuard keep rules, the CodeQL `paths-ignore`, plus `MmsComposer`,
`MmsImageSizing` (+test) and `ComposerParserInteropTest`.

| Change | Where |
|---|---|
| `MmsSender` reads the attachment and calls `Mms.send` | `sms/MmsSender.kt` (new) |
| `MmsPendingSends` maps `tr_id` -> app message id on disk | `sms/MmsPendingSends.kt` (new) |
| `sendMms` delegates (60 lines of PendingIntent/overrides gone) | `sms/SmsSupport.kt` |
| Receiver answers `SEND_SENT`, settles by `tr_id` | `sms/SmsStatusReceiver.kt` |
| `linkMmsRow` records the provider row **and** the mapping table | `data/Repository.kt` |
| `platformSource` resolves the default SIM | `mms/net/CarrierProfile.kt` |
| `FileProviderWiringTest` rewritten for the new wiring | `app/src/test/...` |

Two things the bundle did not have and this repo needed:

- `linkMmsRow` also writes `message_provider_ids`. Chat deletion and import
  dedupe read that table here, so a link that only filled `messages.sys_id`
  would fix the duplicate on screen and then let the provider row come back as
  a fresh 1:1 once the chat was deleted.
- `platformSource` resolved no subscription at all for `-1`, and `Mms` calls it
  directly for report headers, so a send on the default SIM silently lost its
  delivery/read report headers.

**Two real bugs found by the new observability, both fixed:**

1. `MmsFacade.of(context, diagnostics)` compiled fine while still passing the
   facade's own recorder to the stack, so the caller's hook was silently
   dropped - the outbox link never fired and the picture would still have
   appeared twice. `test-mms-send.sh` caught it.
2. The forwarding hook added to keep both records only overrode five of the
   fourteen `MmsDiagnostics` callbacks, so `attachmentFitted` went back to being
   a no-op and the encode decision vanished from the trace. Every method is now
   forwarded, and a test pins the full set.

Tests: `test-mms-send-path.sh` (11 checks), `test-mms-send.sh` (10, real send
through the probe on the AVD), `MmsSenderTest`, `MmsSendResultWiringTest`.

**Not verified here:** a send on a real carrier. The AVD answers every send with
code 12, so receipt, delivery reports and the group-MMS semantic change (one
PDU to all recipients, rejected when the profile says group MMS is off) still
need a SIM.

## MMS: carrier refusals, live update, and a reason for a rejected PDU (2026-10-10)

Second round, from a device report. Receiving works from one sending app but
not another, so the difference is in how the *sending* client encoded the
message, not a carrier quirk.

| Change | Where |
|---|---|
| `PduParser.failureReason` names the rule that refused a PDU | `pdu/PduParser.kt` |
| Retrieve-Status is checked before a container is demanded, so a refusal parses | `pdu/PduParser.kt` |
| A refusal, or an unreadable PDU under 512 bytes, drops the announcement | `sms/MmsDownloader.kt` |
| `importDownloadedMms` calls `notifyChanged()` | `data/Repository.kt` |
| The send result line carries `httpStatus=` | `sms/SmsStatusReceiver.kt` |

**The unreadable 187 KB PDU is still unexplained.** `failureReason` exists so
the next report says which check refused it; until that line is seen, the
cross-app receiving failure is not fixed. The author's `parseContentDisposition
= false` retry was deliberately **not** taken — it is a guess, and shipping a
guess as a fix is how the real cause gets missed. It is two lines once the
logged reason points at that field.

Changes 2 and 3 fix dead announcements being re-requested on every launch
forever, which is real and explains the three old 56-byte rows looping. They
do not explain the 187 KB PDU, and the report says so.

**Also fixed: `test-mms-retry.sh` leaked its rows.** `seed_pending` was called
in a command substitution, so the `CREATED` it appended to was discarded with
the subshell and cleanup deleted nothing. The rows stayed pending, so every
later launch re-requested all of them, which filled the Diagnostics event ring
and made `test-mms-diagnostics.sh` report "recorder or report wiring is
broken" on a perfectly healthy build. Tracked in a file now; a run leaves zero
rows behind.

Tests: `aCarrierRefusalWithNoMessageContainerStillParses`,
`aRejectedPduRecordsWhichRuleRefusedIt`,
`aParsedPduClearsAPreviouslyRecordedFailure` (all fail without the change);
`test-mms-send.sh` gained the `httpStatus=` check (fails without it);
`test-mms-pdu.sh` now runs the `transport` package too.

**Not verified here:** anything needing a real MMSC. The refusal path, the
187 KB PDU and the retry budget all need a SIM; the AVD answers every download
with an I/O error, so those branches are covered by JUnit only.

**Still to do:** the picture fitter still caps dimensions from
`SmsManager.getCarrierConfigValues()`, which reports the AOSP defaults when the
carrier sets nothing. Wiring `Mms.receive` to the receiver would retire
`MmsDownloader`'s own announce/store path and answer the carrier at the same
time.

## MMS send and receive actually reach the MMSC (2026-10-10)

An incoming MMS was never stored and every download failed with code 5; a send
failed with code 4. Three separate causes, none of them the picture size the
report blamed it on (the PDU was 37 KB).

| Change | Where |
|---|---|
| WAP push is parsed and stored instead of relying on a platform-filed row | `sms/MmsReceiver.kt`, `sms/MmsDownloader.kt` |
| Download destination is a staging file, not a `content://mms/<id>` row | `sms/MmsStaging.kt` (new), `sms/MmsDownloader.kt` |
| `AnnouncementRows` refuses rather than naming a row the platform cannot write | `sms/MmsFacade.kt` |
| One grant decision for both platform destinations | `mms/transport/PlatformMmsAccess.kt` (new) |
| Phone recipients go out as `number/TYPE=PLMN`, stripped again on read | `pdu/EncodedStringValue.kt`, `PduComposer.kt`, `PduParser.kt` |
| `From` is the insert-address token unless the device can name that line | `sms/MmsFacade.kt` |
| Retrieved message keeps the subscription it was announced under | `data/MmsSupport.kt`, `data/MmsProviderReader.kt` |

**The notification is still never acknowledged.** The dedupe on Content-Location
stops a repeat push being stored twice, but a carrier given no
M-NotifyResp.ind keeps re-delivering, and on a permanently-failed row the
sweep keeps asking for a URL that 404s. `Mms.receive` answers on every branch;
nothing calls it yet, and this change did not wire it up.

**`AnnouncementRows` now refuses on purpose.** Pointing the `:mms` path at a
staging file needs a read-back too — `receive` returns `AWAITING_PLATFORM` and
nothing in `:mms` reads the file back. A refusal defers, which `receive`
already handles; pointing it at a file that nobody reads would store nothing at
all, which is harder to diagnose than the code 5 it replaces.

Tests: `test-mms-download.sh` gained 2 checks (the destination is a staging
file, and no staging file is left behind); `AddressTypeTest` (5) and
`PduComposerTest` pinned against the new 115-octet send request;
`FileProviderWiringTest`/`MmsFacadeWiringTest` inverted onto "no provider row
as a destination", verified failing against the old build.

**Pre-existing failures, not from this change** (each confirmed by rebuilding
unmodified `HEAD` and re-running): `test-mms-support-check.sh` (3) and
`test-alphanumeric-sender.sh` (1).

**Still to do:** the picture fitter still caps dimensions from
`SmsManager.getCarrierConfigValues()`, which reports the AOSP defaults when the
carrier sets nothing — so a 1.2 MB source becomes 231x480 in a 288 KB budget.
Start from a 2048 px long edge and step down with the quality ladder instead.
Wiring `Mms.receive` to the receiver would retire `MmsDownloader`'s own
announce/store path and answer the carrier at the same time.

## F-Droid screenshots trimmed to 8 feature shots (2026-10-09)

`take-fdroid-screenshots.sh` captured 15 shots (12 light + 3 dark) and the
README mirrored 8 of them. The set is now **8 light-mode shots**, each on a
named feature, and the README mirrors all 8:

| # | Shot | Screen |
|---|---|---|
| 01 | `01-home.png` | Conversation list |
| 02 | `02-settings.png` | Settings |
| 03 | `03-chat.png` | Chat thread (Dad) |
| 04 | `04-contact.png` | Contact details |
| 05 | `05-reaction.png` | Long-press reaction picker |
| 06 | `06-typing.png` | Composer with a draft |
| 07 | `07-sim-switcher.png` | Chat menu with fake dual-SIM rows |
| 08 | `08-new-chat.png` | New conversation / contact picker |

- The script empties `fastlane/.../phoneScreenshots` first, so the 15 old files
  are gone and only the 8 remain.
- Two matcher fixes were needed: `verify`/`verify_any` now read the decoded dump
  (`ui.decoded.xml`), because uiautomator escapes 👍 as `&#128077;` and the
  literal never matched; the typed draft had a transposed word ("On smy way").
- `README.md` now points at the 8 files, in two 4-up rows.
- Data comes from `insert-demo-contacts.sh` + `seed-demo-conversations.sh`
  (dummy contacts). Run passes 8/8 checks on `emulator-5554`.

## #304 App not shown in share intents from other apps (2026-10-09)

| Issue | Feature | JUnit | Regression script |
|---|---|---|---|
| #304 | App appears in SMS/text/image share sheets; accepts shared body/image; tapping an image opens a full-screen preview | `ManifestShareIntentFilterTest`, `ImagePreviewWiringTest` | `test-share-intent-filters.sh` |
| #304 (follow-up) | A shared body arrives readable: Latin-1 mangled text repaired, `sms_body`/`EXTRA_TEXT` read, double decoding | `ShareTextTest` | `test-share-intent-body.sh` |

Other apps (bank payment receipts, share-to-SMS) could not hand a message to us
because `MainActivity` only declared `SENDTO` for the `smsto:` scheme and had no
`ACTION_SEND` filter at all.

- **Manifest** now declares `SENDTO` for `sms`, `smsto`, `mms`, `mmsto` and a
  separate `ACTION_SEND` filter for `text/plain`, so the platform offers the app
  in both URI-based and MIME-based share sheets.
- **Intent handling** extracts the shared body from the `?body=` query on an
  SMS URI or from `Intent.EXTRA_TEXT` on an `ACTION_SEND`, then pre-fills the
  chat composer. A `SENDTO` with a recipient opens that chat directly; an
  `ACTION_SEND` without a recipient opens the New Chat picker and carries the
  body through once a contact is chosen.
- `ChatScreen` gained `initialDraft` + `onInitialDraftConsumed` so the shared
  text is applied once and consumed, preventing it from leaking into later chats.
- Verified to **FAIL** on the unfixed build (`1 passed, 4 failed` — `SENDTO sms`,
  `ACTION_SEND text/plain`, and both UI paths missing) and **PASS** with the fix
  (`5 passed, 0 failed`).

### Follow-up: image sharing (same issue)

The reporter came back with "on image share I can't see our message app". The
text fix had added `ACTION_SEND` for `text/plain` only, so a photo's share sheet
— which sends `image/*` — still did not offer the app at all. Fixing the text
case alone left the more common share path broken.

- `ACTION_SEND` now also answers for `image/*`, and a new
  `ACTION_SEND_MULTIPLE` filter covers a multi-photo selection (Gallery shares
  those as a list, which `EXTRA_STREAM` as a single Uri would miss).
- `sharedMediaFromIntent` reads `EXTRA_STREAM` in both its single-Uri
  (`ACTION_SEND`) and list (`ACTION_SEND_MULTIPLE`) forms, falling back to
  `clipData` for senders that use that instead.
- **The incoming URI is copied into the app's cache before anything else.** The
  grant a share intent carries is scoped to the *task*, so it dies with the
  activity — and the share flow necessarily outlives it, because the user still
  has to pick a recipient. Reading the caller's URI at send time would fail
  intermittently with no obvious cause. The copy is what travels on, which the
  script asserts via the stored `media_uri` containing `/shared/`. The copy also
  keeps a file extension, so the URI still resolves to a MIME type (see below).
- Shared text accompanying a shared image is that image's caption, not a second
  message, so it is sent with the MMS (`sendMediaMessage` gained a `caption`
  parameter) and never also left sitting in the composer. Text and media are
  read from one `LaunchedEffect` so the two cannot disagree about which case
  they are.
- Tests: `ManifestShareIntentFilterTest` +2 (`image/*` under `SEND`,
  `image/*` under `SEND_MULTIPLE`).
- Regression: `test-share-intent-filters.sh` extended with the two filter
  queries, the recipientless-image picker check, and an end-to-end send
  asserted from the database *and* from the rendered bubble. Verified the honest
  way — removing only the two image filters, rebuilding and reinstalling — it
  reports **5 passed, 4 failed**; restored, **12 passed, 0 failed**. The
  extension assertion was likewise confirmed by reverting just
  `sharedExtension()` in place (**11 passed, 1 failed**). Final state is
  **14 passed, 0 failed**.

  Two traps here, both paid for in a debugging round:

  1. **The delivered status is not observable here.** The carrier config has no
     MMS keys, so every send is answered with code 12 and the row lands as
     `failed`. Asserting delivery status would be a permanent false failure;
     the stored row is the signal. This is the same trap as `test-mms-send.sh`.
  2. **`tap_text "Send to"` never matches.** The New Chat row label is
     `Send to “<number>”` with curly quotes, so an exact-text match misses and
     `center_of_contains` chokes on the quote bytes. The script parses the node
     and taps the enclosing bounds itself.
  3. **A hand-rolled test JPEG is not an image test.** The first fixture was a
     few hand-written bytes ending in an FFD9 marker. Coil could not decode it,
     so the bubble was empty — which read exactly like the extension bug below
     and cost a wrong diagnosis. The fixture is now a real 400x400 PNG encoded
     with `zlib`/`struct` at generation time. A tiny-but-valid image would fail
     the same way: below the bubble's practical size the node never appears.

### The cached copy kept no file extension

Independently of the above, the cache copy was named `share-<ts>-<rand>` with no
extension. `FileProvider` derives a MIME type from the file name, so the stored
URI resolved to no type at all. Coil happened to sniff the bytes and still
render, so this is **not** what made the bubble look empty — but it left the
MMS part's MIME to be guessed downstream rather than declared, which is exactly
the kind of thing that bites on a codec that does not sniff.

`sharedExtension()` takes the extension from the source URI's own path segment
where it is a plausible one, and otherwise from the resolved MIME type
(png/webp/heic/gif, defaulting to `.jpg` as the app already does for an untyped
attachment). The script asserts the stored `media_uri` ends in a real image
extension, which fails against the extensionless name.

### Tapping an image did nothing at all

Third round on the same thread: the image arrived and rendered, but tapping it
did nothing. The image branch of `ChatBubble` wired its `combinedClickable`
`onClick` to the bubble's generic `onTap`, which toggles *link reveal* — a
mechanism an image has no part in, since there is no URL to hide. The tap ran,
changed a state list nothing read, and appeared to do nothing.

- The image branch now routes its tap to a new `onImageTap(msg.mediaUri)`.
  Selection still wins over the preview while the selection toolbar is up,
  otherwise a tap meant to mark a message would open a full-screen view instead.
- New `ImagePreview`: the bubble crops to `ContentScale.Crop` inside a
  260dp cap, so anything legible in the original is illegible there. The
  preview is `ContentScale.Fit` on an opaque backdrop with one close control —
  no zoom, no chrome, because the only question it answers is "what is in this
  picture". Back, the close button, and a tap on the backdrop all dismiss.
  The image swallows its own tap so only the backdrop closes it.
- The `BackHandler` that dismisses the preview is registered **before**
  `leaveChat`'s. Compose dispatches back to the most recently registered
  handler, so registering it last would have made back leave the chat with the
  preview still up.

  This ordering is invisible in the source and only shows up as "back does
  nothing", so `ImagePreviewWiringTest` pins it explicitly rather than leaving
  it to a reviewer's eye.

- Tests: `ImagePreviewWiringTest` (4) — the tap routes to `onImageTap`, the URI
  is held in state and rendered from it, the preview uses `Fit` not `Crop`, and
  back dismisses the preview rather than the chat. These are source-level
  because neither the tap target nor the dismissal is JVM-constructible.
  `ImagePreview` also gets a `@PreviewLightDark` entry, which
  `PreviewCoverageTest` requires of every visual composable in `src/main`.
- Regression: `test-share-intent-filters.sh` taps the rendered bubble and
  asserts the preview opens, then that back closes it. "Full-screen" is decided
  by width, not by a string: the bubble caps at 260dp (~683px at 420dpi) while
  the preview letterboxes across the window, so >800px can only be the
  preview. Verified to **fail** with the tap rewired to `onTap` (**13 passed,
  1 failed**), then **14 passed, 0 failed** restored.

  Two environment traps here, both of which produced a wall of failures that
  had nothing to do with the change under test:

  1. **A fresh install shows "Set as default SMS app?" over everything.** It
     appears once, on first launch after an install that is not the role
     holder, and it sits on top of whatever the share intent opened — so every
     UI assertion downstream failed while the manifest queries still passed.
     The script now dismisses it as setup.
  2. **The AVD dropped off the bus mid-run** and the script kept driving a dead
     device, reporting each step as a product failure. `require_device` now
     aborts instead, the same guard `take-fdroid-screenshots.sh` uses. This one
     cost a real debugging detour: the failures looked like a regression in the
     code that had just been green.

## #304 follow-up: a shared body arrived garbled (2026-10-11)

The reporter confirmed the app now appears in Bank Mellat's share list, so the
first half of #304 was right. Two problems remained, and they turned out to be
different bugs with the same symptom.

The garbled text is **Latin-1 mojibake**: `Ù…Ø±Ù†` is what UTF-8 bytes read one
byte per char look like. The bank app escapes its own URI that way, so the body
it hands over is already damaged, and we forwarded it verbatim — to the composer
and then over the air. Confirmed against the screenshots, where the mangled run
matched byte for byte.

- **`ShareText.repairMojibake`** undoes it, but only when the result is
  unambiguous: pure Latin-1, no non-Latin letter already present, and it turns
  back into text that has one. `Café` stays untouched because `E9` alone is not
  valid UTF-8. A malformed sequence is refused outright rather than replaced
  with U+FFFD, which would swap one wrong body for another.
- **The Latin range has to be `code < 0x0250`**, not `0x41..0x5A || 0xC0..0x24F`.
  `ª` and `º` are letters at `00AA`/`00BA`, below `00C0`, and Persian receipts
  produce both — so the tighter range read mangled text as non-Latin and the
  repair never fired. The unit test caught this on its first run.
- **`sms_body` is now read first.** Every other SMS app checks it before the
  `?body=` query, and the order has to match theirs: an app that fills both
  means the extra. Bank Mellat puts the receipt there, so we were taking the
  URI's damaged copy and ignoring the clean one.
- **`EXTRA_TEXT` is read on every action**, not only `ACTION_SEND` — the bank
  fires `SENDTO`.
- **`percentDecode` decodes twice.** `Uri.decode` undoes one layer, so a body
  escaped twice reached the composer as literal `%D9%85` and was sent as those
  eight characters. The second pass is a no-op unless escapes survive the first.
  `+` is left alone: this is a URI, not an HTML form.
- Consecutive `%XX` escapes decode as **one** character, not one per byte.
  Decoding byte by byte would produce exactly the mojibake being fixed.

- Tests: `ShareTextTest` (15) — query extraction, empty/absent `body`, double
  decoding, the exact `sms_body`-style mangled receipt, `Café`/`Grüße` left
  alone, malformed `%` preserved, `+` untouched.
- Regression: `test-share-intent-body.sh` (new), 7 checks. Verified to **fail**
  on the pre-fix build (**2 passed, 5 failed** — the two passes are the
  no-regression controls), then **7 passed, 0 failed**.

  Two traps in writing it, both of which made the script report a false pass:

  1. **`iconv` cannot produce the mangled string.** This locale rejects the
     Persian bytes it is handed, so it exits with an empty result rather than
     the Latin-1 reading the sender actually sends — and an empty body trivially
     "passes". Built with Python instead.
  2. **An empty composer must not match.** `"" in x` is true for every `x`, so
     the dropped-`sms_body` case read as a pass on the broken build. That check
     is why the pre-fix run is 5 failures and not 3.

  The composer is read from the `EditText` node specifically. Taking the longest
  `text=` instead picks the contact header, which is as long as a short body and
  is on screen whether or not the body arrived.

## #300 follow-up: screen wake still failed with Privacy mode on (2026-10-09)

The first #300 fix wired up the full-screen intent, but `shouldWake()` still
required `!privacyMode`. The reporter's diagnostics showed Privacy mode was
enabled, so the screen never woke even though every other link in the chain
(permission, channel importance, keyguard) was healthy.

- Privacy mode now hides content from screenshots/recordings; it no longer
  blocks the screen-wake path. The full-screen-intent trampoline no longer
  forwards to `MainActivity` (which would surface content over the keyguard);
  it just turns the screen on and lets the heads-up notification show.
- The trampoline also acquires a short `SCREEN_BRIGHT_WAKE_LOCK |
  ACQUIRE_CAUSES_WAKEUP` to force the panel on for Samsung/OneUI devices where
  `setTurnScreenOn` alone is not enough.
- `MainActivity` gained a debug probe `--ez privacy_mode true|false` so the
  regression script can drive the toggle without UI navigation.
- Tests: `WakeOnLockTest.wakesInPrivacyMode` (was `neverWakesInPrivacyMode`);
  `FullScreenIntentWiringTest.trampolineAcquiresAScreenWakeLock`.
- Regression: `scripts/test-notification-wake.sh` now locks the device with
  Privacy mode enabled, sends an SMS, and asserts the screen wakes. Verified
  to **FAIL** when `shouldWake` is restored to require `!privacyMode`
  (`13 passed, 1 failed`), then **PASS** with the fix (`14 passed, 0 failed`).

## Dependency bump sweep (2026-10-09)

Bumped all open Dependabot PRs and verified the integration points still work:

| Dependency | From | To | Where changed |
|---|---|---|---|
| `actions/cache` | v4 | v6.1.0 | `.github/workflows/pr-build.yml` |
| `github/codeql-action/*` | v4.37.9 | v4.38.2 | `.github/workflows/security.yml` (init, analyze, upload-sarif ×2) |
| `androidx.core:core-ktx` | 1.16.0 | **held at 1.16.0** | `gradle/libs.versions.toml` — 1.19.x requires `compileSdk 37+`, which breaks F-Droid |
| `androidx.fragment:fragment-ktx` | 1.6.2 | 1.9.1 | `app/build.gradle.kts` |
| `io.coil-kt.coil3:coil-compose` | 3.3.0 | **held at 3.3.0** | `gradle/libs.versions.toml` — 3.6.x requires `compileSdk 37+`, which breaks F-Droid |
| `com.googlecode.libphonenumber:libphonenumber` | 8.13.55 | 9.0.40 | `gradle/libs.versions.toml` |
| `org.json:json` | 20240303 | 20260814 | `app/build.gradle.kts` (test-only) |
| Gradle wrapper | 9.6.0 | 9.8.0 | `gradle/wrapper/gradle-wrapper.properties` |

- `DependencyApiSmokeTest` pins the JVM-visible APIs: libphonenumber
  parse/format/display, `org.json` round-trip, and class availability for
  Coil3, `androidx.core` NotificationCompat and `androidx.fragment`
  FragmentActivity.
- Regression: `scripts/test-dependency-bump.sh` builds, installs, cold-launches,
  checks New Chat number normalization (libphonenumber), incoming-SMS
  notification posting (`androidx.core`), and the App lock settings row
  (`androidx.fragment`). **8 passed, 0 failed** on `emulator-5554`.
- F-Droid build verified with `gradlew-fdroid assembleRelease`: Gradle 9.8.0
  was downloaded from the transparency log and the release APK built cleanly,
  keeping `compileSdkVersion='36'` and `compileSdkVersionCodename='16'`.
- Full `./gradlew testDebugUnitTest` stays green.
- `.github/dependabot.yml` now ignores minor/major updates for
  `androidx.core:core-ktx` and `io.coil-kt.coil3:coil-compose` until the
  project is ready for `compileSdk 37+`.

## 3-digit service/short codes (198, 199) could not be sent (2026-10-08)

`PhoneNumberUtils.isLikelyPhoneNumber` required 4–15 digits, so India's
198/199-style service numbers were treated as non-dialable. The shared gate
`AddressIdentity.isReplyable` therefore disabled the New Chat "Send to" row,
hid the chat composer for existing short-code threads, and stripped reactions /
notification replies from them.

- Split the dialability decision from the E.164-parse gate:
  - `isDialableAddress` admits 3–15 digit numbers (short codes replyable).
  - `isLikelyPhoneNumber` stays 4–15 digits so libphonenumber never tries to
    parse a short code; `toE164` returns null and the address survives verbatim.
- `AddressIdentity.isReplyable` now uses `isDialableAddress`.
- Tests: `PhoneNumberUtilsTest.shortServiceCodesAreDialableButNotE164Parsed`,
  `AddressIdentityTest.shortServiceCodesAreReplyable`.
- Regression: `scripts/test-short-code-send.sh` — New Chat accepts 198, the
  Send-to row is clickable, and the opened chat shows a composer. **4/0** on the
  fixed build.

## New Chat now focuses the search field and opens the keyboard on launch (2026-10-08)

The New Chat screen opened with the search field unfocused, so the user had to
 tap it before typing. It now requests focus in `LaunchedEffect(Unit)` and the
TextField modifier wires a `FocusRequester`, bringing the keyboard up
automatically.

- `NewChatScreen.kt`: `remember { FocusRequester() }`,
  `LaunchedEffect(Unit) { focusRequester.requestFocus() }`, and
  `Modifier.focusRequester(focusRequester)` on the search `TextField`.
- Test: `NewChatScreenFocusTest` (source-level wiring: requester, launch effect,
  and modifier all present).
- Regression: same `scripts/test-short-code-send.sh` asserts the EditText has
  `focused="true"` immediately after opening New Chat.

## The "Advanced" label drifted: five sweep scripts could never open the screen (2026-10-08)

The settings row is titled "Advanced settings", but `center_of`/`tap_text`
match node text **exactly**, so `tap_text "Advanced"` never matched it.
Scripts whose fallback was `tap_contains "Advanced"` still worked
(`test-hide-links.sh` does exactly that), but the ones whose fallback was
`center_of_contains` — which only *computes* coordinates and never taps — or
which had no fallback at all failed everything downstream: `test-diagnostics`
(1/7), `test-codeql-cleanup`, `test-advanced-move` (5/18), `test-keywords`
and `test-backup-sim-coil` all failed at "could not open Advanced" /
"Diagnostics row not found" / "Blocked keywords dialog did not open".

- Normalised every row **lookup** to the real label: `tap_text`, `scroll_to`,
  `scroll_until`, `tap_until`, `center_of`, `center_of_text`, `y_of`,
  `textxy`, `tap_settings_row`, `assert_gap_between_rows` and the
  `grep 'text="Advanced"'` scans — 34 lines across 19 scripts. Genuine
  substring uses are untouched: `tap_contains "Advanced"`, `grep -q
  "Advanced"`, and the settings-search `type_text "Advanced"`.
- Re-run green: `test-diagnostics` **8/0**, `test-codeql-cleanup` **20/0**,
  `test-advanced-move` **21/0**, `test-keywords` **19/0**,
  `test-backup-sim-coil` **16/0**.
- Regressions: `test-hide-links` **29/2** (the same two pre-existing
  copy-helper failures) and `test-accessibility` **5/19** — verified
  *identical* with the original file restored against the same build, so its
  19 failures are a separate pre-existing drift in the accessibility feature
  flow (the master toggle does not reveal the options), not the label.

## run-all-tests.sh verdict (2026-10-08)

Full sweep on `emulator-5554` against the branch tip after the 13-fix pass:
**26 of 36 steps clean, 10 fail — every failure reproduces on the pre-session
baseline (`a244e97`, installed from a detached worktree) or needs a component
this AVD does not have. None is attributable to the fixes.**

| Script | Cause |
|---|---|
| `test-diagnostics.sh`, `test-codeql-cleanup.sh` | Advanced never opens — same drift as below |
| `test-advanced-move.sh`, `test-keywords.sh`, `test-backup-sim-coil.sh` | same drift |
| `test-backup-restore.sh`, `test-import-mirrors-provider.sh`, `test-merge-import.sh`, `test-import-loading.sh` | backup/import UI flows on this AVD — identical on the baseline ("Set backup PIN dialog not shown", "not found in picker") |
| `test-issue-183-split-threads.sh` | requires the third-party `SMS Import / Export` APK, not installed |

Baseline confirmation: `test-diagnostics.sh` **1/7** and
`test-import-mirrors-provider.sh` ("Set backup PIN dialog not shown") fail
identically with the pre-session APK installed.

**Known script drift (worth a fix, pre-existing):** `center_of`/`tap_text`
match the node text **exactly**, and the settings row is now titled
"Advanced settings" (it was "Advanced"). `tap_text "Advanced" || tap_contains
"Advanced"` still works — `test-hide-links.sh` does exactly that and passes —
but the scripts whose fallback is `center_of_contains` (which only *computes*
coordinates and never taps) never open the screen and fail everything after.
14 scripts contain the exact-match call; the fix is one line each
(`tap_text "Advanced settings"`, or `tap_contains` as the fallback).

## The :mms network request excluded MMS-only APNs and ignored the subscription (2026-10-08)

`MmsNetworkBinding` asked for `NET_CAPABILITY_INTERNET` alongside MMS, so the
one network the carrier provisions for MMS — an MMS-only APN, which has no
INTERNET capability — was excluded outright; and the request carried no
subscription specifier, so on a dual-SIM device SIM B's exchange could run on
SIM A's network.

- The request now requires only MMS (on the cellular transport) and pins the
  subscription with a `TelephonyNetworkSpecifier` when one is named. What the
  request has to be is a pure `MmsNetworkSpec` (pinned when the id is a real
  subscription, i.e. > 0), so the decision is JVM-tested.
- The connectivity manager became a constructor seam: the platform's
  `getSystemService(Class)` is *final*, so a context stub could not vary it,
  and under the unit-test stubs `NetworkRequest.Builder()` answers every call
  with a default, so the request object itself carries nothing to assert. The
  builder's source is therefore pinned by `MmsNetworkRequestWiringTest`
  (MMS yes, INTERNET no, specifier only when named) — the honest regression
  for a shape a JVM test cannot construct.
- New `scripts/test-mms-network.sh` gates all five tests by name.
  Break-the-fix: restoring the old request shape in place (INTERNET re-added,
  specifier removed) fails the two wiring tests — `4 PASS / 1 FAIL`; restored,
  `5 / 0`.

## :mms acknowledged partial messages and left failed sends in the outbox (2026-10-08)

Two send/receive bookkeeping faults, both found in review and both invisible
to the existing tests because those tests asserted the fake's recorded call
rather than the provider row:

- **A failed part write still returned success.** `persistIn` ignored
  `persistPart`'s result, so a message whose attachment never landed came back
  as persisted — and the inbound path acknowledges retrieval on any non-null
  result. A failed part now rolls the written parts back and returns null.
- **A refused send stayed in the outbox.** The failure branches called
  `setPendingErrorType(outbox, …)`, but that writes `ERROR_TYPE` on the
  *message* URI while the pending queue lives at `content://mms-sms/pending`
  (and nothing populates it). The row was never moved, so a failed send looked
  in flight forever. It now moves to `MmsBox.FAILED` — the non-addressable
  failed box the store contract already pins.
- **Two sends in the same second shared an id.** `transactionIdFor` hashed
  second-resolution time + recipients + class only, and the id is the MMSC's
  only deduplication key (the callback's request code derives from it too). A
  per-process nonce, clock-seeded so a restart does not repeat the previous
  run, is now folded in.

- `TelephonyMmsStoreTest` +1, and `MmsFacadeTest`'s refused/unreadable send
  tests rewritten to assert the *failed box* instead of `pendingErrors`.
  `SendReqBuilderTest.twoSendsGetDifferentTransactionIds` (its two sends were
  a second apart) became `twoSendsInTheSameSecondGetDifferentTransactionIds`.
  The fake resolver gained the whole-parts-collection delete the rollback uses.
- Break-the-fix: with only the production changes stashed, those 4 tests fail;
  restored, `:mms` is green.
- New `scripts/test-mms-facade.sh` gates the three send guarantees by name (a
  rename would otherwise leave the suite green); `test-mms-store.sh` guards
  `aMessageWhoseAttachmentCouldNotBeWrittenIsNotPersisted`. Both re-run green:
  **6/0** and **5/0**.

## The :mms parser rejected valid bare forms and escaped on forged lengths (2026-10-07)

Two hostilities, both found in review:

- **Valid bare forms were rejected.** `readContentType` always demanded a
  value-length first, and `readEncodedStringValue` always demanded
  value-length + charset — but both values legally arrive bare (OMA-MMS-ENC:
  Content-type-value is Constrained-media | Content-general-form, and
  Encoded-string-value is Text-string | Value-length Char-set Text-string),
  and the reference accepts both. A carrier sending either got a null PDU
  instead of its message.
- **A forged encoded-string length escaped as a crash.** `index + length`
  was computed before checking the length against what actually remained, so
  a length near `Int.MAX_VALUE` overflowed the stop index negative, slipped
  past the bound check, and a later read threw
  `ArrayIndexOutOfBoundsException` — which `parse()` did not catch, breaking
  the never-throws contract on hostile input.

Both sides now read the leading octet the way the reference does (below 0x20
is a length, anything else is already the value; 0x00 is the empty value),
the length is checked against `remaining` before any index arithmetic, and
`parse()` catches an out-of-bounds read as defense in depth.

- `PduParserTest` +4: the bare constrained-media Content-Type, the bare
  text-string To, the empty encoded value, and the forged length (which
  fails pre-fix by *escaping*, not by asserting).
- Break-the-fix: with the production changes stashed, all four fail — the
  forged-length one via the escaping exception; restored, all green.
- `scripts/test-mms-codec.sh` now gates the four parser-contract tests
  alongside the three composer vectors: 7 named tests, **21/21**.

## The :mms wire format disagreed with the reference stack (2026-10-07)

Two conventions the module's own round trips could not see, both found in
review and both pinned against the production reference stack rather than
against the module's own parser:

- **Uintvar groups went out least-significant first** — 128 was `0x80 0x01`
  where WAP-230 §3.1 (and the reference) require `0x81 0x00`. Writer and
  reader agreed with each other, so every in-house round trip passed and only
  a carrier would have rejected the PDU.
- **X-Mms-Content-Type was emitted first** — the composer sorted headers by
  field code, where 0x84 sorts before Message-Type (0x8C). The reference
  parser stops reading headers at Content-Type, so every mandatory header
  after it became body bytes.

Both directions are pinned by a new `ComposerParserInteropTest` in the app's
test set (production still sends through the vendored stack; the new
`testImplementation(project(":mms"))` is what lets the two stacks prove they
read each other before any switch-over). The fixture's 300-byte part crosses
the 127-byte single-octet length boundary in both directions. Getting the
reference composer to run JVM-only took a `ContextWrapper(null)` stub — its
constructor stores the resolver but only ever opens it for a part carrying a
data Uri — and the reference writes phone recipients with the `/TYPE=PLMN`
suffix, which the app's own `MmsSupport.phoneAddress` already strips.

- `WspTest`'s two pins were themselves wrong (`0x80 0x01` for 128,
  `0xAC 0x02` for 300) and now pin the wire, not the code.
- `PduComposerTest`'s pinned M-Send.req vector is reordered (Content-Type
  last), and `theContainerContentTypeWritesStartBeforeType` — which asserted
  Content-Type came *first* — became `theContainerContentTypeClosesTheHeaderBlock`.
- `docs/Mms/02-pdu-wire-format.md` records both rules (uintvar most
  significant group first; Content-Type closes the header block).
- `scripts/test-mms-codec.sh`: **21/21** — its vectors are read out of the
  test source, so the reorder flowed in without restating them; its stale
  ascending-order comment updated.
- Break-the-fix, the honest way: with only the production changes stashed,
  the new expectations fail **6 ways** (both interop directions, the pinned
  vector, the container test, both uintvar pins); with them restored, 683
  tests green across `:mms` and `:app`.

## Search leaked hidden content, missed old hits, and announced a bare marker (2026-10-07)

Three follow-ups to the all-history home search, all found in review:

- **A locked message's body leaked through search.** The all-history SQL
  matched raw bodies, so searching a locked message's text surfaced its
  thread — proving the secret the app masks everywhere. **"Hide links" was
  bypassed the same way**: a URL removed from every list and chat still
  surfaced its thread when searched. Both are one rule — a query may only
  match what the user can see — which now lives once, in
  `MessageSearch.matchesVisible` (a locked body never matches; with Hide
  links on, only the redacted body does, through the same `hideUrls` the UI
  paints). SQL stays a LIKE prefilter and cannot quietly disagree with the
  rule. The hide-links setting is threaded through the search state so a
  toggle re-answers the query.
- **Home search surfaced threads the chat could never reach.** The chat
  computed matches only over the loaded window and auto-paging stopped at
  400, so a hit in a 421-message thread was listed at home but unreachable in
  the chat. Matches now come from the whole thread
  (`Repository.messageIdsMatching`), the pager grows past the cap in
  `LOAD_EARLIER_STEP` chunks while a hit is older than what is loaded, and
  the scroll effect re-runs when the focused row finally arrives — without
  re-triggering on later chunk loads, because the marker is the id it last
  scrolled to, so there is no #284-style snap-back.
- **The focused hit replaced its readable text for TalkBack.** The marker
  `contentDescription` swapped the bubble's body for "Search result". It is
  additive now (`A11y.describe(body, marker)`: "see the code. Search
  result"), built on the existing tested join.
- Tests: `MessageSearchTest` (+1: visible matching never sees locked bodies
  or hidden links) and `A11yTest` (+1: the announcement keeps the body).
  New `scripts/test-search-privacy.sh` — fails before the fix with the two
  leaks (`2 passed / 2 failed`, the toggle verified on through the app's own
  prefs), passes after `4/0`. Its settings navigation force-stops first,
  because the `open_settings` deep link only opens from a cold start — that
  cost a debugging round to find.
  `test-home-search-all-messages.sh` re-anchored on a 421-message thread
  whose only hit is the *oldest* message (seeded in one recursive-CTE
  insert) — fails before (`1/2`), passes after (`3/0`). The three
  search-result marker greps (scroll / highlight / all-messages) now match
  the combined announcement. Re-run green: `test-chat-search-scroll` (5/5 —
  the scroll rework kept the no-snap-back), `test-chat-search-highlight`
  (3/3), `test-in-chat-search` (8/8), `test-home-search-flicker` (3/3),
  `test-home-search-phone` (10/10). `test-hide-links` fails its two
  copy-round-trip helper assertions **identically on the stashed baseline**
  — pre-existing helper flake, not from this work.

## The composed PDU was served from outside the FileProvider's cache root (2026-10-07)

`MmsComposer.pduContentUri` built the outgoing PDU's content URI by hand —
`content://<authority>/<filename>` — while `file_paths.xml` exposes the cache
root under the `mms` name segment, so the real URI was
`content://<authority>/mms/<filename>`. The telephony process reads the PDU
from that URI over binder (`IMms.sendMessage` — nothing is read in-process),
so no send could ever be opened. `test-mms-send.sh` still passed: it accepts
`msg_box=5` and status `failed`, and on this AVD the platform answers every
send with code 12 (`MMS_ERROR_MMS_DISABLED_BY_CARRIER`) regardless of the URI,
so the send outcome cannot distinguish a readable PDU from an unreadable one.

- The URI now comes from `FileProvider.getUriForFile`, so the URI and the XML
  path mapping cannot drift apart again — the mapping has one owner
  (`file_paths.xml`). A new `FileProviderWiringTest` pins that contract at the
  source level: the composer must derive the URI through `getUriForFile` and
  must not hand-build a `content://` URI, the manifest authority must be
  `${applicationId}.fileprovider`, and the cache root the PDU is written to
  must be the one the XML exposes.
- Two diagnostic log lines make the two ends observable: the composer logs the
  composed URI and size (`MmsComposer` tag), and the sent callback logs the
  platform's result code (`MmsSend`). The code-12 finding above is what the
  second one surfaced.
- `scripts/test-mms-send.sh` gained a URI-shape assertion (the composer's log
  line must show the PDU under the provider's `mms/` root). Verified the honest
  way: **8 PASS / 1 FAIL** with the hand-built URI restored and a fresh build +
  reinstall, **9 PASS / 0 FAIL** with the fix. `test-mms-carrier-config.sh`
  re-run green (8/8) — it drives the same composer through the debug probe.
- Honest limitation, recorded here: the platform-side *open* of the fixed URI
  could not be observed end-to-end on this AVD — every send is answered with
  code 12 with both the broken and the fixed URI, no MMS keys are set in the
  carrier config, and the phone process logs nothing about the send. The URI's
  correctness is pinned by its shape, the XML contract, and the wiring test,
  not by a completed transfer.

## Incoming MMS was requested from a made-up URL, and the WAP push was dropped (2026-10-07)

Two halves of one dead end, both from the #236 receive path. The downloader
asked the platform to fetch the **package name** as the MMS location URL
(`downloadMultimediaMessage(context, context.packageName, …)`), and the
receiver required `intent.data` — which a WAP push never carries, the PDU
rides in the broadcast's "data" extra — so a real push never started a
download at all. Even a perfect sweep asked the platform to fetch
"com.anindra.messages".

- The pending row carries the real destination: the provider's `ct_l`
  (Content-Location). `MmsProviderReader.pendingDownloads()` now returns
  `MmsSupport.PendingDownload(id, contentLocation)` per announced row, and
  `MmsDownloader.request` passes it as the location URL, keeping the row URI
  as the content URI the platform writes the RetrieveConf to. A row with no
  `ct_l` is refused with a log line — there is nowhere to point the platform
  at.
- `MmsReceiver` no longer reads `intent.data`: the platform has already filed
  the announced row when it broadcasts, so the push (and every broadcast
  missed while the app was not the default handler) is covered by the same
  `requestPending` sweep. The recognition decision (`isMmsWapPush`) and the
  blank-location rule (`downloadLocation`) live in `MmsSupport`, where they
  are unit-testable.
- Tests: `MmsSupportTest` (+2: WAP-push recognition by action+type, and the
  Content-Location a download can be requested from).
  `scripts/test-mms-download.sh` extended: the pending fixture is seeded with
  `ct_l`, the sweep assertion now requires the request to come **from** the
  seeded Content-Location, and a new section delivers a WAP push (explicit
  component — a shell-sent *implicit* `WAP_PUSH_DELIVER` is never dispatched
  by AMS, confirmed in the broadcast-queue dumps — while the receiver's
  filter registration was confirmed via the package dump's Receiver Resolver
  Table) and asserts the push alone starts the request. Fails before the fix
  with `4 PASS / 2 FAIL` (made-up URL + dropped push, each for its own
  reason), passes after with `6 PASS / 0 FAIL`, verified the honest way
  (fresh build + reinstall before every run).
- `test-mms-retry.sh` seeds now carry `ct_l`, since a row without one is no
  longer requestable — `7 PASS / 0 FAIL` after the change.

## The provider-sync prune deleted every imported MMS (2026-10-07)

`136ae6f` (2026-10-02) taught the doomed-row side of the prune to namespace
MMS ids negative (`providerKey`), but the live provider-id set was still built
with raw positive ids from both transports — so `-id` was never in the set and
**every** provider-backed MMS was pruned by the same `syncFromSystem` pass that
imported it. An imported MMS never survived a sync; it vanished before the
first frame that could show it. `test-mms-import.sh` (#210) had last been run
green on Sep 24, eight days before the prune existed, so nothing caught the
regression.

- The namespacing decision now lives once, in `data/ProviderPresence.kt`
  (`key(transport, sysId)`). `PROVIDER_MESSAGE_SOURCES` carries each source's
  transport so the live-set build keys through it too — both sides of the
  comparison call the same function, so they cannot disagree about which side
  of zero an id lives on.
- `ProviderPresenceTest` (4): the sign convention, the cross-transport
  non-match, and the survival case.
- `scripts/test-mms-import.sh` is the regression — it already covered import +
  a second sync; it just had not been run since the prune landed. Fails before
  the fix at 'existing provider MMS imported' (`1 PASS / 1 FAIL`), passes after
  `5 PASS / 0 FAIL` including idempotent reimport. Verified the honest way both
  times: fresh `assembleDebug` + reinstall before each run.
- `test-sms-mirror.sh` re-run around it: §1–3 green on both builds; §4
  (fresh-install re-import) fails **identically on the stashed baseline** —
  pre-existing, not from this work (same status as `test-chat-render.sh` /
  `test-multipart-sms.sh` below).

## Chat bubble corners: flat joins, one connected block (2026-10-07)

The corner redesign shipped in the #284 working tree squared off each
bubble's *outer* edge (the screen-edge side) and kept the joined side rounded,
so a middle bubble was fully rounded and a run of same-sender messages read
as a stack of separate bubbles. Reviewed against real Google Messages and
rejected. The final design:

| position | received (tS, tE, bS, bE) | sent |
|---|---|---|
| SINGLE | 18, 18, 4, 18 | 18, 18, 18, 4 |
| FIRST | 18, 18, 4, 18 | 18, 18, 18, 4 |
| MIDDLE | 4, 18, 4, 18 | 18, 4, 18, 4 |
| LAST | 4, 18, 18, 18 | 18, 4, 18, 18 |

- Everything except MIDDLE is what commit `9159b0e` originally shipped: a
  lone bubble and the first of a run share the "tail" — only the bottom
  corner on the sender's stack side (start/left for received, end/right for
  sent) is flat, the other three stay rounded — and the last of a run is
  flat on the corner joined from above. MIDDLE alone changed from fully
  rounded to flat on both stack-side corners, so a run reads as one
  connected block.
- `bubbleCorners()` in `ui/MessageGrouping.kt` is the only production change.
  Every bubble surface — the real bubble, the loading skeleton and the
  preview row — plus the `BubbleShape` logcat marker render through it, so
  none can re-derive the corners and disagree (the skeleton's hand-synced
  corner literals had already drifted when the redesign landed).
- `BubbleCornerShapeTest` and `MessageGroupingTest` pin the full table.
- `test-bubble-corners.sh` re-anchored (SINGLE + MIDDLE assertions; its
  FIRST/LAST assertions already described the design, having gone stale
  against the uncommitted redesign rather than against history). Verified
  the honest way, rebuild + reinstall before every run: **2/6 FAIL** on the
  flat-outer design, then **6/2 FAIL** on the flat-both SINGLE design (only
  the two SINGLE assertions failing), then **8/8** after each fix.

## Issue #284 second follow-up: number search is a contact search, and the jump to the top (2026-10-08)

Reporter filed a second patch from a Claude session (`issue-284-number-search-and-chat-scroll.patch`,
written against `ac8ffdb`, never compiled or run where it was written). Four of the five
items shipped; the scroll-to-latest button was declined.

- **A number query is now a contact query and nothing else.** `ConversationList.filter`
  splits on `AddressIdentity.isNumberQuery` (digits plus `+ - ( ) .` and spaces). A
  number query matches addresses only — not `name`, not `snippet`, not
  `messageMatchIds`. That is what stops every chat that merely *mentions* a number
  from being listed, and it also drops the `snippet.contains` path that let a digit
  inside a sender name or a snippet match a number query. `rememberMessageMatchIds`
  bails before the debounce for a number query, so the `LIKE` scan over every message
  body never runs, and it clears `HeldMessageMatches` too or a previous text query's
  ids survive into the number query.
- **`X1 INFO`-style sender IDs no longer flicker per keystroke.** The old
  `matchesNumber` stripped the address to digits, so `X1-SRB` became `"1"` and
  `q.endsWith(a)` was true for every query ending in `1` — present for `101`, gone for
  `1010`, back for `10101`. An address containing a letter is now rejected outright,
  the same rule `samePerson` already used. `AddressIdentityTest` had a comment
  declaring `matchesNumber("ABC123", "123")` true and "harmless"; that is now false
  and asserted false.
- **A contact is found from the first digits.** A suffix test cannot succeed until
  the query is nearly complete, so containment replaced it — compared against the
  E.164 digits and two national spellings (trunk zero kept, and stripped), which is
  what a contact is actually typed as. The last-seven `compareDigits` rule stays as
  the final fallback. New `PhoneNumberUtils.nationalDigits` derives the national run
  via libphonenumber and is cached on the canonical E.164, so it is one `format` per
  unique number rather than one per keystroke.
- **One and two digits leave the list unfiltered.** Both the number-match and the
  message-search paths reject a query under `MIN_SEARCH_DIGITS`, so a query in that
  window used to match nothing and blanked the list mid-typing. New
  `AddressIdentity.tooShortToBeNumber`, checked *before* the number-query branch —
  that ordering is load-bearing and was wrong on the first attempt.
- **Opening a search result no longer jumps to the top of the history.**
  `searchWantsOlder` keyed on `searchMatches.first()`, the *oldest* match, so one
  ancient hit anywhere in the thread made the pager walk the whole history in
  `LOAD_EARLIER_STEP` (200) jumps while the view sat on the newest hit, which was
  already loaded. It now follows `focusedSearchId`, which is already
  `focusedOverrideId ?: searchMatches.lastOrNull()` — so previous/next still pages an
  older match in on demand.
- **`MainActivity.handoffSearchQuery`** nulls a number query before it reaches
  `chatSearchQuery`, so opening a contact neither scrolls to nor highlights a message.
  Both conversation lists needed no change; they pass the raw query through and this
  decides once for both.

Deliberately **not** shipped, and stated as such in the #284 reply:

- **No scroll-to-latest button.** A missing feature rather than a defect: permanent
  clutter above the composer, in every chat, to work around a bug the paging fix
  removes. Revisit if asked.
- **No message search for number queries.** A code inside a message (an OTP) is no
  longer findable from the home search. In-thread search already covers the whole
  conversation, so it is the better tool for that job anyway.

Tests: `AddressIdentityTest` (+6, incl. the `101`/`1010`/`10101`/`101010` table and
the trunk-zero/leading-zero national forms), `ConversationListTest` (+3),
`test-number-search.sh` (new, 13 checks), `test-chat-search-scroll.sh` (extended:
seed grown past `LOAD_EARLIER_STEP` with an old hit so the jump actually reproduces).

Two traps worth keeping, both paid for in real time here:

- **The scroll seed must exceed `LOAD_EARLIER_STEP`.** At 120 messages the whole
  history lands in a single prepend, the anchor is never lost, and the script passed
  against reverted code — a green run proving nothing. 400 messages makes the pager
  take the 200-row steps that break `LazyColumn`'s bounded-window key anchoring.
- **A body match can mask a broken address match.** Check 2 (partial number finds the
  contact) passed against reverted code once the seed also carried the number inside
  a message body, because `messageMatchIds` surfaced the row on its own. The seed is
  now two-phase: check 2 runs clean, then `seed_self_number` adds the body hit that
  check 4 needs in order to be discriminating.

Unrelated and pre-existing: `test-alphanumeric-sender.sh` check 1 ("alphanumeric
notification wrongly offers a Reply action") fails identically on stock `HEAD`.

## Issue #284 follow-up: contact number, flicker, and the scroll snap-back (2026-10-07)

Three of the four items left open in the #284 thread. Both conversation lists
get the same fix; the legacy list is the *default* (`use_new_ui=false`) and had
neither the message search nor the handoff at all.

- **A saved contact is now findable by its phone number.** `AddressIdentity
  .matchesNumber` was a digits-only suffix test, which cannot see a national
  spelling: the thread holds `+919876543210` while the contact is dialled and
  typed as `09876543210`, and neither digit run suffixes the other. It now falls
  through to the last-seven `ContactLookup.compareDigits` rule that contact
  lookup already uses, rather than keeping a second, narrower copy of it.
  Note `+20…` (Egypt) happened to suffix-match already — `2` + `0` + N — so a
  test using it proves nothing; 91 and 44 are the cases that actually failed.
- **The result list no longer blanks on every keystroke.** A number query
  matches no contact name, so the whole result set came from the message-match
  flow, and collecting it with an empty initial value emptied the list for a
  frame each time. `HeldMessageMatches` now keeps the outgoing ids until the new
  query answers, and the query is debounced. The shared search state moved to
  `ui/ConversationSearch.kt` so the two lists cannot drift again — which is how
  the legacy list lost the phone-number match in the first place.
- **Scrolling in a chat no longer snaps back up to the search hit.** The scroll
  effect was keyed on the hit's row *index*, and the pager prepends older
  messages in 40-message chunks, so each chunk load shifted the index and
  re-fired `scrollToItem`. It is keyed on the message id now, and the focused
  match is derived (`focusedOverrideId ?: searchMatches.lastOrNull()`) instead of
  stored as an index that a chunk load used to reset.
- The legacy list now takes `(Long, String)` from `onOpenConversation` and
  passes the query through, so a hit is highlighted and jumped to on the
  default UI as well.

Tests: `AddressIdentityTest`, `ConversationListTest`, `HeldMessageMatchesTest`,
`test-home-search-phone.sh` (extended), `test-home-search-flicker.sh` and
`test-chat-search-scroll.sh` (new).

Two notes worth keeping:

- **The flicker could not be asserted from `uiautomator`.** The blank is one or
  two frames and a dump takes ~1s; Compose's key-based anchoring also restores
  the scroll position afterwards, so nothing persistent was left to check. The
  rule is pinned in `HeldMessageMatchesTest` instead, and
  `test-home-search-flicker.sh` is an end-to-end guard, not a fail-before gate.
- **Scroll assertions must hide the IME first.** The soft keyboard covers the
  lower half of this AVD, so a swipe aimed at the bottom of the screen lands on
  the keyboard and silently tests nothing. This cost real time twice.

## Home-search handoff: highlight + scroll in chat (2026-10-05)

Searching the home list and tapping a conversation opened the chat at the
bottom, so the user could not see where the keyword was. The active home query
is now carried into the chat, which highlights every matching message and
scrolls to the newest hit.

- `ConversationsScreen.onOpenConversation` is now `(Long, String)`; the second
  value is the trimmed query while the search field is open (blank otherwise).
  `MainActivity` keeps it in `chatSearchQuery` and passes it to `ChatScreen`;
  every other way into a chat (new, scheduled, spam, intent, group) clears it.
- `data/MessageSearch.kt` holds the pure rules: case-insensitive `matches`,
  `ranges` for the styled spans (matching without folding keeps offsets valid),
  and `focusedId` for the newest matching message. Unit tested in
  `MessageSearchTest`.
- `ChatScreen` computes the matching ids and the focused id, and the existing
  bottom-on-load effect now prefers the focused row (`scrollToItem`). The match
  is scrolled to once it loads, including after a later chunk arrives.
- The match flashes like a settings jump: the keyword background and the
  focused bubble's border fade in, hold ~1.6s, then fade out (`animateFloatAsState`
  over the app's motion tokens), so the pointer is temporary and vanishes. The
  persistent `Search result` content description (`chat_search_result`, added to
  all 13 locales) stays on the hit so a uiautomator dump can assert it without a
  screenshot. The keyword tint is layered on the finished `AnnotatedString` so
  the animation does not re-run Linkify every frame.
- `test-chat-search-highlight.sh` seeds a conversation named with the keyword
  and one matching message that is the *oldest* of 46, searches the home list,
  opens the row, and asserts the message is visible and marked. Verified to
  FAIL on a build with `focusedId` forced null (rebuilt + reinstalled).

## Reaction chip stays on the message's own side (2026-10-05)

The reaction chip was briefly end-aligned during this work; the user reviewed it
and chose the original behaviour — incoming chip on the left, outgoing on the
right — so the alignment is unchanged. `test-message-reactions.sh` and
`MessageReactionsTest` carry no position assertion.

Observed while checking the physical phone: on a real device that is also the
default SMS handler, the reaction fallback texts (`Reacted 👍 to …` /
`Removed 👍 from …`) showed up as ordinary messages in the thread. That is the
#188 app-to-app protocol being echoed/stored by the sending side; the local
single-emulator roundtrip test cannot see it. Left as-is pending a decision.

- `test-reaction-roundtrip.sh`'s "ordinary text still stored" check matched
  every `just a normal reply%` row, including orphans left by other scripts
  whose rowids were later reused; it now matches the run's unique body.

## Home search across all messages (2026-10-06)

Issue #284 feedback: the home search only matched a conversation's newest
message (the snippet). A word buried in an older message did not surface its
thread, even though the query already carries into the chat and jumps to a
match.

- `Repository.conversationIdsMatchingMessage(query)` returns the ids of
  conversations with a matching non-deleted message (`body LIKE %query%`,
  escaped, observed like the other flows).
- `ConversationList.filter` takes that set and matches it alongside
  name/address/snippet/number, so a hit anywhere in a thread lists it. The
  parameter sits before the trailing `snippetFor` lambda so existing trailing
  lambda call sites keep compiling.
- Opening the thread still uses the handoff: it scrolls to the newest matching
  message and flashes it.
- Tests: `ConversationListTest.aHitAnywhereInTheThreadSurfacesTheConversation`;
  `test-home-search-all-messages.sh` seeds a thread whose only hit is 30
  messages old, searches it, and asserts the thread lists and opens on the hit.

## In-chat search (2026-10-05)

The overflow menu gained a Search item that opens a search field in the top bar
(same styling as the home list) and matches **only the open conversation**.

- `ChatScreen` holds `searchOpen`/`chatQuery`; the active query is the in-chat
  one while open, otherwise the home-list handoff. `MessageSearch.matches`
  filters `messages`, `step` clamps the next/previous movement.
- The bar shows a `n of m` counter and up/down buttons (`Previous match` /
  `Next match`); typing focuses the newest hit, Previous walks older, Next
  newer. Every move scrolls to the hit and replays the same flash highlight as
  the handoff. Back closes the search.
- The two arrow buttons are a compact pair (36dp targets, 28dp glyphs, with
  `LocalMinimumInteractiveComponentSize` cleared) so they sit close together
  instead of the default 48dp-apart top-bar actions.
- The search `TextField` pins `textStyle = bodyLarge`, otherwise it inherited
  the top bar's title style and rendered much larger than the home search.
- New strings `chat_search`, `chat_search_hint`, `chat_search_previous`,
  `chat_search_next`, `chat_search_counter` in all 13 locales.
- `ChatSearchBar` has a preview; `ChatTopBar` previews pass `onSearch`.
- `MessageSearchTest` covers `step`; `test-in-chat-search.sh` seeds two hits 20
  messages apart, opens the menu, types, and walks previous/next.

## Shorter swipe-to-act (2026-10-05)

Making the required swipe for a conversation action smaller. Google Messages
commits on a short flick, but M3's `SwipeToDismissBox` has a hardcoded
mid-drag target switch at **half the row** (issuetracker 471021165), and the
app additionally gated the release on `progress >= 0.65f`, so the gesture
needed ~65% of the width.

- The fraction now lives once in `SettingsLayout.SWIPE_COMMIT_FRACTION`
  (`0.30f`) and is passed to **both** `positionalThreshold` and the
  `confirmValueChange` gate in `SwipeConversationItem` (`ConversationsScreen.kt`)
  and in `LegacyConversationsScreen`. A slow release is settled through
  `positionalThreshold`, so 30% commences the action; because the fraction sits
  below the library's hardcoded half-row switch, that switch can no longer
  decide the gesture.
- `test-swipe-threshold.sh` previously pinned 31%/56% travel as "must bounce".
  Re-anchored to 17% bounces / 39% commits. The new script was verified to
  **fail** on the old 0.65 build (constant temporarily reverted, rebuilt,
  reinstalled) before passing on 0.30 — the same revert also failed
  `SwipeThresholdTest`.
- Tests: `SwipeThresholdTest` (constant is small and both screens gate on it),
  `scripts/test-swipe-threshold.sh`.

## Message reactions (2026-10-05)

Branch `feat/own-mms-package`, issue #188. Long-press a message to attach a
local emoji reaction. The data layer already existed (`messages.reactions`,
`setReactionsSuspend`, `serializeReactions`/`parseReactions`,
`AppViewModel.setReactions`); only the UI was missing.

- The picker is an anchored sibling of the bubble in a custom `Layout`: it is
  placed just above the pressed bubble but the Layout reports the bubble's size,
  so opening it never reflows the list or moves the bubble (a picker inside the
  bubble added its height and pushed everything down; one in the top bar was too
  far away). It animates in and out with a fade + scale, honouring reduce-motion.
  It offers the app's 8 `EMOJIS`; tap toggles.
- A reaction renders as a single bordered pill on the bubble's bottom edge. A
  row of separate surfaces below the bubble read as a message the user sent.
- The picker is shown for the single *selected* message (derived from the
  selection, not a separate pressed-id): selecting a second message hides it,
  and deselecting back to one shows it on the remaining message.
- Reactions are refused on a concealed locked message: the SMS fallback would
  quote its body and defeat the lock. Once unlocked, it can be reacted to.
- Reactions are local-only, but each add/remove also sends a readable SMS
  fallback (`Reacted 👍 to <snippet>` / `Removed 👍 from <snippet>`) through
  `SmsSender.sendRaw`, which stores no row so it never appears as our own bubble.
- The notice is **send-only**: `ReactionFallback` builds the text and nothing
  parses it, so on the receiving install it arrives as an ordinary message
  bubble (`Reacted 👍 to <snippet>`). `36f1adf` had made it a protocol that
  applied the emoji to the referenced message; that was reverted at the user's
  request — the text reads as a message again. Wording kept as-is (English,
  quote-free, so a recipient without the app understands it and a plain
  `sms send` can carry it).
- A locked/concealed message is not reacted to (the fallback would leak its body),
  and the picker is not offered where a message cannot be sent (alphanumeric
  sender IDs, blocked numbers).

Tests: `MessageReactionsTest` (toggle, preserve imported counts, order, quote,
and the locked-message gate); `ReactionFallbackTest` (wording, one SMS segment,
60-char cap); `test-message-reactions.sh` (5/5); `test-reaction-roundtrip.sh`
(5/5 — asserts the notice IS stored as a message and the referenced message
carries no reaction); `test-reaction-cases.sh` (9/9).

Verified to **fail** on the pre-revert build (reverted, rebuilt, reinstalled)
before passing: the roundtrip script reported `reaction was applied to the
referenced message (':1')`.

## Short codes: cannot message "198" (2026-10-08) — OPEN

`isLikelyPhoneNumber` requires 4–15 digits, so a 3-digit short code fails
`isReplyable` → `isPhoneNumber` → the composer is never composed and the chat
renders `AlphanumericNotice` instead ("You cannot send messages to alphanumeric
senders like 198"). `NewChatScreen` gates the same way, so the thread cannot
even be started from search.

Planned fix: split the two questions the single predicate answers. Keep
`isLikelyPhoneNumber` (4–15) gating `toE164`/`displayFor`/`nationalDigits`, so
parse cost and E.164 behaviour are unchanged, and add `isDialableAddress` (no
letters, 3–15 digits) for `AddressIdentity.isReplyable` only. Identity must not
move: short codes have no E.164, so `canonical("198")` has to stay `"198"` or
threads split. The same predicate gates the notification actions (`MainActivity`
394/479/504/559/789), which unblock for free.

Open question for the user: whether 1–2 digit addresses should also become
sendable (plan keeps the floor at 3).

`env.sh` matching fixes found here: `dump_ui` now deletes the remote dump,
confirms it succeeded and retries (a segfault left a stale file that read as the
wrong screen); `ui_decode` decodes the numeric character references uiautomator
writes for emoji (`&#128077;`) so a literal search matches; `ui_has` and
`center_of_top` match against the decoded dump, the latter picking the topmost
of several identical labels (the picker bar vs the reaction badge).

## Unread-at-top defaults off (2026-10-05)

Branch `feat/own-mms-package`. Compared against QUIK SMS (`quik-sms/quik`,
built from source): its `unreadAtTop` preference defaults to `false`, so its
inbox is strictly newest-first. Ours defaulted `unreadAtTopEnabled` to `true`,
so an older unread thread could sit above a newer read one — the actual latest
message was pushed down and took a scroll to find. The default is now `false`;
the "Unread at top" toggle stays available for anyone who wants it.

`ConversationListTest.unreadAtTopDefaultsToOff` pins the default.
`test-unread-at-top-default.sh` (6/6) does `pm clear`, asserts the switch is off
on a fresh install — read from `android layout`, because uiautomator is
unreliable against this Compose screen — then proves opting in still toggles the
preference. Against the old default it fails 4/2, so it is a real guard.

## Import & export log restyle (2026-10-05)

Branch `feat/own-mms-package`. The log was a flat column of text with no card
and no status, and the newest run was buried at the bottom. It now reads like
the rest of the settings surface.

- Each run is a `GroupedRowCard` carrying a success/failure disc, the operation
  (Import/Export, or a Restore mark when startup self-healing produced the
  entry), the reason, conflict rows with a warning icon, the `format · mode`
  meta line, and the timestamp.
- The outcome is carried three ways — icon shape, colour, and a status pill
  reading "Succeeded"/"Failed" — so it survives a monochrome screen and a
  screen reader. A second pill shows "Retried N×" when `attempts > 1`.
- Runs are listed **newest first**: the run a user just performed is the one
  they are checking, and it should not sit below twenty old ones.
- The empty state is a centred history icon over the existing text.
- Three strings (`transfer_log_status_ok`, `transfer_log_status_failed`,
  `transfer_log_retried`) were added to the base and **all 12 locales**.
  `TransferLogScreenWiringTest` pins the pills and the newest-first order;
  `test-transfer-log.sh` gained an assertion that the outcome pill renders
  (13/13), verified to fail on a build that drops the wording.

## Backup/restore self-healing with retry and backoff (2026-10-05)

Branch `feat/own-mms-package`. Backup and restore can fail transiently — storage
busy, a MediaStore insert that races, a source stream that opens empty — and a
single attempt meant a periodic backup could wait a whole interval, or a restore
could be abandoned mid-way. Every path is now bounded-retry with exponential
backoff, and an interrupted restore heals itself at startup.

| Layer | What changed | JUnit | Regression script |
|---|---|---|---|
| Retry core | `TransferRetry`: transient vs permanent, capped exponential backoff | `TransferRetryTest` | `test-backup-retry.sh` (8/8) |
| Backup | snapshot once, verify, retry the destination write; partial file deleted | `TransferRetryTest` | `test-backup-retry.sh` |
| Worker | transient failure -> `Result.retry()` (capped), WorkManager exponential backoff, one-shot retry on next launch | `PeriodicBackupSchedulerTest`, `BackupHealthTest` | `test-backup-retry.sh` |
| Restore | staging and merge retried; interrupted REPLACE swap recovered at startup | `ImportRecoveryTest` | `test-backup-retry.sh` |
| Report | transfer log carries `attempts`/`recovered`; Diagnostics prints a Backup section | `TransferLogTest` | `test-transfer-log.sh` |

- `TransferRetry` mirrors `MmsRetry`: `IOException` / SQLite-locked are
  transient, a wrong PIN or corrupt file is permanent and stops on the first
  attempt. The budget is finite (`MAX_ATTEMPTS = 3`); after it the failure is
  recorded and the normal schedule resumes — no unbounded retry.
- The backup snapshots the database once, then retries streaming that stable
  file, instead of re-reading the moving database each attempt. Snapshots are
  unique per run, so a manual backup and the periodic worker can never delete
  each other's file.
- `PeriodicBackupWorker` and the new `BackupRetryWorker` both delegate to
  `AutomaticBackup`. The retry is a **distinct class** so
  `WorkSpec ... LIKE '%PeriodicBackupWorker%'` still names exactly the periodic
  job that `test-periodic-backup.sh` reads back.
- `Repository.recoverInterruptedImport()` runs synchronously in
  `MessagesApplication.onCreate`, before any Activity opens the database: a
  missing live file is rebuilt from `pre_import_backup.db` (or a valid
  `import_temp.db`), and the recovery is written to the transfer log. It keeps
  the pre-import copy if the live file is still broken, so the next launch can
  try again instead of deleting the only history.
- Debug probe `--ez backup_export_probe true --ei backup_fail_first N` injects N
  transient failures into the destination write so the on-device script can
  observe the retry; `--ez transfer_log_probe true` dumps the log.
- `test-backup-retry.sh` was confirmed to fail on the unfixed build (retry and
  recovery disabled): 6 of 8 failed, then 8/8 pass once restored.
- `test-backup-heal-scale.sh` (opt-in; **overwrites local history**) seeds 5000
  conversations / 10000 messages and proves the same two paths at scale:
  retried backup holds all 10000 messages with `integrity_check=ok` (~2.2 s),
  and startup recovery restores the database (~1.0 s) with no OOM or crash.
  It is deliberately **not** in `run-all-tests.sh`.

## #300 Incoming SMS does not wake a locked screen (2026-10-08)

| Issue | Feature | JUnit | Regression script |
|---|---|---|---|
| #300 | Full-screen intent wakes the screen for an incoming SMS | `WakeOnLockTest`, `FullScreenIntentWiringTest` | `test-notification-wake.sh` |

A heads-up popup is a *peek*: the panel stays asleep on a locked screen. Only a
full-screen intent is treated as a user-initiated wake, and the app had neither
the intent nor the permission — which is the whole bug.

- **The chain, all three links required.** `USE_FULL_SCREEN_INTENT` declared in
  the manifest (granted at install up to Android 13; on 14+ it is only
  auto-granted to calling/messaging apps, which the SMS role satisfies);
  `setFullScreenIntent()` on the incoming notification when
  `shouldWake(...)` holds; and `sms/FullScreenSmsActivity`, a translucent
  trampoline that sets `setShowWhenLocked`/`setTurnScreenOn`, forwards to
  `MainActivity` and finishes. The trampoline is deliberately *not*
  `MainActivity` — the platform FSI policy requires the target not be the app's
  primary launch activity. It also re-checks `isKeyguardLocked` on entry and
  bails, so a stale intent cannot hijack a screen the user is already using.
- **`shouldWake` is pure** (locked ∧ notifications ∧ receive-sound ∧ ¬privacy)
  so the truth table is unit-tested without a device. Privacy mode suppresses
  the wake because the trampoline would otherwise surface content over the
  keyguard.
- **Sticky channel demotion** (found on the way, independent of #300):
  `createNotificationChannel()` upserts and **cannot raise importance once the
  user has touched the channel**, so sound, heads-up and FSI die permanently and
  the app has no way back. `recoverDemotedChannel()` deletes and recreates when
  importance is below `IMPORTANCE_DEFAULT`. `IMPORTANCE_DEFAULT` itself is left
  alone — a deliberate "quiet" choice stays respected, only a broken channel is
  rebuilt.
- **Diagnostics** now reports `Full-screen intent: granted/denied`,
  `Channel importance: 4 (high)`, `Keyguard locked: yes/no` and
  `Wake screen for new messages: will wake/headsup only`, plus a hint pointing
  at Settings → Notifications when the permission is denied. That is what
  separates "our code didn't set it" from **OneUI's global "Full screen
  notifications" toggle**, which discards the intent outright and which no app
  can override. It reads the live permission and channel the notifier reads; it
  re-derives nothing.
- **`test-notification-wake.sh`** asserts each link separately (permission,
  channel importance, the screen actually leaving `mWakefulness=Asleep`, and the
  trampoline actually launching), because each can be present while the others
  are not. Verified **9 failures on the unfixed build, 0 after**.

  Four traps, each of which made the script assert the wrong thing. None are
  visible from the JUnit side:

  1. **The AVD has no lock credential.** `isKeyguardLocked` is false, the wake
     is correctly declined, and the test measures the absence of a keyguard
     rather than a broken fix. The script now sets and clears a PIN itself.
  2. **The notification record is consumed on launch.** The platform removes it
     ~250 ms after a full-screen intent fires — narrower than one adb
     round-trip, so polling `fullScreenIntent=` can never catch it. Asserting it
     would be a permanent flake. It is a documented `[SKIP]`; the trampoline
     launch observed in logcat is the real proof, and it is strictly stronger.
  3. **Channel importance dumps as
     `NotificationChannel{mId='messages_default'…mImportance=4}`**, not the
     `NotificationChannel(id=…importance=…)` form the grep first guessed.
  4. **A conversation row's label is in `content-desc`, not `text`**, wrapped
     in bidi isolate marks — so grep the marker alone, not a `text="…"` match.

  Asserting the *outcome* (wake + launch) rather than the notification
  artifact also sidesteps a race worth knowing about: once the screen is on the
  keyguard is unlocked, so the app re-posts the same notification **without** a
  full-screen intent, replacing the record entirely.

## Notification delete, passwordless backup, periodic backup (2026-10-05)

Branch `feat/own-mms-package`. Three GitHub issues in one pass:

| Issue | Feature | JUnit | Regression script |
|---|---|---|---|
| #285 | Notification "Delete" action trashes the newest message | `NotificationDeleteActionTest` | `test-notification-delete.sh` (4/4) |
| #290 | Opt-in periodic backup, Daily/Weekly | `PeriodicBackupSchedulerTest` | `test-periodic-backup.sh` (10/10) |
| #292 | Passwordless (plaintext) backup behind a warning | `BackupPasswordlessWiringTest` | `test-backup-unencrypted.sh` (3/3) |

- **#285** adds `sms/DeleteMessageReceiver` (non-exported), declared in the
  manifest and attached to the per-conversation notification next to Reply and
  Mark as read. It moves the newest incoming message to Trash, so it stays
  recoverable, and cancels the notification. The test asserts the action is on
  the notification via `dumpsys notification`, then fires the receiver as root
  (non-exported receivers are unreachable from a non-app shell) and checks
  `deleted_at>0` on a still-present row.
- **Notification actions** (follow-up to #285): Reply, Mark as read and Delete
  are each gated by their own setting, toggled from Advanced settings →
  Notifications — inline in the legacy Advanced screen, on the Notification
  settings screen in the new UI. `NotificationActionSettingsTest` pins the
  gating and both UIs; `test-notification-actions.sh` (11/11) flips the prefs
  and checks the posted action set with `dumpsys notification`.
- **#292** splits `Repository.backupDatabase` into a shared `writeBackup` and
  adds `backupDatabaseUnencrypted` (plain copy, recorded as `BackupFormat.RAW`).
  There is **no separate "back up without PIN" option**: in the "Set backup PIN"
  dialog, pressing **Save with the PIN fields empty** writes the plaintext
  database behind the warning; a PIN still produces the encrypted file. Both
  UIs behave the same. The test drives the real UI with `android layout` and
  checks the written file's SQLite magic.
- **#290** cannot prompt for the PIN in a background worker, so it schedules the
  same plaintext snapshot. The periodic toggle and Daily/Weekly cadence live
  **inside the "Set backup PIN" dialog** (not General settings).
  `PeriodicBackupScheduler` maps the stored interval to a WorkManager period
  (Daily=1d, Weekly=7d); `PeriodicBackupWorker` skips when the setting is off or
  privacy mode blocks backups. The test reads the schedule back from
  WorkManager's `WorkSpec.interval_duration` and its state, so the toggle's
  effect is proven, not just the switch position.

**New `android` CLI helpers in `env.sh`:** `layout_json`, `layout_center`,
`layout_center_exact`, `layout_has`, `tap_layout`, `tap_layout_exact`,
`scroll_to_layout`, `close_documents_ui`. `android layout` returns JSON with a
`center` and an `off-screen` flag, which the uiautomator-dump helpers cannot
express; note it nests children under `children` (not `content`) and only
captures app windows — the notification shade is SystemUI and stays invisible to
it, which is why #285 asserts on `dumpsys notification` instead.

## Message re-lock kept the body visible (2026-10-05)

Branch `feat/own-mms-package`. Locking a message, unlocking it, then locking it
again left the body readable: the toolbar said locked (toast + "Unlock" label),
but the session reveal cache was never cleared on lock, so `isLockedAndHidden`
stayed false for the rest of the chat session.

The reveal cache is now mutated through `MessageLockState` (lock removes,
unlock adds, `isHidden` is the single render/copy rule), so the DB flag and the
session cache can no longer drift. `MessageLockStateTest` pins the
lock -> unlock -> lock cycle, including that `onLock` removes only the targets.

`test-message-lock-auth.sh` gained a third phase that re-locks and asserts the
body is hidden again. Against the unfixed APK it ran 3 passed / 1 failed
(`re-lock did not hide the body`); after the fix it runs 4 passed / 0 failed.

## `:mms` module: three regression scripts (2026-10-03)

Branch `feat/own-mms-package`. The new `:mms` Gradle module (package
`com.anindra.messages.mms`) replaces the vendored `android-smsmms`. It is **not
yet wired into the app** — `app/build.gradle.kts` still depends only on
`:android-smsmms`, and `grep -r com.anindra.messages.mms app/src` is empty — so
none of these scripts assume new UI exists.

| Script | Covers | Needs an emulator |
|---|---|---|
| `test-mms-pdu.sh` (6/6) | `:mms` PDU + SMIL unit tests, counted from the JUnit XML | no |
| `test-mms-codec.sh` (21/21) | the three golden PDU vectors, octet for octet | no |
| `test-mms-store.sh` (6/6) | provider persistence: the store contract tests | no |

**All three are emulator-free.** They run `./gradlew :mms:testDebugUnitTest`
and read `mms/build/test-results/testDebugUnitTest/`, because the PDU and SMIL
layers are deliberately free of `android.*` imports (`mms/build.gradle.kts`
comments this) so they run under plain JUnit. None of them writes to the
telephony provider database, so they need neither `adb root` nor a writable
`mmssms.db` — the opposite of `test-mms-send.sh` / `test-mms-import.sh`, which
are emulator-only for exactly that reason. That is what makes them usable as a
pre-commit gate rather than as device sweeps.

### Counts come from the XML, not from Gradle's console

`--tests` filters are applied and the numbers are summed from the `<testsuite>`
attributes with `xml.etree`, so a `[PASS] 141 PDU/SMIL tests ran` line is the
count the test task recorded. The results directory is deleted first: a stale
XML from a previous green run is exactly how a script ends up passing on broken
code. `--rerun-tasks` is there for the same reason — Gradle's up-to-date check
would otherwise skip the run that is supposed to be the evidence.

`test-mms-pdu.sh` also requires all nine PDU/SMIL test classes to report a
result file. A `--tests` filter that silently matches nothing still exits 0, so
"the task ran" is not by itself evidence that anything was tested.

### `test-mms-codec.sh` is the one that matters, because a vector can stop being checked

`PduComposerTest` pins three PDUs octet for octet: an 11-octet
M-NotifyResp.ind, a 45-octet M-ReadRec.ind, a 105-octet one-part M-Send.req.
Nothing else would notice if those went away — the parser accepts whatever the
composer produced, so a round-trip test cannot see a wrong header order, and
deleting the assertion leaves the suite green. **Renaming or deleting a golden
test is therefore a silent wire-format regression**, and the script is built to
catch that first:

- the expected octets are **read out of the test source, never restated here**.
  Each vector is parsed from inside that one function's own `hexOf(...)` call,
  so a hex literal in a neighbouring test cannot be swept into it, and the test
  file stays the single copy. Restating the octets in the script would be a
  second copy that can drift from the first.
- the three lengths (11 / 45 / 105) are asserted, so a shortened vector fails
  even if the composer and the vector were edited in lockstep.
- each vector is cross-checked against the **production** field codes, read
  from `MessageType.kt` and `HeaderField.kt` rather than hardcoded — including
  `HeaderField.MMS_VERSION_1_2`, evaluated from its `(1 shl 4) or 2` source form
  so the short-integer encoding of MMS 1.2 is pinned too. Kotlin's `or`/`shl`
  are bitwise, which Python spells `|`/`<<`. If a constant is renamed the
  script **aborts loudly** instead of skipping the check.
- structural invariants that a hand-edited vector still has to satisfy: each
  text field null-terminated, and the M-Send.req body entry's declared
  header/data lengths accounting for exactly the octets that follow.
- finally it runs the three named tests and reads each `<testcase>` by name.

### `test-mms-store.sh` is a stand-in, and says so

The brief was to exercise provider persistence through the app's own
Diagnostics surface rather than emulator-only database writes, *if such a
surface exists*. **It does not.** `DiagnosticsReport` has exactly one MMS line,
`MMS carrier config:` — a per-SIM dump of `CarrierConfigManager` keys from
`SimMmsProbe.carrierFacts`. Nothing in the report reads `content://mms`, so
there is no way to seed a message through Diagnostics and read it back, and
nothing to assert against. Inventing that probe would be inventing UI.

So the script covers the persistence contract where it is specified today: the
store package's JVM tests, which drive `TelephonyMmsStore` against a
`FakeContentResolver`. It names all 23 guarantees it requires
(`boxValuesAreTheProviders`, `fiveIsFailedAndNotATemporaryBox`,
`pendingQueueAsksForDueRetryableRowsOnly`, `subIdProbeRunsOnceAndItsAnswerIsReused`, …)
so a renamed or deleted one fails the script even though the suite stays green.

**Follow-up when `:mms` is wired in:** extend `DiagnosticsReport` to report
provider state (row counts per box, a probe verdict) and rewrite this as a
`uiautomator` script asserting that text. That covers the *real* provider
rather than the fake, which is the whole point of the Diagnostics route.

### Verification — every script proven to fail

A script that passes on broken code is worse than no script, so each was run
against deliberately broken code. `--rerun-tasks` matters here: without it
Gradle skips the run and the script reads the previous green XML.

| Script | What was broken | Observed |
|---|---|---|
| `test-mms-pdu.sh` | `PduComposer.encodeContentType` start/type parameter order swapped | `[FAIL] 2 failing PDU/SMIL tests`, exit 1 |
| `test-mms-codec.sh` | same swap | `[FAIL] failing vector test(s): aOnePartSendReqIsPinnedOctetForOctet` |
| `test-mms-codec.sh` | golden test **renamed** | `[FAIL] PduComposerTest has no @Test named aNotifyRespIsExactlyElevenOctets…` + `only 2 of 3 reported a result` |
| `test-mms-codec.sh` | golden test **deleted** | both the missing-vector line and `only 1 of 3` |
| `test-mms-codec.sh` | vector **edited** to match a swapped composer | `[FAIL] failing vector test(s): aOnePartSendReqIsPinnedOctetForOctet` |
| `test-mms-codec.sh` | MMS-Version header dropped **and** vector + length + name updated in lockstep | `[FAIL] pins 9 octets, not the 11 the wire format requires` + `[FAIL] opens <Message-Type 0x83> <MMS-Version 0x92>` |
| `test-mms-store.sh` | `TelephonyMmsStore` never writes `sub_id` on persist | `[FAIL] 2 failing store tests` (`persistWritesMessagePartsAndAddresses`, `subIdProbeRunsOnceAndItsAnswerIsReused`) |
| `test-mms-store.sh` | `boxValuesAreTheProviders` **deleted** | `[FAIL] these provider guarantees are no longer asserted: boxValuesAreTheProviders` |

The MMS-Version row is the one that matters most: it is a change that keeps the
JUnit test, its vector, its length and its name all self-consistent, and only
the cross-check against the production constants catches it.

### Two traps worth keeping

- **A regex over JUnit XML silently mis-parses.** The obvious
  `<testcase name="…"[^>]*(?:/>|>.*?</testcase>)` cannot match a self-closing
  `<testcase …/>` when the alternation's second branch is tried first across
  lines, so only *some* test names are found — and the script reports "only 1 of
  3 named vector tests reported a result" for a run where all three ran. Use
  `xml.etree.ElementTree`, which gets this right.
- **Gradle failed with `java.io.EOFException`** on `:mms:testDebugUnitTest` once,
  with no compiler error and a `[PASS] the :mms test task produced results`
  line above it. A concurrent build in the same tree was the cause; a re-run
  was green. Not reproducible, and not attributable to these scripts — noted so
  the next agent does not chase it.

**Not in `run-all-tests.sh`.** That sweep installs the APK and drives the
emulator; these three need neither, so adding them would only lengthen a sweep
they do not belong to. Run them directly.

## Telephony declared as an optional hardware feature (2026-09-30)

Lint flagged `PermissionImpliesUnsupportedChromeOsHardware` six times, once per
SMS/MMS/phone-state permission. The manifest requested `SEND_SMS`, `RECEIVE_SMS`,
`READ_SMS`, `WRITE_SMS`, `RECEIVE_MMS`, `RECEIVE_WAP_PUSH` and `READ_PHONE_STATE`
but declared no `<uses-feature>` at all, so the platform inferred
`android.hardware.telephony` as **required**. Google Play filters on that
implied feature, which would have hidden the app from ChromeOS and
telephony-less tablets — the exact devices where the simulated-SIM path is the
only thing that works.

One opt-out before `<application>` fixes all six:

```xml
<uses-feature
    android:name="android.hardware.telephony"
    android:required="false" />
```

`aapt2 dump badging` on the installed APK is the proof, and it is worth reading
the two states side by side — this is not a cosmetic manifest annotation:

| | telephony line in badging |
|---|---|
| before | `uses-feature: name='android.hardware.telephony'` (required) |
| after | `uses-feature-not-required: name='android.hardware.telephony'` |

**Verification**

- `ManifestTelephonyFeatureTest` (5 tests) parses the source manifest and
  asserts the feature is declared exactly once, is `required="false"`, is a
  direct child of `<manifest>` before `<application>`, and that every
  telephony-implying permission actually declared is covered by the opt-out.
  The parser must set `isNamespaceAware = true` or `getAttributeNS` silently
  returns `""` for `android:*` and the tests pass vacuously.
- `scripts/test-telephony-feature-optional.sh` — pulls `base.apk` off the device
  and runs `aapt2 dump badging` on it, so a manifest that is right in source but
  dropped by the merge pipeline still fails. Also relaunches the app to confirm
  the optional feature did not break startup.

Confirmed both fail before the fix and pass after. Ran on the Android 11
(`Pixel_Android11`, SDK 30) emulator. `:app:lintDebug` errors went 80 → 74, the
exact six removed; the remaining 74 are pre-existing and unrelated.

## Permission-gated SIM/carrier reads: explicit `SecurityException` (2026-09-30)

Follow-on to the telephony `<uses-feature>` work. Lint flagged four
`MissingPermission` errors — `getConfigForSubId` in `MmsCarrierConfig` and
`SimMmsProbe`, `activeSubscriptionInfoList` in `SimCard` and `PhoneNumberUtils`.

**This was a signal problem, not a crash.** Every one of the four sites already
handled the denial at runtime: two used `runCatching { }` and two used
`catch (_: Exception)`, and `SecurityException` is an `Exception`. Lint's
`PermissionDetector` credits neither — it wants an explicit
`catch (SecurityException)` or a `checkPermission` call — so a *handled*
degradation read as an unhandled crash. Each call now sits in an explicit
`catch (_: SecurityException)` returning a documented default:

| site | default on denial |
|---|---|
| `MmsCarrierConfig.load` | null bundle → `MmsConfig` falls back to the AOSP MMS limits |
| `SimMmsProbe.carrierConfig` | null config → `SimMmsCheck` reports the SIM unknown |
| `SimCards.load` | empty SIM list |
| `SimCards.ownNumber` | null `SimCard.number` (READ_PHONE_NUMBERS is never requested) |
| `PhoneNumberUtils.resolveRegion` | the locale's country |

`ownNumber` is extracted from the inline `runCatching` so its "blank → null"
rule is readable; the rest are one-line catch changes.

**A pre-flight `checkSelfPermission` would have been the wrong fix.** The grant
can be revoked between the check and the call, so the catch is load-bearing.
A `checkSelfPermission` guard would also have meant skipping the read
entirely, losing the degradation to a locale default.

**Rejected: a shared `orDefaultOnDenied { }` helper.** Wrapping the reads in one
inline helper looked like the obvious cleanup, but lint does not see through the
lambda — all four errors came straight back (74 errors instead of 70). The
`SecurityException` catch has to be lexically in the calling method.

**Verification**

- `PermissionGuardTest` (3 tests) — source-level, because a JVM test has no
  package manager to revoke against. Asserts each gated call is followed within
  15 lines by a `catch (_: SecurityException)`, and that no `runCatching`
  creeps back in. **Confirmed 3/3 fail against the original code.**
- `scripts/test-permission-denied-degrades.sh` — the runtime half: revokes
  READ_PHONE_STATE and READ_PHONE_NUMBERS with `pm revoke`, relaunches,
  navigates Settings → Advanced → MMS support (the one screen that exercises
  both changed call sites via `SimMmsProbe.run`), and asserts no fatal. With the
  permissions denied the screen renders "No active SIM found", which is the
  degradation actually being observed rather than assumed. Re-grants on exit.
  **This script also passes against the original code** — correctly so, since the
  original was runtime-safe. It is a characterization test that locks the
  guarantee in, not a fail-before/pass-after regression; `PermissionGuardTest`
  is the one that discriminates.

Gotcha worth keeping: logcat splits a fatal across two lines
(`FATAL EXCEPTION: main` / `Process: <pkg>`), so the crash detector needs
`grep -A3` before matching the package name — filtering on `FATAL EXCEPTION`
alone matches nothing and the count is silently always 0. `grep -c` also exits 1
on a zero count, so a `|| echo 0` guard appends a second line and every
`[ -gt 0 ]` downstream errors out instead of failing. Both were caught by
running the detector against synthetic log fixtures.

`:app:lintDebug` errors 74 → 70; the remaining 70 are pre-existing and unrelated.

## Per-direction swipe actions + settings redesign (2026-09-27)

Two pieces of work that share the settings-row component.

### Swipe actions are configured per direction

There was a single "Swipe actions" on/off switch plus a "Reverse swipe actions"
switch, which can only express three states: both-off, archive-left, or
delete-left. Google Messages lets you pick an action per side, so left and right
now hold independent `SwipeAction` values.

`data/SwipeAction.kt` is the new enum (`OFF`, `ARCHIVE`, `DELETE`,
`MARK_READ_UNREAD`, `PIN`, `BLOCK`). `storageValue` is asserted by
`SwipeActionTest` because these are persisted ints — renumbering would silently
repoint an existing user's configuration at a different action.

**Migration.** `swipe_left_action` / `swipe_right_action` default to *absent*,
not to a value. On first read, if they are absent, the pair is derived from the
old `swipe_actions_enabled` + `reverse_swipe_enabled` booleans and written, so it
happens exactly once:

| old state | left | right |
|---|---|---|
| `enabled=false` | OFF | OFF |
| `enabled=true`, `reverse=false` | ARCHIVE | DELETE |
| `enabled=true`, `reverse=true` | DELETE | ARCHIVE |

`reverse_swipe_enabled` stays readable so a downgrade does not crash, but nothing
writes it any more. `swipe_actions_enabled` lost its property entirely — with
OFF available per direction there is no separate master switch to get out of
sync, and `swipeEnabled` is now derived as `left != OFF || right != OFF`.

A direction set to OFF is disabled with
`enableDismissFromStartToEnd` / `enableDismissFromEndToStart`, not just made
inert, so the row cannot be swiped that way at all. The 0.65 threshold and its
`confirmValueChange` guard are untouched.

**Every action is undoable** through a shared `withUndo` snackbar helper —
archive, delete, mark read/unread, pin and block all offer Undo. This needed two
new repository primitives (`setReadSuspend`, and `unpin`/`setPinned` on the
view model) because the existing ones could only move state one way.

### The picker is a settings row with a live preview

Modelled on quik (`quik-sms/quik`, the QKSMS successor — *not* Fossify, which
has no swipe settings at all). Its two rows carry the current action as a
subtitle, a trailing all-caps "CHANGE", and a **mock conversation row** showing
the real swipe colour and icon.

`SwipeActionPreview` reuses the gesture's own `background()`, `iconTint()` and
`icon()` helpers, so the preview cannot drift from the behaviour it advertises,
and it positions the icon with the same `SWIPE_ICON_INSET` token the real
`backgroundContent` uses. The disabled option is labelled "None" to match quik,
and the row's summary uses the neutral "Mark read/unread" rather than the
direction-dependent wording the swipe background needs for TalkBack — hence the
split into `labelRes()` and `a11yLabelRes()`.

`SettingsRow` grew two optional slots, `trailing` and `preview`. The clickable
moved from the inner `Row` to a wrapping `Column` so the preview is part of the
tap target, as it is in quik.

### Two bugs the preview itself exposed

Both were invisible in code review and only showed up in a pixel measurement of
a screenshot:

1. **The colour block was not flush with the row edge.** The preview `Row` packed
   its children at the start, so a trailing block ended ~48dp short of the edge
   and left a visible gap. Fixed by giving the mock row `weight(1f)`.
2. **The icon was centred in the block** rather than inset from the row's edge,
   which is where the real gesture puts it. Now 24dp from the outer edge.

Measured after the fix at 420dpi (1dp = 2.625px), both previews: block exactly
252px = 96.0dp, flush against the correct edge, glyph inset 29.0dp / 30.1dp from
the outer edge, vertical centre offset 0px. The ~5dp over the nominal 24dp is
the vector glyph's own padding inside its 24dp box, and it matches on both
sides.

`SwipeDirection.resolveAction()` and `revealsTrailingEdge` are pure and
unit-tested so the composable cannot re-introduce either.

### Two test bugs found on the way

- `test-swipe-threshold.sh` searched for `555-123-0731`, but the row renders the
  number grouped as `(555) 123-0731`, so it never found its row and reported
  "could not prepare test row". It now matches the subscriber part only.
- The picker dialog's rows were only clickable on the radio itself; tapping the
  label did nothing. Now `Modifier.selectable` on the row, matching the M3
  single-choice pattern.

### Tests

- `SwipeActionTest` — storage-value stability, round-trip, unknown-value
  fallback, and the three legacy migration cases.
- `SwipeDirectionTest` — per-direction resolution, OFF not leaking across
  directions, the revealed edge, and the preview token geometry (icon fits the
  block; the mock fits a 360dp screen).
- `test-swipe-actions.sh` — all six actions per direction through the real UI
  and the persisted value, both directions differing at once, "None" surviving a
  full leftward swipe, delete-plus-undo round trip, and the legacy migration
  (including that the new keys get written).
- `test-swipe-threshold.sh` — unchanged behaviour, still green.

## MMS carrier-config parity with GrapheneOS Messages — core hardening (2026-09-27)

The send/download path read **nothing** from `CarrierConfigManager`; every MMS
limit was hardcoded. On a carrier that caps image size or message size, the app
composed an oversized PDU, handed it to the network, and the user got a bare
"Not sent" with no way to tell the attachment was too big. Delivery and read
reports were always `VALUE_NO` regardless of the carrier.

Three new pure-logic seams carry the logic, all unit-tested:

- `data/MmsConfig.kt` — per-SIM values plus a `CarrierValues` interface so
  `from()` is testable with a fake. The `KEY_*` names mirror the public
  `CarrierConfigManager.KEY_MMS_*` constants; I pulled the literal strings out
  of `android.jar` with `javap -constants` rather than trusting memory, which is
  what caught that the keys are `maxMessageSize` / `enabledNotifyWapMMSC` and not
  the longer `MMS_*` spellings. `MmsConfigTest` asserts those strings directly,
  since a rename upstream would otherwise silently revert every limit.

  Only the six values the send path enforces are modelled. `recipientLimit` and
  the SMS-to-MMS thresholds are applied by the platform from the overrides
  bundle, so they were dropped rather than kept as a second source of truth that
  can disagree with it.
- `data/MmsImageSizing.kt` — `fitWithin` (cap + aspect ratio) and `sampleSize`
  (power-of-two subsampling that stays at or above target).
- `data/MmsRetry.kt` — GrapheneOS's AUTO_RETRY / MANUAL_RETRY / NO_RETRY split
  with exponential backoff, replacing a flat 5-minute cooldown that treated a
  missing data network the same as a carrier 404.

`sms/MmsCarrierConfig.kt` is the thin Android adapter and caches per
subscription, invalidated on resume so a SIM swap is picked up.

### Three things that only showed up on the device

- **`CarrierConfig` is not in `android.jar` at all** (hidden system API), so the
  constants have to come from `CarrierConfigManager` and the key strings are
  literal. `getConfigByComponentForSubId` is the non-deprecated replacement for
  `getConfigForSubId` and it returns an **empty bundle for this app**, which
  would silently discard every limit — verified on API 36. `getConfigForSubId` is
  used with a `@Suppress("DEPRECATION")` and a comment saying why.
- **Subsampling alone cannot hit the cap.** 900x600 at `inSampleSize=8` decodes
  to 113x75, not 100x67, because subsampling only lands on powers of two. The
  first version logged `900x600 -> 112x75` against a 100x100 cap; the explicit
  `createScaledBitmap` to `target` is what actually enforces it. The
  `test-mms-carrier-config.sh` downscale assertion is what caught this.
- **`enabledMMS` defaults to false on the AOSP emulator**, so an
  `if (!config.enabled) reject` guard made every MMS send fail and broke
  `test-mms-send.sh`. The guard was dropped: the platform already refuses MMS for
  a carrier that disables it, and duplicating the check only risks disagreeing
  with the platform.

### Also fixed while in here

- The composer read the whole attachment with `readBytes()` — an OOM risk on a
  large photo. Now streamed with a hard cap; oversize raises the same
  `TOO_LARGE` outcome as the composed-PDU check.
- `MmsSupport.shouldRetryDownload` / `DOWNLOAD_RETRY_COOLDOWN_MS` removed as dead
  code, with the covering test moved to `MmsRetryTest`.
- `MmsDownloadReceiver` never read the result code the platform delivers, so
  every failure was silently identical. It now classifies.

### Tests

- `MmsConfigTest` (7), `MmsRetryTest` (9), `MmsImageSizingTest` (8) — 289 unit
  tests green, no failures.
- `scripts/test-mms-carrier-config.sh` (8) — drives **real** carrier config via
  `cmd phone cc set-value` and asserts downscale, the size cap, and the report
  headers. Verified it fails on the pre-fix build: 3 failures (no downscale,
  `d_rpt`/`rr` both 0x81).
- `scripts/test-mms-retry.sh` (7) — asserts the request is made once, the result
  is classified, and the row is released from backoff on a non-transient
  outcome. Verified failing on the pre-fix downloader: 3 failures.
- Unaffected: `test-mms-send` (8), `test-mms-download` (5), `test-mms-import` (5).
- `test-chat-render.sh` and `test-multipart-sms.sh` fail, but they fail
  identically on a stashed baseline — pre-existing, not from this work.

### Traps worth remembering

- **`cmd phone cc set-value` rejects a bare `false`** ("Unable to parse null /
  false as a BOOLEAN") and `null` is not accepted for a boolean either, so a
  boolean override **cannot be reset to false** once set true. The only way back
  is `cmd phone cc clear-values -s SLOT`, which drops *every* override on the
  slot. Both scripts therefore save each key up front and re-read after every
  write, because a rejected write leaves the previous value silently in place and
  the test would otherwise pass against stale config.
- **`get-value` output is column-aligned and padded**, so the value is the last
  whitespace-separated field, and `get-value` **lags the write** — a single
  read-back races and reports a false failure.
- **The provider persists the `image/*` part row without its data blob** (both
  `_data` and `text` are null), so SQLite cannot be used to check the encoded
  dimensions. The assertion has to come from what the composer actually wrote,
  which is why `MmsComposer` logs the source -> encoded dimension transition.


## #347 dynamic-colour feedback round (2026-10-28)

Follow-ups from issue #347 after the first dynamic theme shipped in 1.0.31-rc1.

### What changed

- The Start chat pill is now the accent pair (primary/onPrimary) in every theme —
  seeded and wallpaper — matching Google Messages; the previous
  secondary-container surface read as a grey mismatch under Material You.
- The send button now follows GM behavior: it shrinks and fades to nothing while
  the composer is empty (keeping its layout footprint so the field does not
  jump), and comes back with text or attachments. It stays unclickable while
  empty.
- Selected-message bubbles use the scheme's own primary/onPrimary pair instead
  of two hard-coded blues that never followed the wallpaper.
- Under Dynamic, avatars now take the contact's own palette hue harmonized
  ~25% toward the wallpaper accent, so contacts stay distinguishable while all
  belonging to the wallpaper's palette (the old build painted every avatar the
  same primaryContainer). Glyph ink is picked per contrast (>= 3:1).
- Legacy conversations screen shares the same pill pair via the theme
  extensions; Diagnostics' avatar-rule line reads "Avatar fill: harmonized
  per-contact colour under Dynamic, palette otherwise".

### Tests

- Unit: StartChatPillColorTest (accent pair), DynamicAvatarHarmonizeTest (new:
  distinctness, tone/hue stability, greyscale guard, readability), updated
  AmoledThemeTest, AppearanceOptionsTest, ConversationListWiringTest,
  AvatarThemeResolutionTest anchors. testDebugUnitTest green (1034).
- `scripts/test-347-dynamic-colors.sh` (15): dynamic resolves a non-seeded
  palette in both night modes, both Start chat pairs readable, seeded pairs
  exact, avatar rule text, send button absent empty / back after typing.
  Verified failing on the pre-fix send-button build (revert to always-on
  circle produced 3 failures).
- Freshen-ups: the settings gear coordinate was stale on the 2340px AVD
  (tap 970,143) across test-amoled-theme/test-dynamic-theme/test-motion-system/
  test-start-chat-colours — several were failing to navigate at all.
- `test-start-chat-colours.sh` and `test-avatar-theme-dynamic.sh` re-pinned to
  the accent pair / harmonized rule. 4/5 passing again.
- `test-motion-system.sh` fails 3 (undo, emoji panel, Advanced settings walk) —
  reproduced identically on a stashed baseline; pre-existing on
  fix/354-fullchat-bubble, not from this work.
- The emulator died mid-run once (swiftshader); restart recipe from AGENTS.md
  and carry on. Branch note: another session moved the app repo to
  fix/354-fullchat-bubble mid-run; this work rebases to
  fix/347-dynamic-followups on top of it. That session's uncommitted
  test-chat-pinch-zoom.sh wait_for_chat rework rode along in the submodule
  commit (it could not be committed selectively without unusable -p surgery);
  its content is #354, not #347.

## #405 forward-list contact refresh (2026-11-14)

The reporter's last remaining item on 1.0.32 was a "Dijikala 405" row stuck in
the Forward picker: not in their contacts, SIM or Google account, and impossible
to delete. It is not a phantom — the row is contact-backed, and it survives
because the picker's contact list was the snapshot taken when `AppViewModel`
was built.

### What changed

- `AppViewModel` re-reads Contacts when the provider reports a change
  (`Contacts` + `Data` URIs, 500 ms debounce), and drops the observer in
  `onCleared`. Chat is a route inside `MainActivity`, so that ViewModel outlives
  every screen: a contact deleted mid-session stayed offered as a forward
  target, and one added never appeared, until the process died.
- The launch-time inline query loop moved to `readContacts`, with the
  personal/work-profile merge in `ui/ContactRoster.merge` so it is testable.
  `contacts` is only re-published when the roster actually differs, so the
  screens collecting it do not recompose for provider churn.

### Tests

- Unit: ContactRosterTest (4), ContactsReloadWiringTest (3). testDebugUnitTest
  green (1400).
- `scripts/test-405-contact-list-refresh.sh` (4): inserts a contact with the app
  running and expects it in New chat without a restart, then deletes it and
  polls it out. Fails on the pre-fix build ("added contact never reached the
  picker"), passes after: verified on the iQOO Neo7 (ANDROID_SERIAL set, ADB
  override) as well as by code path on the emulators.

### Traps worth remembering

- The picker can only be as fresh as the Contacts provider. A deleted raw
  contact stays aggregated for a few seconds — once 20 s+ on the iQOO — so the
  "gone" assertion polls instead of asserting once. That lag is also why some
  phones make a deleted contact look undeletable for far longer.
- `uiautomator` on a locked phone returns the keyguard, which reads as "the app
  never started". Wake + `wm dismiss-keyguard` first, as test-rtl-direction.sh
  already does.

## #482 follow-up: rules grouped by tab, one sheet to add one (2026-11-16)

The rules page was a flat list of rows with a "Keyword · Spam" subtitle: one
pile that had to be read line by line, and the add form hid it behind a dialog.

- **A section per tab.** Personal, Transactions, OTP and Spam each get a card
  with its own coloured heading and the rules that file into it; a tab nobody
  has a rule for says so instead of vanishing. Grouping lives once in
  `InboxCategoryRules.group()` — `RuleGroupingTest` covers tab order, empty tabs
  and keeping the user's own rule order. Design mock (Photocraft):
  `docs/design/482-rules-version-b.png`.
- **"+" in the top-right corner** opens a Material bottom sheet: Keyword/Sender
  as a segmented control at the top, the word field under it (focused at once,
  so the keyboard comes up and the sheet sits above it), then the four tabs as
  the same radio option rows the settings pages use, then Add.
- The tab colour is decided once, in `categoryAccent()`, because the section
  heading and the picker must not disagree about what Spam looks like.
- `scripts/test-482-rule-sections.sh` — 17 checks in 20 s on the phone: the four
  headings, a rule's match kind, every control in the sheet, and the order
  (match kind above the field, tabs below it).

The page is now built out of the app's own settings parts — `SettingsGroup` and
`SettingsRow`, the same cards every other settings page draws, so the tab
heading and its rules are cards separated by the usual gap instead of one
custom surface with hairlines and coloured dots. Tabs keep their order and a
tab with no rules says so in its subtitle.

## #485 search filter operators (2026-11-18)

The home search now understands four combinable operators: `from:`, which
narrows to who the chat is with (a quoted value spans spaces), `has:attachment`,
and `before:`/`after:` which read message time. Everything the operators did not
consume stays plain text, so an unrecognised query behaves exactly as before —
`from: Dad` (space after the colon) is still a text search.

### What changed
- `SearchFilters.parse()` — the pure tokenizer (object, no state): operator
  spans, quoted values, and digits in any script (Persian/Arabic) folded to
  ASCII before the `y/m/d` match. A date stays a `CalendarDayInput` until
  `rememberSearchQueryFilters` converts it through `IcuCalendarMonths.utcMillisOf`,
  so a typed date means the day the resolved calendar shows everywhere else —
  the same seam the schedule grid reads. `before:` closes at the end of that
  day, `after:` starts at its beginning.
- `ConversationList.senderMatches` — the `from:` rule, reusing
  `AddressIdentity.matchesNumber` so `from:+1555…` finds a thread stored as a
  bare national number too.
- `ConversationList.filter(..., snippetIsAMatch = false)` — when a message-level
  filter is active, the snippet (just the newest message's body) must not
  surface a thread on its own; only a scan hit that satisfied the filter may.
  Without this, `has:attachment` showed every chat whose newest message
  contained the word.
- Repository `conversationIdsMatchingMessage` / `starredMessages` take the
  filters as SQL clauses (`media_uri != ''`, timestamp bounds); the LIKE stays a
  prefilter, `MessageSearch.matchesVisible` still owns visibility.
- Chips under the search field, one per operator, tapping one removes exactly
  that operator (`Parsed.without`) and keeps everything else; a plain query
  draws nothing. Four new strings × 13 locales.

### Tests
- `SearchFiltersTest` 13, `ConversationListTest` +5 (senderMatches, snippet
  rule), `StarredMessagesTest` anchor widened to the clause-list query.
- `scripts/test-search-filters.sh` — 18 checks: seeded three conversations, one
  message timestamped 2010-06-15 (that is what makes before/after distinguishable
  from text search at all), one with `media_uri` set. Red on the Develop
  baseline (5 failures: every message-level operator), green on the build 18/0.
- Row visibility is asserted through the row title, never a bare substring —
  the search field itself holds the query, which shares the address strings,
  so a naive grep reads a filtered-out row as visible (uiautomator dumps only
  the visible window, and node order puts `text=""` before `content-desc`, so
  the matcher must test both attributes).

### Traps worth remembering
- **The headless AVD sleeps between searches.** A tap meant for the app's
  Search icon then lands on the lock screen or the launcher's app-list search,
  and every later `input text` goes into that box — the failure looks like the
  feature ignoring operators. `svc power stayon true` at setup plus wake +
  `wm dismiss-keyguard` in every launch.
- **The home list flow can emit after the dump** — a "missing" row needs a
  retrying presence check, and an absence check needs three independent dumps,
  or a slow emission reads as a correct filter.
- `pm clear`-free seeding through `run-as` sqlite3 works, but a NEWER database
  on the AVD (v35, from a newer install) crashes the app at startup with
  "Can't downgrade database from version 35 to 33" — `pm clear` first.
## #522: delivery reports reachable again, and the label follows the switch (2026-11-25)

The redesigned Settings screen never grew the **Delivery reports** row that the
legacy screen has, so from 1.0.31 (when the new UI became the default) the
switch was unreachable. With it off the send path passes no delivery
`PendingIntent` (`SmsSender.send`), so the row can only ever be "sent" and the
bubble's status word — gated on the same switch — falls back to "SMS". The
reporter's own screenshots show exactly that: a delivered-capable setup whose
bubble reads `18:31 • SMS • SIM 1`.

Reproduced on the installed 1.0.33 build with one stored row
(`status='delivered'`, `delivered_at` set) and only the preference changed:
`true` → `… • Delivered`, `false` → `… • SMS`. The send, receive and store paths
are byte-identical between v1.0.31 and v1.0.33 (`git diff` on `SmsSupport.kt`,
`SmsStatusReceiver.kt`, `markMessageStatusSuspend`, the `messages()` query), so
no code change in 1.0.32/1.0.33 lost the status — the missing switch is the
whole story.

- The row is back in `ui/SettingsScreen.kt`, right below "Mark all as read",
  reusing the existing title/subtitle strings (no new translations).
- The chat read the switch with a keyless `remember { }`, so a chat already
  composed never saw a change. It now reads through `vm.settings.revision`.
- The status word moved out of the two inline copies in `ChatScreen` into
  `MessageDetails.meta()`, with the truth table pinned by `MessageDetailsTest`
  and the wiring (row present, live read, one owner) by
  `DeliveryReportsWiringTest`.
- `scripts/test-522-delivery-reports.sh` — 6 checks: the row exists, the row
  stores the setting both ways, a delivered row reads "Delivered" with the
  switch on, and the same row reads "SMS" with it off. Verified the honest way:
  with only `SettingsScreen.kt` and `ChatScreen.kt` reverted and the APK
  reinstalled it reports **3 passed, 3 failed**; restored, **6 passed, 0
  failed**.

Left alone on purpose: the meta line still appears only on the newest message
of a thread (`showTime = isLastMessage || isRevealed`). The reporter asked for
time + status + SIM under *every* message; that is a chat redesign, not this
fix, and it needs a decision before it ships.

## #524: a private text from a group member notified on the group (2026-11-25)

Reporter on Android 16 (Motorola razr+ 2024): one contact's private texts popped
a **group's** notification, it survived deleting that group's messages, every
other contact was fine, and the chat list itself was correct. The screenshots
settled it — the group is titled after him, so it was started from his 1:1 and
carries his number.

`conversations.address` is not unique since #448: a group started from a chat
takes the primary contact's address, and `conversationIdForAddressBlocking`
settles that tie in favour of the single-recipient thread. The notifier did not
use it. `Repository.conversationIdForAddress` ran its own
`SELECT id … WHERE address=?` with no `ORDER BY`, so the older row — the group —
won, and `show()` posted that record: group channel, group history, group id.
Filing was always right, which is why the app looked fine and only the shade
lied.

- `SmsReceiver` now posts on the id `receiveMessage` returned, exactly like the
  MMS import path already did — no second lookup to disagree with.
- `Repository.conversationIdForAddress` delegates to the blocking (tie-breaking)
  lookup, so mark-read, delete, send-failed and open-by-address agree too.
- Pinned by `NotificationConversationLookupTest` (receiver passes the id, one
  lookup rule, tie goes to the one-recipient chat) and
  `scripts/test-notification-shared-address.sh` — 7 checks: seeds a group from
  the contact first so it is the older row, texts the contact, asserts the
  message lands in the private chat, the record exists under that id and carries
  the body, and no record exists under the group's id. Verified honestly: with
  both source changes reverted and the APK reinstalled it reports **4 passed, 3
  failed**; restored, **7 passed, 0 failed**.

Seeding note that cost time: a seeded 1:1 must also get its
`conversation_recipients` row. Without it the app's own tie-break sees a
member-less row and files the message into the group, so the script "proves"
the wrong thing.

Two pre-existing failures on `emulator-5556`, unrelated to this change and left
alone: `test-grouped-notifications.sh` still asserts `number=1` (stale since
#345 made the number the unread *message* count), and
`test-notification-posts.sh` reads `cmd notification list`, which does not exist
before API 33.

## #604 follow-ups: the badge described the shade, not the database (2026-12-05)

Two parts of the #604 report were still open after the restore fix.

**The badge.** The launcher icon sums the `number` on the app's live
notifications, so unread messages with no card counted for nothing: a restore
brings back threads that never had a card on this phone, and a force-stop (or
any cleaner that does one) makes Android cancel the app's notifications with
nothing re-posting them until the next reboot or update.

- `BadgePolicy.shouldRepost` owns the decision (unread > 0, not cleared by the
  user, and — on the app-start pass — not already live).
- `NotificationHelper.repostUnread(context, onlyMissing)` posts through
  `show(…, conversationId = row.conversationId)`, so a group re-posts on its own
  conversation instead of the sender's private thread.
- `MessagesApplication` runs the app-start pass (waiting for a first run's
  provider sync), and `MainActivity.syncBadgeAfterImport` rebuilds the badge
  after every successful import — cancelling the old cards first when the mode
  replaced the database, whose ids no longer mean the same chats.
- Pinned by `BadgePolicy.shouldRepost` unit tests,
  `BadgeAndBackupWiringTest`, and `scripts/test-badge-sync.sh`. Verified
  honestly: with the app-start call removed and the APK reinstalled it reports
  **7 passed, 1 failed** (the cold start leaves the shade empty); restored,
  **8 passed, 0 failed**.

**Backups across versions.** The schema only moves forward. An older backup
already upgraded in place, but a *newer* one was swapped in, and
SQLiteOpenHelper refuses to open it — the live database became unreadable and
the next launch parked it, which is the shape of "my backup was rejected"
(a 1.0.34 backup into 1.0.33 is exactly this, and a shipped 1.0.33 cannot be
taught to read it).

- `BackupSchema` reads the file's `user_version` before anything is touched and
  routes a newer file through the row-wise merge, which only reads the columns
  this build knows; "Restore (replace all)" clears the history inside that same
  transaction, so a failed import rolls back instead of leaving nothing.
- Pinned by `BackupSchemaTest`, `BadgeAndBackupWiringTest`, and
  `scripts/test-backup-version-compat.sh`: it crafts a real v33 file (v35 minus
  the v34 column and the v35 table) and a v36 file with a marker thread. Verified
  honestly: with the newer-file branch removed and the APK reinstalled it
  reports **16 passed, 3 failed** (the live database became v36, the restart
  lost the history, the app crashed); restored, **19 passed, 0 failed**.

`scripts/test-restore-state.sh` gained a fifth step: after the merge, the
restored thread posts its unread count as the badge number (13 passed).

## #604 follow-ups: the badge vanished on its own, and two content-URI alerts (2026-12-12)

The reporter confirmed on 1.0.36 (Samsung Android 13 and 17, and about eight
customers) that the icon badge still vanished unattended — after about two
hours idle, without opening the app or clearing the shade — while the inbox
counts stayed right. His Settings screenshots show Badge Allowed and every
category channel on, so it was never a permission.

**The badge.** The #535 sound migration deleted and recreated any channel
still seeded with the shared system-sound alias, on every post
(`ensureChannels` runs inside `show`) and every start. Two platform facts
make that a pure loss: deleting a channel cancels its live notifications,
and recreating it un-deletes it *with the same settings, sound included* —
so the migration never changed any channel's sound on any Android version.
On Samsung, where the "actual" default sound is the settings URI itself, it
ran forever; everywhere else it ran once per alias channel and wiped the
shade each time. Either way the badge was left showing only the newest
arrival, and a background process start (widget update, deferred hours by
Doze) could clear it with nobody touching the phone.

- The migration is gone at both sites (category and per-conversation
  channels). New channels are still seeded with the concrete sound at
  creation (#535's seeding half is untouched); an existing alias channel is
  left as it is, playing the default tone.
- `MessagesApplication` now reconciles channels *before* the cold-start
  repost, so any channel deletion at startup happens before the cards are
  rebuilt.
- Pinned by `NotificationChannelWiringTest` (no migration) and
  `BadgeAndBackupWiringTest` (startup order). `scripts/test-badge-channel-alias.sh`
  simulates the Samsung condition (`notification_sound` = the settings URI,
  fresh install): verified honestly, it reports **5 passed, 3 failed** on
  the pre-fix build (the second sender's arrival clears the first card; a
  cold start leaves the shade empty; the next arrival leaves only itself)
  and **8 passed, 0 failed** restored. `test-badge-sync.sh` run immediately
  after it — alias-seeded channels, default sound restored — previously
  reported 6/2 and now reports **8 passed, 0 failed**;
  `test-notification-badge.sh` 11/11. The category-sound assertion in
  `test-notification-channels.sh` now only requires the channels to exist:
  an alias channel cannot be migrated in place, and the concrete-sound
  assertion remains on the freshly created per-chat channel.
- Full JUnit suite: 1965 tests, 2 failures, both pre-existing on Develop
  (`BlockedFolderLabelTest`: values-de still says "Spam und blockiert").

**Code scanning #522/#523** ("Uncontrolled data used in content
resolution"). The photo-picker result (`ConversationsScreen`) and the
debug-only owner-avatar probe (`MainActivity`) both opened a URI supplied
from outside the app. Both now validate inline where the URI is opened:
content scheme only (the probe also allows a file URI inside the app's own
files directory, where `test-owner-avatar.sh` stages its probe file), with
the path canonicalized and anything under `/data` refused. Pinned by
`OwnerAvatarUriValidationTest`; `test-owner-avatar.sh` passes 11/11 (the
probe's staged file is stored), and a file URI under `/data/local/tmp` is
now rejected (`saved=failed`, no avatar written).

## Start-chat flow: its own page colour and a second accent (2026-12-05)

The New conversation and New group screens painted `surfaceContainer`, a step
lighter than the conversation list's `background`, so opening them from the list
landed on a grey slab that did not match the app. The Create group pill was a
fixed Google Messages cyan and Next was `primary`, so the flow had two accents
of its own.

- `startChatPage` = `background`, used by New conversation, New group and Name
  this group (Scaffold and top bar), so the flow opens on the list's page in
  every mode: light #F8F9FC, dark #131314, AMOLED #000000, dynamic = the
  wallpaper's page.
- `startChatListRow` dark branch `surface` → `surfaceContainer` (#1E1F20; AMOLED
  #111111), because the rows would otherwise vanish into the darker page. Light
  keeps the white card; New conversation's 2dp separators paint the page role.
- Create group and Next now use `startChatContainer`/`startChatContent`, the
  Start chat FAB's pair; the fixed `startChatAction`/`onStartChatAction` cyan
  pair is gone. Name this group's Done stays `primary`.
- Diagnostics gained `Resolved start-chat page: #RRGGBB`, resolved through the
  same role the screens paint with; the existing `Resolved Start chat colours`
  now documents the pair the FAB, Create group and Next share.
- Tests: `StartChatColorRolesTest` (page role, shared action pair, contrast),
  `StartChatSurfaceColorTest` (new dark/AMOLED row values),
  `ResolvedStartChatPageTest`, and `scripts/test-start-chat-background.sh` —
  light/dark/AMOLED/dynamic assert the flow's page equals the list's.

Verified honestly: with `startChatPage` pointed back at `surfaceContainer` and
the APK reinstalled, `test-start-chat-background.sh` reports **3 passed,
4 failed** (one per mode); restored, **7 passed, 0 failed**.
`test-start-chat-colours.sh` (3/3) and `test-dynamic-theme.sh` (5/5) stay green.
The buttons' fill is pinned by the source assertions; a UI dump cannot read a
pixel, so the on-device checks cover the resolved pair and its contrast.

## Avatar initials sat on the circle's bottom edge (2026-12-05)

Reported with a screenshot of a two-member group's chat header: the "P" and "A"
sat on the bottom edge of their dots. Measured from the image: the pair itself
was centred against the title (both centres y=43), but each glyph sat ~6dp below
its dot's centre.

`PersonAvatar` styled the initial as `titleLarge.copy(fontSize = …)`, which kept
the style's **28sp line height**. On the two-initial dot (0.62 × 36dp = 22.3dp)
the ~10sp glyph was laid at the bottom of that line box, so the letter rested on
the circle's edge. The same line sized the glyph with `.sp` from the dp value, so
a larger accessibility font scale grew the letter out of its circle.

- `avatarInitialTextSize` computes the glyph from the circle's pixels through the
  density, so it is font-scale independent.
- The initial's `lineHeight` is `TextUnit.Unspecified`, so the line box hugs the
  glyph and the parent Box's centring actually centres the letter.
- `PersonAvatar` logs the measured layout (`AvatarGlyph key=… circle= box= cap=`,
  all dp) through the same layout result it draws with; the letter's position
  cannot be read from a UI dump, so the script asserts this line.
- Tests: `AvatarInitialTest` (font-scale independence, the fractional size, the
  cleared line height, the probe) and `scripts/test-avatar-initials.sh` — seeds a
  two-member group, opens its chat, requires both dots to report a text box that
  fits and ink within 12% of the dot's centre.

Verified honestly: with the old style restored and the APK reinstalled,
`test-avatar-initials.sh` reports **7 passed, 4 failed** (ink at 19.94dp on a
14.88dp centre, and 19.41dp on 11.16dp); restored, **11 passed, 0 failed**
(14.85 vs 14.88, 10.87 vs 11.16).
## Contact-name lock ANR fix (#640) (2026-12-14)

Reporter's ANR traces (6 input/broadcast ANRs in ~26 h, plus 8 "excessive
binder traffic while cached" kills) all show the main thread blocked entering
`ContactNameCache.getOrResolve`, whose `@Synchronized` method ran the Contacts
provider lookup inside the monitor. The background `refreshContactNames`
batch (started on every resume past the 5-minute gate, exactly when the cache
TTL has also expired) held that lock across hundreds of sequential provider
queries; the chat screen's sender-name resolution and one `SMS_DELIVER`
broadcast queued behind it past their timeouts.

- `ContactNameCache`: resolve outside the lock (map read/put under a short
  synchronized section), generation counter so a resolve started before
  `invalidate()` cannot resurrect its entry.
- `ContactLookup.index()`: same treatment - the whole phone-table build now
  runs outside `indexLock`, generation-guarded swap.
- `Repository.refreshContactNames`: single-flight with a pending re-run (a
  rename landing mid-batch is not lost), aborts when the app is no longer in
  the foreground (the cached-binder kills), and the enterprise directory list
  is cached instead of queried on every cache miss.
- Tests: `ContactNameCacheTest` gains two concurrency tests (both timed out
  at 5 s pre-fix, pass in 0.002 s post-fix); `ContactPhotoResolveTest` anchor
  updated for the new guarded assignment in `index()`.
  `scripts/test-contact-lock-anr.sh` SIGSTOPs the Contacts provider, opens a
  seeded group chat and asserts on the main thread's debuggerd stack:
  broken code 6 passed / 1 failed (`art::Monitor::MonitorEnter` under
  `ContactNameCache.getOrResolve`), fixed 7 passed / 0 failed (main in its
  own binder query). `scripts/test-contact-name-refresh.sh` still passes 3/3.
- Full unit suite: 1980 tests, 2 pre-existing `BlockedFolderLabelTest`
  failures (values-de title expectation) unrelated to this change.
## #666 EUC-KR MMS/LMS text read as ISO-8859-1 (2026-12-15)

Reporter (ko_KR, SKT): Korean MMS/LMS arrives garbled — EUC-KR bytes read one
byte per char through Latin-1. The #652 repair covers UTF-8-bytes-as-Latin-1
only, and EUC-KR bytes fail strict UTF-8, so they were returned untouched.

- `MmsSupport.decodeText`: add WAP charset 38 -> EUC-KR and 18 -> EUC-JP
  (AOSP `CharacterSets` values). Unknown charsets threw, which skipped the
  whole MMS on the provider `_data` path. Follow-up audit completed the
  well-known table (ISO-8859-2..9, ISO-2022-KR/JP/JP-2, GBK, GB18030,
  GB2312, Big5-HKSCS) — declared charsets decode by definition, so no
  false-positive risk; HZ-GB-2312 and ISO-2022-CN(-EXT) stay unsupported
  (obsolete in MMS, and ISO-2022-CN bytes could not be verified). The
  heuristic `Mojibake` repair grew the same way, locale-gated because the
  CJK encodings decode validly into each other: ko -> EUC-KR (#666),
  ja -> Shift_JIS/EUC-JP, zh -> GB2312/GBK (Hans) or Big5 first (Hant,
  detected by script or TW/HK/MO country, since legacy locales report an
  empty script). Proof stays two syllables of the expected script. A
  third one-shot flag (`cjkRepairDone`) re-runs the stored-row pass.
  Japanese/Chinese device scripts are not possible on the en-US test
  emulator (the repair keys off device language), so those paths are
  unit-tested with `Locale.setDefault` instead.
- `Mojibake.repair`: when strict UTF-8 fails, retry strict EUC-KR and accept
  only with at least two Hangul syllables — a Western accented letter pairs
  into at most one plausible syllable, so clean Western text stays untouched.
  Idempotent (repaired Hangul is above U+00FF and short-circuits).
- `SettingsStore.eucKrRepairDone`: second one-shot flag beside
  `mojibakeRepairDone`; `repairInboundMojibakeBlocking` runs until both are
  set, so installs that already ran the #652 pass still heal stored rows.
  MMS rows also self-heal through the provider re-scan body refresh.
- Tests: `MojibakeTest.readsKoreanAgain` /
  `leavesASingleSyllableReadingAlone`, `MmsSupportTest.decodesKoreanAndJapaneseTextParts`
  / `readsAMangledKoreanCaptionAgain` — all three Korean tests fail pre-fix.
  `scripts/test-mms-euckr.sh` seeds a mangled EUC-KR provider text part
  (chset 38) plus a Western guard row: broken build 2 passed / 4 failed,
  fixed build 6 passed / 0 failed on emulator-5556. `test-mms-import.sh`
  still passes 5/0. Full unit suite: 1994 tests, only the pre-existing
  `BlockedFolderLabelTest` pair fails.

## Group SMS delivery results collide on one PendingIntent (2026-12-26)

A group-text SMS fallback sends one stored row to each recipient under the same
message id. The persisted pending state was keyed by (messageId, destination),
but the PendingIntent identity used only messageId, part and delivered — extras
are ignored by `filterEquals`, so every recipient after the first got the first
recipient's PendingIntent. Its callback then recorded against the wrong key, and
a failure for a later recipient could be lost while the row showed sent.

- `MultipartAggregation.requestCode` and `partDataUri` now include the
  destination, so each recipient's sent/delivered PendingIntents are distinct.
  The URI percent-encodes the address with Java's `URLEncoder` (keeping the pure
  logic testable on the JVM).
- Tests: `GroupSmsPendingIntentTest` pins distinct identity across recipients
  and uniqueness across parts/kinds; `Lane8TelephonyTest` checks the sender
  passes the destination into both identity components.
  `scripts/test-group-sms-pending-intent.sh` runs those guarded tests.

## Startup prune left orphaned scheduled messages and notification rows (#729)

The provider prune removed messages whose backing provider rows were gone and
then removed emptied conversations, but `removeEmptiedConversations()` deleted
only the `conversations` row. `scheduled_messages` has no foreign key, so its
queued send survived; the cleanup now runs in the same transaction and removes
the conversation's `scheduled_messages` and `conversation_notifications` rows
before the conversation itself. It also prunes notification channels after the
transaction commits. Local-only chats (`sys_id=0`), non-empty threads and
deliberately empty groups are left alone.

- Tests: `OrphanedSyncRowsTest` pins the transactional ordering and predicates.
  `scripts/test-issue-729-orphan-cleanup.sh` seeds a doomed provider-backed chat
  plus a local-only guard. Reproduced on the Android 12 AOSP emulator
  (`emulator-5558`) with build 39 (`v1.0.36`, the reported build): **5 passed,
  3 failed** — both the scheduled message and `conversation_notifications` row
  survived (`foreign_key_check` also reported the orphans). On the current
  pre-fix code foreign keys are enabled, so the notification row already
  cascaded: **7 passed, 1 failed** (only the scheduled message survived). Fixed:
  **8 passed, 0 failed**. Targeted unit tests: 13/13.

## OTP detection missed five-digit Google codes and alphanumeric GST OTPs (#757)

`OtpDetector` treated Google's `G-12345` form as an ordinary five-digit number
because the keyword-after pattern was case-sensitive ("Google" did not match
`google`) and only the six-digit fallback caught the older `G-752913` test.
Alphanumeric fallback also required the code to start with a letter, so GSTN's
`341E9E` was skipped. The pattern is now case-insensitive, `G-` codes register
only their digits (so tap-to-copy copies `12345`), and mixed letter/digit
tokens of 4-8 characters are accepted with a strong keyword present.

- Tests: `OtpDetectorTest.googlePrefixedCodeCopiesDigitsOnly` and
  `gstAlphanumericOtpIsDetected`; both fail pre-fix and pass after.
  `scripts/test-issue-757-otp-detection.sh` runs and guards those cases.
