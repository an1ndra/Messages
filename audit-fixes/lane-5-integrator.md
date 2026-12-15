# Lane 5 (Performance) — integrator patch notes

Findings L5-01..L5-16. Lane 5 edited only its owned files; everything in a god
file (`Repository.kt`, `ChatScreen.kt`, `MainActivity.kt`,
`MessagesApplication.kt`, `Models.kt`, `SettingsStore.kt`) is an exact patch
for the integrator below. Line numbers are as of this writing — note a
parallel lane has since extracted `data/Db.kt` (505 lines) out of
`Repository.kt`, so the DB patches target `Db.kt`; before that extraction the
same patches apply at old `Repository.kt:71` (`class Db`).

## Done in Lane-5-owned files (no integrator action)

| Finding | File | Change |
|---|---|---|
| L5-14 Regex hoisting | `data/PhoneNumberUtils.kt` | `Regex("[^0-9+]")` was compiled on **every** call (3 sites). Replaced by allocation-free `cleanedDigitsPlus()` (returns input untouched when already clean). No regex is constructed per call any more. |
| L5-05 unbounded caches | `data/PhoneNumberUtils.kt` | 6 `ConcurrentHashMap`s → `BoundedCache` (e164/display 2048, national/region/significant/validity 1024). New `cacheEntryCounts()` for Diagnostics/tests. |
| L5-05 unbounded caches | `data/ContactNameCache.kt` | Added `maxEntries` (default 1024, eldest evicted), `size()`. Provider `resolve` now runs **outside** the lock (was `@Synchronized` across a Contacts query, blocking every row). |
| L5-05 contact index scan | `data/ContactLookup.kt` | Index now bucketed by trailing-7 digits (`bucketByTail`): `match()` walks one bucket instead of the whole phone table. Index build dedupes `(contactId, digits)` rows and stops at `MAX_INDEX_ENTRIES = 32768`. `digitsOnly`/`trailingDigits` avoid building full digit runs. |
| L5-05/15 avatar cache | `sms/ConversationAvatar.kt` | `ConcurrentHashMap` (no size bound, expired entries never evicted) → `BoundedCache` 128 entries **and** 8 MiB by bitmap bytes. Late-eviction note: evicted bitmaps are deliberately not recycled (a bubble may still show them). |
| L5-07 sampled photo decode | `sms/ConversationAvatar.kt` | Contact photo was decoded **full-size** (`openContactPhotoInputStream(..., true)` + plain `decodeStream`) then shrunk. Now: bounds decode → `PhotoDecode.sampleSize(..., SIZE_PX)` → sampled decode of the provider thumbnail (`preferHighRes = false`). |
| L5-07/15 fingerprint | `sms/ConversationAvatar.kt`, `ui/PhotoDecode.kt` | `pixels()` flattened the whole bitmap into an `IntArray` and `Arrays.hashCode`d it. Now fingerprint is taken on a ≤32 px downscale (`PhotoDecode.scaledSize` + `PhotoDecode.fingerprint`). |
| L5-07 notification decode | `sms/NotificationImage.kt` | Sample loop stopped one step early (`4000px → sample 2 → 2000px` decoded for a 1024 cap). Now `PhotoDecode.sampleSizeForLongestSide`. |
| L5-15 stored group copies | `data/GroupAvatarStore.kt` | Every save wrote a new timestamped file and never removed the old one. `pruneCopies()` keeps the newest 16 (`MAX_FILES`), called from `save()`. `sampleSizeFor` now delegates to the shared `PhotoDecode` helper (identical arithmetic). |
| L5-05 waveform cache | `voice/VoiceWaveform.kt` | Unbounded `ConcurrentHashMap<String, FloatArray>` → `BoundedCache` capped at `MAX_CACHE_ENTRIES = 256`. |
| New util | `data/BoundedCache.kt` | Thread-safe LRU, entry cap + byte cap (`sizeOf`), oversize single entries not retained. Pure Kotlin (unit-testable). |
| New pure helpers | `ui/PhotoDecode.kt` | `sampleSizeForLongestSide`, `scaledSize`, `fingerprintStride`, `fingerprint(pixels, w, h, stride)`, overflow-safe `bitmapBytes`. |

