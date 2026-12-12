# Lane 8 integrator patches (not applied by Lane 8)

Lane 8 owns `sms/*` receivers/send support and `data/SimSelection.kt` /
`data/SimSwitcher.kt`. The items below touch files outside that ownership
(`MainActivity.kt`, `Repository.kt`, `ui/ChatScreen.kt`, `sms/MmsDownloader.kt`)
and are handed to the integrator / owning lane as exact patch specs.

## 1. MainActivity: no change required for the Boolean API (verified)

`SmsSender.send(...)` / `sendRaw(...)` / `sendMms(...)` keep their Boolean
signatures; every existing caller already checks the result:

- reaction fallback: `recipients.any { SmsSender.sendRaw(...) }`, toast on `!sent`
- text send: `results.none { it }` -> mark failed + `showSendFailed`
- retry/resend: `results.any { it }` -> `handedOff`, else mark failed
- forward: `handOff(...)` marks failed + notifies on `false`

Optional migration (not required): switch those call sites to
`SmsSender.sendChecked(...)` and match on `SendResult.Accepted` /
`SendResult.Rejected` to surface `Rejected.error` in Diagnostics. Lane 8's
owned callers (`ScheduledMessageSender.dispatch`, `QuickReplyReceiver`)
already use `sendChecked`.

While there, validate the persisted SIM at those sites the way
`QuickReplyReceiver` now does:

```kotlin
val subId = SimSelection.effectiveForContext(settings.simSubscriptionId, context)
```

instead of the raw `settings.simSubscriptionId`, for the send, resend,
forward and schedule paths.

## 2. Repository: durable send-retry counter (optional hardening)

Lane 8 implements the bounded transient retry with a SharedPreferences
counter in `sms/SendRecheckScheduler` (the `MmsPendingSends` disk-first
pattern). A sturdier version persists the count on the row:

- DB migration: add `messages.send_retry_count INTEGER NOT NULL DEFAULT 0`
  (bump the schema version next to the existing `messages` migrations).
- `Repository.incrementSendRetryCount(messageId): Int` and
  `Repository.resetSendRetryCount(messageId)` next to
  `markMessageStatusSuspend`.
- `SendRetryPolicy.shouldRetry(count)` already takes the attempt number, so
  `SmsStatusReceiver` / `SendRecheckWorker` swap the prefs reads for these
  two calls and `SendRecheckScheduler` keeps only the WorkManager arming.

Deferred as optional: the prefs counter is bounded by
`SendRetryPolicy.MAX_RETRIES` and survives process death; the column only
survives a full app-data clear, which also loses the `sending` row's context.

## 3. ChatScreen: composer segment counter (new UI — needs a strings pass)

Use the platform calculator the send path (`divideMessage`) uses, so the
counter and the wire agree:

```kotlin
val seg = remember(body) {
    android.telephony.SmsMessage.calculateLength(body, false)
}
// seg[0] = SMS segments, seg[1] = code units used in the last segment,
// seg[2] = code units remaining in the last segment, seg[3] = encoding
if (seg[0] > 1) SegmentCounter(segments = seg[0], remaining = seg[2])
```

Needs one new string (e.g. `chat_segment_counter`) in `values/` **and all 13
translated locales** (`TranslationParityTest` enforces parity; do not add it
to `values-night`/`values-v31`). Lane 8 added no strings.

## 4. Drafts / staged attachments: persistence wiring (verify, then patch)

`Repository.saveDraft(conversationId, draft)` already exists (conversations
`draft`/`draft_date` columns). Integrator to verify the composer actually
persists on every text change and restores on open:

- `ChatScreen` composer: `LaunchedEffect(text) { vm.saveDraft(conversationId, text) }`
  (debounced) and seed `text` from the conversation's stored draft instead
  of `""` on first composition.
- Staged attachments: copy picked media into app-private storage at stage
  time (not the transient picker/cache URI) and persist the staged list
  with the draft; a process death between staging and sending must not
  leave a bubble pointing at a dead URI. If a new column is needed, add it
  in the same migration as item 2.

## 5. MmsDownloader budget-clear (L8-08) — for Lane 4

In `MmsDownloader.onComplete`, the `SUCCEEDED` branch clears the attempt
budget (`budget.clear(key)`, `attempts.remove(key)`) **before**
`storeRetrieved(...)` confirms the message is readable. If storing then
fails, the announcement stays pending but its spent budget was already
reset, so the retry accounting no longer reflects the attempts made.
Lane 4 (owner of `MmsDownloader.kt`) to move the clear to after a
successful `storeRetrieved`, and `refund`/keep the budget on the
store-failure path — mirroring the `WAIT_FOR_DATA` branch, which refunds
and arms `MmsRecheckScheduler`. Lane 8 did not touch this file.
