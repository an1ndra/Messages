# Lane 3 integrator patches (UX & Messaging)

Owned files are already edited on `fix/audit-all-fixes`. Everything below
touches a god file this lane must not edit (`MainActivity.kt`,
`Repository.kt`, `ChatScreen.kt`, `SmsSupport.kt`, receivers). Anchors are
exact strings, not line numbers — other lanes are editing the same tree
concurrently, so re-grep before applying. **Check for duplicates first:**
Lane 8 has already landed `ScheduledMessageSender.rescheduleAll` +
`BootReceiver` wiring (P1 is verification only), and Lane 12 has already
added `SettingsStore.defaultSmsPromptSeen` (P2 needs only the consumer).

Numbering note: the canonical audit list is not in this repo, so the
L3-01..L3-16 mapping below is inferred from the lane brief. Renumber if
the audit's own list differs; the patches are keyed by anchor, not number.

| ID | Item | Status |
|---|---|---|
| L3-01 | Scheduled messages after reboot | Lane 8 landed; Lane 3 plan matches (P1) |
| L3-02 | Draft autosave (process death loses typed draft) | Pure logic done; ChatScreen patch P6 |
| L3-03 | Home search debounce | Already 180 ms in `ConversationSearch.kt`; kept + exposed |
| L3-04 | Search FTS groundwork | `MessageSearch.likeEscape/likePattern/ftsMatch` done; Repository switch is P8 (optional) |
| L3-05 | Notification-action extras (conversation + subscription) | Spec done in `InboundIngest.kt`; SmsSupport/receiver patch P3 |
| L3-06 | Reaction fallback must send to all recipients | MainActivity patch P4 |
| L3-07 | Reaction parse strips quotes (+ iOS worded tapbacks) | Done in `ReactionFallback.kt` |
| L3-08 | Reaction matching against quoted snippet | `ReactionFallback.matchesBody` done; Repository patch P7 |
| L3-09 | MMS from blocked number filtered on import | `MmsBlockRouting` done; Repository patch P9 |
| L3-10 | MMS matching blocked keyword filtered on import | Same patch P9 |
| L3-11 | Mute spec | `MutePolicy` done; no new UI/setting (mute = channel off, existing design) |
| L3-12 | Scheduled body edit | Screen + dialog done; VM/Repository patch P5 |
| L3-13 | OTP tap-to-copy | `OtpTapCopy` done; ChatScreen patch P6 |
| L3-14 | Onboarding (default-SMS) prompt once | Store landed by Lane 12; consumer patch P2 |
| L3-15 | Mark-unread restores previous count | `UnreadCountRestore` done; Repository patch P10 |
| L3-16 | In-chat/scheduled search debounce groundwork | `SEARCH_DEBOUNCE_MS` now internal/shared; ChatScreen in-chat search should reuse it (P6 note) |

## P1 — L3-01 verify Lane 8 boot re-arm (no Lane 3 change)

`BootReceiver` already calls `ScheduledMessageSender.rescheduleAll(context)`
before `ScheduledNotifications.sync(context)`, and `rescheduleAll` sends
past-due rows now and re-arms future rows. Boundary matches Lane 3's
`ScheduledRearmPlan` (`timestamp <= now` ⇒ overdue). Integrator: confirm
`MessagesApplication` start does **not** need `rescheduleAll` (alarms
survive process death; only reboot/update wipes them, and both route
through `BootReceiver`). Do not add a second re-arm.

## P2 — L3-14 gate the default-SMS prompt on the seen flag (MainActivity)

Store (`SettingsStore.defaultSmsPromptSeen`, Lane 12) has no consumer yet.
In the LaunchedEffect that shows the dialog:

```kotlin
// anchor:  if (!isDefaultSms) {
if (!isDefaultSms && !vm.settings.defaultSmsPromptSeen) {
    vm.settings.defaultSmsPromptSeen = true
    showDefaultSmsDialog = true
}
```

Setting the flag when the dialog is shown makes it strictly once;
declining also counts as seen (the permission fallback in the dismiss
button still asks for the SMS set).

## P3 — L3-05 notification-action extras (SmsSupport + 3 receivers)