Tests: `data/Lane5BoundedCacheTest.kt`, `ui/Lane5PhotoDecodeTest.kt`,
`sms/Lane5ConversationAvatarPerfTest.kt`, `voice/Lane5VoiceWaveformCacheTest.kt`.
Device smoke script: `scripts/test-audit-lane5-perf.sh` (submodule; launch +
list render + no fatal in the touched paths — arithmetic is pinned by JUnit).

**Patch-note, Lane 1-owned `data/MessageImageFetcher.kt` (L5-16):** not edited.
Its disk prune is already byte-bounded (`pruneCache`, 64 MiB). One residual:
`MmsPartFetcher.fetch()` copies the whole part to disk on first miss regardless
of size. Integrator/Lane 1: skip the disk copy (serve the stream through) when
the part exceeds ~32 MiB, and/or honour `options.size` with a sampled decode
so an `AsyncImage` sized at 96 dp never decodes a 12 MP part. Coil's own
memory cache is already sized in `MessagesApplication.newImageLoader` (25%).

**Patch-note, `ui/VideoThumbnail.kt:19-28` (L5-07, video frame):** not in
Lane 5 ownership. `getFrameAtTime(0, OPTION_CLOSEST_SYNC)` decodes the full
first frame (a 1080p frame is ~8 MB) for a bubble still. API 29+ has the
scaled variant — replace the frame call with:

```kotlin
retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 256, 256)
```

`getScaledFrameAtTime` needs API 28+, fine at minSdk 29. If a fingerprint is
ever needed for change detection, hash the downscaled frame with
`PhotoDecode.fingerprint` (≤32 px via `PhotoDecode.scaledSize`) — the helpers
now exist in `ui/PhotoDecode.kt`.

---

## L5-01 — Windowed chat messages (`limit = 200` + prepend)

Today (`Repository.kt:253`, unchanged signature):

```kotlin
fun messages(conversationId: Long, limit: Int = Int.MAX_VALUE, offset: Int = 0)
```

and `ChatScreen.kt:949-956` deliberately loads the whole thread:

```kotlin
// The whole thread loads up front. Chunking history made scrolling stop at
// every page while opening a chat fired a burst of prepends that flickered
// the list (#406, and the open-flicker report before it).
val messagesFlow = remember(conversationId) { vm.messages(conversationId) }
val messages by messagesFlow.onEach { messagesLoaded = true }
    .collectAsState(initial = emptyList())
```

A 10k-message thread is now 10k `Message` objects + full recomposition of
`rememberChatRows` on every emission. Patch in three parts; the #406 flicker
must be re-tested (script `test-406*` if present) because prepend is exactly
what caused it.

1. `Repository.messages`: change the default to `limit: Int = 200` (callers
   that pass a limit keep working; grep shows the chat is the only
   whole-thread caller — verify with `grep -rn "\.messages(" app/src/main`).
2. `ChatScreen`: hold the window in state and grow it toward the top:

```kotlin
var windowSize by remember(conversationId) { mutableIntStateOf(200) }
val messagesFlow = remember(conversationId, windowSize) {
    vm.messages(conversationId, limit = windowSize)
}
val messages by messagesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
val listState = rememberLazyListState()
// Prepend: when the first visible row is near the top and older history may
// exist, grow the window and re-anchor on the same row key so the viewport
// does not jump.
LaunchedEffect(listState, chatRows.size) {
    snapshotFlow { listState.firstVisibleItemIndex }
        .collect { idx ->
            if (idx <= 3 && messages.size >= windowSize) {
                val anchorKey = chatRows.getOrNull(idx)?.key
                windowSize += 200
                if (anchorKey != null) {
                    val added = /* rows added by the larger window */
                    listState.scrollToItem(idx + added, listState.firstVisibleItemScrollOffset)
                }
            }
        }
}
```

3. Search-jump must expand the window first: `focusedRowLoaded` (ChatScreen
   ~989) assumes the whole thread is loaded. Replace the assumption with the
   existing `Repository.messageCountNewerThan(conversationId, messageId)`
   (`Repository.kt`, `suspend fun messageCountNewerThan`, ~line 441 pre-split
   numbering): when a focused match is outside the window, set
   `windowSize = max(windowSize, countNewerThan + 1)` rounded up to 200 before
   scrolling. `messageIdsMatching` already returns IDs for the whole thread
   from SQL, so this is a count, not a load.

Also add a `hasOlder` guard (`messageCount(conversationId) > messages.size`)
so scrolling at the true top doesn't grow the window pointlessly.

## L5-02 — One shared revision flow instead of per-collector listener lists

Today (`Repository.kt`, `listeners` + `observe`, ~lines 103-142):

```kotlin
private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
private val notifyRunnable = Runnable { listeners.forEach { it() }; onChanged?.invoke() }
fun notifyChanged() { notifyHandler.removeCallbacks(notifyRunnable); notifyHandler.postDelayed(notifyRunnable, 100) }
private fun <T> observe(block: () -> T): Flow<T> = callbackFlow {
    val update: () -> Unit = { trySend(block()) }
    listeners += update; trySend(block()); awaitClose { listeners.remove(update) }
}.flowOn(Dispatchers.IO).distinctUntilChanged()
```

Every collector (chat, list, trash, spam, every settings screen) re-runs its
**entire query** on every `notifyChanged()`, with no conflation: a sync
importing 500 messages fires hundreds of full-table re-queries across all
live collectors. Drop-in replacement — one conflated `StateFlow` revision;
slow collectors skip intermediate values instead of queueing a query each:

```kotlin
private val _dataRevision = MutableStateFlow(0L)
val dataRevision: StateFlow<Long> = _dataRevision.asStateFlow()

fun notifyChanged() {
    notifyHandler.removeCallbacks(notifyRunnable)
    notifyHandler.postDelayed(notifyRunnable, 100)
}
// notifyRunnable becomes:
private val notifyRunnable = Runnable {
    _dataRevision.value++
    onChanged?.invoke()
}

private fun <T> observe(block: () -> T): Flow<T> =
    _dataRevision.map { block() }.flowOn(Dispatchers.IO).distinctUntilChanged()
```

Delete `listeners` and the `callbackFlow`/`awaitClose` imports if now unused.
Phase 2 (optional, only if profiling still shows redundant queries): tag
listeners by query key (`conversations`, `messages:<id>`, …) and let
`notifyChanged(tag)` re-run only matching collectors — e.g. a new inbound
message need not re-query Trash or Spam. Needs an audit of every
`notifyChanged()` call site to tag correctly; do not ship phase 2 untagged.

## L5-03 — Resolve group sender names off the composition thread

Today (`ChatScreen.kt:2265`, inside the LazyColumn item):

```kotlin
senderName = if (isGroupConversation && !msg.isMe) {
    val sender = msg.address.ifBlank { convo?.address ?: "" }
    vm.contactNameFor(sender) ?: formatPhoneNumber(sender)
}
```

`contactNameFor` (`Repository.kt:3840`) does a `phone_lookup` provider query
on a cache miss — during composition, on the UI thread, once per visible
group bubble. Patch: resolve the distinct sender set once per message list,
off-thread, into a snapshot map:

```kotlin
val senderAddresses = remember(messages, convo?.address, isGroupConversation) {
    if (!isGroupConversation) emptyList()
    else messages.filter { !it.isMe }
        .map { it.address.ifBlank { convo?.address.orEmpty() } }
        .filter { it.isNotBlank() }.distinct()
}
var senderNames by remember(conversationId) { mutableStateOf(emptyMap<String, String>()) }
LaunchedEffect(senderAddresses) {
    senderNames = withContext(Dispatchers.IO) {
        senderAddresses.associateWith { addr ->
            vm.contactNameFor(addr) ?: formatPhoneNumber(addr)
        }
    }
}
// at the bubble call site:
senderName = if (isGroupConversation && !msg.isMe) senderNames[sender] else null
```

`formatPhoneNumber` is pure formatting, safe in the IO block. Until the
effect lands, bubbles show no sender line for one frame — acceptable, and
strictly better than a provider query in composition.

## L5-04 — `*Suspend` functions that actually suspend

Ten functions named `*Suspend` either block on `runOnIo` (`future.get()`) or
run SQL on the caller's thread. Convert all to `suspend fun … = runOnIoAsync`:

Blocking (`runOnIo`) — `Repository.kt:1601, 1607, 1715, 1717`:

```kotlin
// before
fun deleteMessageForeverSuspend(messageId: Long) = runOnIo { … }
fun emptyMessageTrashSuspend() = runOnIo { … }
fun deleteMessageSuspend(messageId: Long) = runOnIo { setMessageDeleted(messageId, true) }
fun restoreMessageSuspend(messageId: Long) = runOnIo { setMessageDeleted(messageId, false) }
// after
suspend fun deleteMessageForeverSuspend(messageId: Long) = runOnIoAsync { … }
suspend fun emptyMessageTrashSuspend() = runOnIoAsync { … }
suspend fun deleteMessageSuspend(messageId: Long) = runOnIoAsync { setMessageDeleted(messageId, true) }
suspend fun restoreMessageSuspend(messageId: Long) = runOnIoAsync { setMessageDeleted(messageId, false) }
```

Direct-DB (no executor at all — thread of the caller touches SQLite):

```kotlin
// Repository.kt:1738 setArchivedSuspend, 1746 markAllReadSuspend,
// 1752 trashConversationSuspend, ~1763 trashConversationIfEmptySuspend,
// 1815 restoreFromTrashSuspend, 1826 emptyTrashSuspend
suspend fun setArchivedSuspend(conversationId: Long, archived: Boolean) = runOnIoAsync {
    db.writableDatabase.execSQL(…)
    notifyChanged()
}
```

Call sites to re-audit after conversion (compiler will flag non-suspend
calls; these are the known ones): `MainActivity.kt:472, 476, 484, 493, 495,
523, 540, 543, 548, 1186, 1197` (most are already inside `scope.launch`;
484/548/1186 need checking) and `sms/DeleteMessageReceiver.kt:36` (a
BroadcastReceiver — wrap in a `CoroutineScope(Dispatchers.IO)` /
goAsync pattern, do not block the receiver thread).

## L5-06 — Incremental sync: watermark + ID-only first pass

Today (`Repository.kt:4234` `syncFromSystem`): **every** sync — cold start,
resume, provider-change debounce — reads `_ID, ADDRESS, BODY, DATE, TYPE,
SUB_ID` for the entire SMS provider into `byAddress` (all bodies in memory),
then computes which sys_ids are new. On a 50k-message provider this is the
startup cost, paid repeatedly.

Patch, two passes + persisted watermark:

1. `SettingsStore.kt` (after `firstImportDone`, ~line 195) add:

```kotlin
/** Provider DATE watermark of the last completed sync; 0 = never synced. */
var syncWatermarkDate: Long
    get() = prefs.getLong(KEY_SYNC_WATERMARK_DATE, 0L)
    set(v) { prefs.edit().putLong(KEY_SYNC_WATERMARK_DATE, v).apply() }
```

(+ the `KEY_` const next to the existing keys.)

2. In `syncFromSystem`, when `!initial` (not the first import):

```kotlin
// Pass 1 — IDs only, since the watermark. Cheap enough to run on every
// resume and on every provider-change notification.
val since = settings.syncWatermarkDate
val idCursor = resolver.query(
    Telephony.Sms.CONTENT_URI, arrayOf(Telephony.Sms._ID, Telephony.Sms.DATE),
    "${Telephony.Sms.DATE} > ?", arrayOf(since.toString()),
    "${Telephony.Sms.DATE} ASC"
)
val newIds = mutableListOf<Long>()
var maxDate = since
idCursor?.use { c -> while (c.moveToNext()) { newIds += c.getLong(0); maxDate = maxOf(maxDate, c.getLong(1)) } }
// Pass 2 — bodies only for new IDs, chunked (500):
newIds.chunked(500).forEach { chunk ->
    val ph = chunk.joinToString(",") { "?" }
    resolver.query(Telephony.Sms.CONTENT_URI, smsProjection,
        "${Telephony.Sms._ID} IN ($ph)", chunk.map { it.toString() }.toTypedArray(), null
    )?.use { …existing import body, fed only these rows… }
}
if (importSucceeded) settings.syncWatermarkDate = maxDate
```