In `SmsSupport.kt` `show()`, `convoId` is resolved before the actions are
built. Add to each action intent (anchors `replyData.putExtra(`,
`markReadData.putExtra(`, `deleteData.putExtra(`):

```kotlin
convoId?.let {
    replyData.putExtra(NotificationActionExtras.EXTRA_CONVERSATION_ID, it)
    // likewise markReadData / deleteData
}
```

Subscription: `show()` has no subId parameter today. Add
`subId: Int = -1` to `show()`, pass it from `SmsReceiver`
(`repo.receiveMessage(..., subId)` site) and from
`MmsDownloadReceiver` (`mms.` — thread the provider row's sub through
`InboundMms` if not already present; otherwise leave `-1`, receivers fall
back). When `subId >= 0`, `putExtra(NotificationActionExtras.EXTRA_SUBSCRIPTION_ID, subId)`
on the reply intent at minimum.

Receivers (`QuickReplyReceiver`, `MarkReadReceiver`,
`DeleteMessageReceiver`): add companions

```kotlin
const val EXTRA_CONVERSATION_ID = NotificationActionExtras.EXTRA_CONVERSATION_ID
const val EXTRA_SUBSCRIPTION_ID = NotificationActionExtras.EXTRA_SUBSCRIPTION_ID
```

and resolve, e.g. QuickReply:

```kotlin
val convoId = NotificationActionExtras.resolveConversationId(
    intent.getLongExtra(EXTRA_CONVERSATION_ID, -1L),
    repo.conversationIdForAddress(address)
)
val convoId2 = convoId ?: repo.getOrCreateConversationBlocking(address)
val subId = NotificationActionExtras.resolveSubId(
    intent.getIntExtra(EXTRA_SUBSCRIPTION_ID, -1), repo.settings.simSubscriptionId
)
```

MarkRead/Delete: replace `repo.conversationIdForAddress(address)` with the
same `resolveConversationId(extra, repo.conversationIdForAddress(address))`.
Address extras stay for stale intents from older builds.

## P4 — L3-06 reaction fallback to every recipient (MainActivity)

Anchor in `sendReactionFallback`:

```kotlin
val sent = withContext(Dispatchers.IO) {
    recipients.any { address ->
        SmsSender.sendRaw(getApplication(), address, body, subId)
    }
}
```

`any` short-circuits: in a group only the first successful recipient got
the notice. Attempt all, report failure only when none succeeded:

```kotlin
val results = withContext(Dispatchers.IO) {
    recipients.map { address ->
        runCatching { SmsSender.sendRaw(getApplication(), address, body, subId) }
            .getOrElse { false }
    }
}
val sent = results.any { it }
```

## P5 — L3-12 scheduled body edit persistence (Repository + MainActivity)

Repository (`updateScheduledMessage`, anchor `fun updateScheduledMessage(id: Long, timestamp: Long)`):
add a body-aware overload, keep the old signature delegating:

```kotlin
fun updateScheduledMessage(id: Long, timestamp: Long, body: String? = null) {
    require(timestamp > System.currentTimeMillis()) { "Scheduled time must be in the future" }
    if (body != null) {
        require(body.isNotBlank()) { "Message body must not be blank" }
        require(body.length <= 1600) { "Message body exceeds 1600 characters" }
    }
    val values = ContentValues().apply {
        put("timestamp", timestamp)
        body?.let { put("body", it) }
    }
    val updated = db.writableDatabase.update("scheduled_messages", values, "id=?", arrayOf(id.toString()))
    require(updated > 0) { "No scheduled message with id $id" }
    notifyChanged()
}
```

ViewModel (next to `rescheduleMessage`): body edits must also re-arm the
alarm and refresh the shade card, mirroring `rescheduleMessage`:

```kotlin
fun editScheduledMessageBody(id: Long, body: String, onResult: (Boolean) -> Unit = {}) {
    scope.launch(Dispatchers.IO) {
        val ok = runCatching {
            val row = repo.scheduledMessageById(id) ?: error("no scheduled message $id")
            repo.updateScheduledMessage(id, row.timestamp, body)
            com.anindra.messages.sms.ScheduledMessageSender.cancel(getApplication(), id)
            com.anindra.messages.sms.ScheduledMessageSender.schedule(
                getApplication(), id, row.address, body, row.subId, row.timestamp
            )
            com.anindra.messages.sms.ScheduledNotifications.post(
                getApplication(), row.copy(body = body)
            )
        }.isSuccess
        withContext(Dispatchers.Main) { onResult(ok) }
    }
}
```