3. Keep the existing full path for `initial == true` (first import) and as a
   periodic full reconciliation (e.g. when the provider observer fires after
   a wipe — the ID-only pass can't see deletions above the watermark; run
   the ID-set comparison from pass 1 against `message_provider_ids` for
   deletions, or accept a full pass on observer-triggered syncs only).
   Deletion detection today relies on comparing the full incoming ID set —
   preserve that by keeping an IDs-only full pass (no BODY column) for the
   observer path: still O(n) rows but no body strings materialised.
4. Apply the same IDs-first shape to the MMS import loop further down
   `syncFromSystem` (adapter: `Telephony.Mms._ID`/`DATE`).

## L5-08 — `collectAsStateWithLifecycle` codemod

68 `collectAsState` call sites in 17 files; only `ui/VoiceBubble.kt:72`
already uses the lifecycle-aware collector. Flows keep collecting (and
re-querying, L5-02) while the app is backgrounded. `lifecycle-runtime-compose`
is already a dependency (`app/build.gradle.kts:87`), so this is mechanical:

```bash
# per file: swap the import, then the two call shapes
sed -i 's/import androidx.compose.runtime.collectAsState$/import androidx.lifecycle.compose.collectAsStateWithLifecycle/' <file>
sed -i 's/\.collectAsState(initial = /.collectAsStateWithLifecycle(initialValue = /g' <file>
sed -i 's/\.collectAsState()/.collectAsStateWithLifecycle()/g' <file>
```

Files by site count: `ui/ChatScreen.kt` 10, `ui/ConversationsScreen.kt` 8,
`ui/legacy/LegacyConversationsScreen.kt` 7, `ui/InboxSettingsScreen.kt` 5,
`ui/ContactDetailsScreen.kt` 5, `ui/AdvancedSubScreens.kt` 4,
`ui/TrashScreen.kt` 3, `ui/SpamBlockedScreen.kt` 3, `ui/SettingsScreen.kt` 3,
`ui/ScheduledMessagesScreen.kt` 3, `ui/legacy/LegacySettingsScreen.kt` 3,
`ui/AdvancedSettingsScreen.kt` 3, `MainActivity.kt` 3, `ui/NewGroupScreen.kt`
2, `ui/NewChatScreen.kt` 2, `ui/legacy/LegacyAdvancedSettingsScreen.kt` 2,
`ui/AddPeopleScreen.kt` 2. Verify with
`grep -rn "collectAsState" app/src/main/java` returning only
`collectAsStateWithLifecycle` lines afterwards. Note `ChatScreen.kt:953-956`
changes shape in L5-01 — apply L5-01 first, then codemod.

## L5-09 — `@Immutable` models, stable handlers, remembered derivations

`data/Models.kt:3,35` — `Conversation`/`Message` are plain data classes with
all-`val` properties, so Compose cannot prove stability and treats every
instance as unstable (every emission recomposes every row). Both are only
built fresh by Repository queries and never mutated after emission
(`reactions` maps are built per-row by `parseReactions` and never mutated):

```kotlin
import androidx.compose.runtime.Immutable

@Immutable
data class Conversation(…)

@Immutable
data class Message(…)   // reactions: Map<String, Int> — contract: producers never mutate
```

Also annotate `StarredMessage` (Models.kt:64) the same way.

ChatScreen per-row work to hoist (all inside `itemsIndexed`, ~lines 2206+):

- `sims.firstOrNull { it.subscriptionId == row.scheduled.subId }` (line 2212)
  is an O(sims) scan per row per recomposition →
  `val simBySubId = remember(sims) { sims.associateBy { it.subscriptionId } }`
  above the LazyColumn, then `simBySubId[row.scheduled.subId]`.
- Bubble lambdas (`onTap`, `onImageTap`, … at ~2269+) are re-created per row
  per recomposition. They must capture the row, so make them stable with
  `rememberUpdatedState` + a remembered dispatcher:

```kotlin
val latestSelection by rememberUpdatedState(selectionActive)
val onRowTap = remember(rowIds) { { if (latestSelection) toggleRowSelection(rowIds) else … } }
```

  (apply the pattern per handler; captured state read through the updated
  state, row identity through the `remember` key.)
- `focusedMatchIndex` / `focusedRowLoaded` (~lines 987-995) scan `chatRows`
  on every recomposition → wrap in `derivedStateOf { … }` keyed on the lists.

## L5-10 — FTS5 search index (replaces `body LIKE '%…%'` scans)

Search today (in `Repository.kt`): `starredMessages` (~313),
`conversationIdsMatchingMessage` (~369), `messageIdsMatching` (~415) all do
`body LIKE ? ESCAPE '\'` with a `"%query%"` pattern — a leading-wildcard
LIKE cannot use an index and scans every body. Add an external-content FTS5
index in `Db.kt` (bump `DB_VERSION` 35 → 36 at `Repository.kt:67`):

```sql
CREATE VIRTUAL TABLE messages_fts USING fts5(body, content='messages', content_rowid='id');
-- keep in sync; locked bodies are indexed as '' so they can never match
CREATE TRIGGER trg_fts_ai AFTER INSERT ON messages BEGIN
  INSERT INTO messages_fts(rowid, body) VALUES (NEW.id, CASE WHEN NEW.locked=1 THEN '' ELSE NEW.body END);
END;
CREATE TRIGGER trg_fts_au AFTER UPDATE OF body, locked ON messages BEGIN
  INSERT INTO messages_fts(messages_fts, rowid, body) VALUES('delete', OLD.id,
    CASE WHEN OLD.locked=1 THEN '' ELSE OLD.body END);
  INSERT INTO messages_fts(rowid, body) VALUES (NEW.id, CASE WHEN NEW.locked=1 THEN '' ELSE NEW.body END);
END;
CREATE TRIGGER trg_fts_ad AFTER DELETE ON messages BEGIN
  INSERT INTO messages_fts(messages_fts, rowid, body) VALUES('delete', OLD.id,
    CASE WHEN OLD.locked=1 THEN '' ELSE OLD.body END);
END;
```

- `Db.onCreate`: add the three CREATEs after the messages indexes.
- `Db.onUpgrade`: `if (oldVersion < 36) { <same CREATEs>; db.execSQL("INSERT INTO messages_fts(messages_fts) VALUES('rebuild')") }`
- Queries: build an FTS5-safe term — strip FTS5 syntax chars, quote, prefix:

```kotlin
val ftsQuery = "\"" + query.replace("\"", "\"\"") + "\"*"
"SELECT rowid, body, locked FROM messages_fts WHERE messages_fts MATCH ?"
```

  then keep the existing `MessageSearch.matchesVisible(...)` post-filter
  exactly as-is (it enforces locked/hide-links visibility; FTS is only the
  candidate prefilter now, same contract the LIKE had). Apply in all three
  functions above; keep `deleted_at=0` filtering by joining/IN-subquery on
  `messages` as today.
- Caveat to verify on device/emulator: FTS5 exists in Android's bundled
  SQLite at minSdk 29 (yes, since API 21-era builds ship FTS5; confirm with
  the existing `DatabaseCompatibility` smoke). Add a SchemaCreationTest-style
  test that the table + triggers exist after upgrade from 35.

## L5-11 — WAL + foreign keys in `Db`

`Db.kt:10-13` today is a bare `SQLiteOpenHelper` subclass: journal mode is
the default rollback journal (readers block writers), and
`PRAGMA foreign_keys` is OFF (the default), so every `ON DELETE CASCADE` in
the schema (`messages.conversation_id`, `message_provider_ids.message_id`,
`conversation_recipients`, `conversation_notifications`) is currently dead
text — orphan cleanup is done by hand in delete paths.

```kotlin
class Db(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    init {
        // WAL: concurrent reader + the single writer thread no longer block
        // each other. Must be set before the first open; persists in the file.
        setWriteAheadLoggingEnabled(true)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        // Makes the schema's ON DELETE CASCADE clauses real.
        db.execSQL("PRAGMA foreign_keys=ON")
    }
    …
```