Note: `updateScheduledMessage` requires a future timestamp; editing a row
whose time has just passed will fail the runCatching and report `false` —
acceptable (the row is about to fire), but the dialog should stop showing
Save for overdue rows later. Call site (`"scheduled" -> ScheduledMessagesScreen(`):
add `onEditScheduledBody = { id, body -> vm.editScheduledMessageBody(id, body) }`.
Without this line the dialog's Save is a no-op — do not ship the screen
change without it.

## P6 — L3-02/L3-13/L3-16 ChatScreen (draft autosave, OTP tap-copy)

Draft autosave. Track the last persisted value beside the existing
`draftLoaded` state, restore-track it in the `LaunchedEffect(convo)` block
(anchor `draftLoaded = true`), then add after that block:

```kotlin
var lastSavedDraft by remember(conversationId) { mutableStateOf("") }
var lastDraftSaveAt by remember(conversationId) { mutableLongStateOf(0L) }
// in LaunchedEffect(convo): lastSavedDraft = restored ?: lastSavedDraft  (where restored is set)
LaunchedEffect(draft) {
    if (!DraftAutosave.shouldSave(
            draftLoaded, draft, lastSavedDraft,
            System.currentTimeMillis(), lastDraftSaveAt
        )
    ) return@LaunchedEffect
    delay(DraftAutosave.DEBOUNCE_MS)
    vm.saveDraft(conversationId, draft)
    lastSavedDraft = draft
    lastDraftSaveAt = System.currentTimeMillis()
}
```

Also apply the same debounce to the in-chat search field by collecting its
query through `delay(SEARCH_DEBOUNCE_MS)` the way
`rememberMessageMatchIds` does (L3-16); the constant is now `internal`.

OTP tap-copy. `rememberLinkedText` is `@Composable`: take
`LocalContext.current`, build
`onOtpCopy: ((String) -> Unit)? = { code -> clipboard.setPrimaryClip(...OtpTapCopy.clipboardText(code)); Toast(chat_copied) }`
and pass it to both `styledBody(...)` call sites (new defaulted last
parameter `onOtpClick: ((String) -> Unit)? = null`). Inside `styledBody`'s
OTP loop (anchor `OtpDetector.findRanges(body)`), after the styles:

```kotlin
onOtpClick?.let { onClick ->
    out.addLink(
        LinkAnnotation.Clickable(
            tag = "otp",
            linkInteractionListener = { onClick(body.substring(r)) }
        ),
        range.first, range.last + 1
    )
}
```

`OtpTapCopy.codeAt` stays the pure/tested offset rule for any future
non-annotation tap handling. `chat_copied` already exists in all locales.

## P7 — L3-08 reaction matching (Repository.applyIncomingReaction)

Current SQL is a prefix LIKE built from the raw snippet, so a curly-quoted
iOS snippet never matches. Normalise first and filter candidates with
the pure matcher (newest first):

```kotlin
val wanted = ReactionFallback.normalizedSnippet(snippet)
val like = MessageSearch.likeEscape(wanted) + "%"
var targetId = -1L; var current = ""
db.readableDatabase.rawQuery(
    "SELECT id,body,reactions FROM messages WHERE conversation_id=? AND deleted_at=0 " +
        "AND body LIKE ? ESCAPE '\\' ORDER BY timestamp DESC, id DESC",
    arrayOf(convoId.toString(), like)
).use { c ->
    while (c.moveToNext()) {
        if (targetId < 0 && ReactionFallback.matchesBody(c.getString(1).orEmpty(), wanted)) {
            targetId = c.getLong(0); current = c.getString(2); break
        }
    }
}
```

If the prefix prefilter finds nothing (snippet quoted mid-body by some
clients), fall back to the same query with `MessageSearch.likePattern(wanted)`
and the same `matchesBody` filter before giving up.

## P8 — L3-04 LIKE escape dedupe (Repository, optional but free)