Integrator checks before shipping: (1) grep every `DELETE FROM conversations`
— FK-on will now cascade-delete its messages; confirm each site either
wants that or already deletes children first (trash/restore flows soft-delete
via `deleted_at`, so they are unaffected). (2) Backup/export copies the db
file: checkpoint first — `db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null)`
(the pre-prune backup path already folds the journal; audit the export
path too, L5-11's pair risk is a backup missing recent WAL frames).
(3) `setAside` in `DatabaseCompatibility` renames the main file — do the
same for `-wal`/`-shm` siblings or a stale WAL can resurrect rows.

## L5-12 — Defer startup work past the first frame

`MessagesApplication.onCreate` does, synchronously on the main thread:
`PhoneNumberUtils.init` (SIM/binder region resolution, line 56),
`DatabaseCompatibility.check/setAside`, `Repository()` construction,
`recoverInterruptedImport()` (line 99 — keep synchronous, correctness),
`PeriodicBackupScheduler.apply` (line 101). Then one IO launch runs
`migrateParticipants`, backup-retry check, `purgeRetainedSuspend`, full
`syncFromSystem`, both provider observers, channel syncs, WorkManager nudge
cleanup, `ScheduledNotifications.sync` — all competing with first-frame
rendering and the conversation list's first query.

Patch: keep only crash reporting + DB-compat + `recoverInterruptedImport`
synchronous; defer the rest behind a first-frame-ish delay, and let
`PhoneNumberUtils.region()` lazy-retry (it already does) instead of resolving
the SIM region on the main thread at boot:

```kotlin
// onCreate, synchronous part (unchanged): CrashReporter, DB compat check,
// repository = Repository(this), onChanged wiring, screen-off receiver,
// repository.recoverInterruptedImport()

CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
    PhoneNumberUtils.init(this@MessagesApplication)   // off main thread now
    repository.migrateParticipants()
    … purge, backup retry …
    if (READ_SMS granted) { repository.syncFromSystem(); observeProviderChanges(); observeContactChanges() }
}
// Deferred cosmetics: channel re-titling, nudge cleanup, scheduled-card
// reconciliation — none of these may delay the list, and none are visible
// until the shade is pulled down.
CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
    delay(3_000)
    NotificationHelper.ensureChannels(…, recoverDemoted = false)
    NotificationHelper.syncNotificationChannels(…)
    WorkManager nudge cleanup …
    ScheduledNotifications.sync(…)
}
```

`delay(3_000)` is a heuristic stand-in for a first-frame signal (Application
has no decor view); if a stricter hook is preferred, post the deferred block
from `MainActivity` after the first layout (`window.decorView.post { … }`)
and pass a lambda into the Application — but do not leave it in `onCreate`.

## L5-13 — Baseline profiles + ABI splits → Lane 11 patch-note

Not applicable by Lane 5 (cannot add Gradle modules or edit
`build.gradle`). For Lane 11/integrator:

- Add a `:baselineprofile` module (`settings.gradle.kts` include + module
  `build.gradle.kts` with `androidx.baselineprofile` plugin and a
  `BaselineProfileRule` test that exercises cold start → conversation list →
  open chat → scroll), and `implementation(libs.androidx.profileinstaller)`
  in `app/build.gradle.kts`, following the AndroidX baseline-profile sample.
  Expected: faster first-frame composition on the list/chat paths above.
- ABI splits in `app/build.gradle.kts`: `splits { abi { isEnable = true;
  reset(); include("arm64-v8a", "armeabi-v7a", "x86_64") } }` so no device
  downloads ABIs it cannot run (libphonenumber/coil native-adjacent size).

## Sequencing for the integrator

1. L5-11 (WAL/FK) — audit delete/backup paths first; independent.
2. L5-04 (`runOnIoAsync` conversions) — compiler-driven, independent.
3. L5-02 (revision flow) — drop-in inside Repository; then L5-06 (sync) and
   L5-01 (windowing) build on calmer notify behaviour.
4. L5-03 + L5-09 + L5-08 — ChatScreen/MainActivity/UI codemods (compile-guided).
5. L5-10 (FTS5, DB_VERSION 36) — schema change; combine with any other
   pending schema work in one version bump if lanes allow.
6. L5-12 (startup deferral), L5-13 (Lane 11).
7. Re-run: `./gradlew testDebugUnitTest`, `scripts/test-audit-lane5-perf.sh`,
   plus the thread/search regression scripts for any touched path.