Replace the three inline
`query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")`
constructions with `MessageSearch.likePattern(query)` (search paths) or
`MessageSearch.likeEscape(...)` (prefix paths). Behaviour-identical.
FTS5: do **not** swap LIKE for `MessageSearch.ftsMatch` without a
migration + verification pass — token-prefix semantics differ from
substring search (CJK, in-word hits). The builder is groundwork only.

## P9 — L3-09/L3-10 MMS block filtering (Repository.importProviderMmsOnce)

In the `missing.isNotEmpty()` branch, `address` is canonicalised and
`message.content.body`, `message.isMe`, `message.subId` are in scope.
Compute once, before inserting rows:

```kotlin
val decision = MmsBlockRouting.decide(
    isMe = message.isMe,
    addressBlocked = !message.isMe && isAddressBlocked(address),
    body = message.content.body,
    keywords = settings.blockedKeywords
)
```

Then:

- Keyword rows: in the `put(...)` block per part, when
  `decision == BLOCKED_KEYWORD` also
  `put("deleted_at", message.timestamp)` and
  `put("blocked_reason", TrashReason.BLOCKED_KEYWORD)` (mirrors
  `receiveBlockedMessage`; folder listing keys off `blocked_reason != ''`).
- Blocked number: after inserts, mirror `receiveSpamMessage`:
  `UPDATE conversations SET unread_count=0, blocked=1, blocked_at=CASE WHEN blocked_at>0 THEN blocked_at ELSE ? END WHERE id=?`
  and skip the unread increment below.
- Unread: only increment when
  `MmsBlockRouting.shouldCountUnread(decision)` (add to the existing
  `countsAsNewUnread(...)` condition).
- Unarchive: skip `unarchiveForInbound(cid)` unless `DELIVER`.
- Notify: only `imported.add(...)` when
  `MmsBlockRouting.shouldNotify(decision)` — that list is what
  `importDownloadedMms` returns and `MmsDownloadReceiver` notifies from,
  so excluding blocked rows there is the no-notification half. No
  receiver change needed.

Group MMS: `address` here is the sender, which matches the SMS rule
(sender blocked ⇒ diverted). Provider-thread routing (`cid`) is unchanged.

## P10 — L3-15 mark-unread count restore (Repository.setReadSuspend)

Current: `unread_count = if (read) 0 else 1`. Remember the count at
mark-read time (in-memory; a process death falls back to 1, same as
today):

```kotlin
private val unreadBeforeRead = java.util.concurrent.ConcurrentHashMap<Long, Int>()

fun setReadSuspend(conversationId: Long, read: Boolean) {
    val dbw = db.writableDatabase
    if (read) {
        dbw.rawQuery("SELECT unread_count FROM conversations WHERE id=?", arrayOf(conversationId.toString())).use { c ->
            if (c.moveToFirst() && c.getInt(0) > 0) unreadBeforeRead[conversationId] = c.getInt(0)
        }
        dbw.execSQL("UPDATE conversations SET unread_count=0 WHERE id=?", arrayOf(conversationId))
    } else {
        val restored = UnreadCountRestore.restoredCount(unreadBeforeRead.remove(conversationId) ?: 0)
        dbw.execSQL("UPDATE conversations SET unread_count=? WHERE id=?", arrayOf(restored, conversationId))
    }
    notifyChanged()
}
```

Limitation to note in the PR: direct `unread_count=0` writes elsewhere
(mark-all-read, opening a chat) bypass the remembered count, so undo only
restores across the `setReadSuspend` path — which is the swipe
mark-read/unread toggle this item is about.

## Verification (integrator)

```bash
./gradlew testDebugUnitTest --tests "com.anindra.messages.ui.Lane3UxMessagingTest" \
  --tests "com.anindra.messages.data.ReactionFallbackTest" \
  --tests "com.anindra.messages.data.MessageSearchTest" \
  --tests "com.anindra.messages.i18n.TranslationParityTest"
bash scripts/test-audit-lane3-ux.sh   # on emulator-5558 (or -5557)
```

Red/green for the script: on a build without P5/P6 the scheduled-edit and
OTP sections fail and the draft section loses the draft; with them, all
pass. Break-the-fix check per repo rules: revert P6's LaunchedEffect,
rebuild, reinstall, rerun — section 1 must go red again.
