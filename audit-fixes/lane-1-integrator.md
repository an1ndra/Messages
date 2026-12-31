# Lane 1 (No-Internet Integrity) — integrator patch notes

Findings L1-01..L1-08. Lane 1 edited only its owned files; the snippets below
are for files owned by other lanes / god files. Apply verbatim where shown,
then re-run the Lane 1 tests (`Lane1MmsReportTextTest`,
`Lane1DiagnosticsScrubTest`, `Lane1NoNetworkIntegrityTest`,
`NoNetworkPermissionTest`).

Existing-test expectation updates required by the masking (Lane 1 may not edit
other existing tests):

- `mms/src/test/.../spi/SendPduFactsTest.kt:146` —
  `assertEquals("+15551230000/TYPE=PLMN", fields["to"])` →
  `assertEquals("+***0000/TYPE=PLMN", fields["to"])`.
- `mms/src/test/.../debug/MmsDebugRecorderTest.kt:95` —
  `location=http://mmsc.test/mms?x=1` → `location=http://mmsc.test/***`
  (only if patch 1 below is applied; via the logcat mirror it is already masked).
- `mms/src/test/.../debug/MmsDebugRecorderTest.kt:151` —
  `to=+15551230000/TYPE=PLMN` → `to=+***0000/TYPE=PLMN`.
- `mms/src/test/.../MmsFacadeTest.kt:185` —
  `contains("to=+15551230000/TYPE=PLMN")` → `contains("to=+***0000/TYPE=PLMN")`.

## 1. L1-01 — recorder masks standalone (defence in depth)

Prod path today: `LogcatMmsDiagnostics` masks `apnResolved`/`downloadRequested`
before delegating, so `MmsDebugRecorder` only ever stores masked text. But the
recorder used standalone (tests, any future direct wiring) still stored the raw
URL. Upstream Develop commit 4e058801 masked in the recorder too; apply the
same two lines so no wiring order can leak. Idempotent against the logcat
masking (`http://host/***` re-masks to itself).

File: `mms/src/main/java/com/anindra/messages/mms/debug/MmsDebugRecorder.kt`

Add import after line 6 (`import com.anindra.messages.mms.spi.SendPduFacts`):

```kotlin
import com.anindra.messages.mms.spi.MmsReportText
```

`apnResolved` (currently lines 118-130), old:

```kotlin
                details = mapOf(
                    "mmsc" to (mmsc ?: "-"),
                    "proxy" to (proxy ?: "-"),
                ),
```

new:

```kotlin
                details = mapOf(
                    "mmsc" to MmsReportText.maskedContentLocation(mmsc),
                    "proxy" to (proxy ?: "-"),
                ),
```

`downloadRequested` (currently lines 180-192), old:

```kotlin
                details = mapOf(
                    "row" to rowId.toString(),
                    "location" to (contentLocation?.takeIf { it.isNotBlank() } ?: "-"),
                    "attempt" to attempt.toString(),
                ),
```

new:

```kotlin
                details = mapOf(
                    "row" to rowId.toString(),
                    "location" to MmsReportText.maskedContentLocation(contentLocation),
                    "attempt" to attempt.toString(),
                ),
```

## 2. L1-01 — MmsDownloader explicit call-site mask

`MmsTrace` now scrubs every line at the recorder boundary, so this is already
covered; the explicit call-site mask (upstream 4e058801) keeps the line correct
even if a future caller logs it directly.

File: `app/src/main/java/com/anindra/messages/sms/MmsDownloader.kt`

Add import next to the other `com.anindra.messages.mms.*` imports:

```kotlin
import com.anindra.messages.mms.spi.MmsReportText
```

Old (lines 272-276):

```kotlin
            MmsTrace.i(
                TAG,
                "MMS download requested for $key from $location (attempt $made)" +
                    " into $destination"
            )
```

New:

```kotlin
            MmsTrace.i(
                TAG,
                "MMS download requested for $key" +
                    " from ${MmsReportText.maskedContentLocation(location)} (attempt $made)" +
                    " into $destination"
            )
```

## 3. L1-03 — Coil network pin-out in the build (Lane 11 owns build files)

Today `gradle/libs.versions.toml` declares only `coil-compose`
(`io.coil-kt.coil3:coil-compose:3.3.0`) and no `coil-network-*`/`okhttp` entry
exists in any build file — verified by `Lane1NoNetworkIntegrityTest`. Keep it
that way against transitive pull-in: in `app/build.gradle.kts`, replace

```kotlin
    implementation(libs.coil.compose)
```

with

```kotlin
    implementation(libs.coil.compose) {
        // No-network pin-out (Lane 1, L1-03): the app holds no INTERNET
        // permission, so Coil's network fetcher must not reach the classpath
        // even transitively. MessageImageFetcher also refuses http/https
        // models outright.
        exclude(group = "io.coil-kt.coil3", module = "coil-network-okhttp")
        exclude(group = "com.squareup.okhttp3", module = "okhttp")
    }
```

(If the installed Coil 3.3.0 POM has no such transitive edges, the excludes are
harmless no-ops and the test tripwire still guards future catalog edits.)
`MessagesApplication.newImageLoader` needs no change: it adds only
`MessageImageFetcher`, which now also hard-blocks http/https.

## 4. L1-06 — BubbleChatActivity exported (TRIAL, verify bubbles still open)

File: `app/src/main/AndroidManifest.xml` (lines 152-160). The activity has no
intent-filter, so `exported="true"` lets any app launch it explicitly by
component name. Bubbles are launched by the system through a PendingIntent the
app itself created, which works for non-exported activities — but this must be
verified on device (tap a bubble while the app is foregrounded and backgrounded)
before it sticks.

Old:

```xml
        <activity
            android:name=".BubbleChatActivity"
            android:allowEmbedded="true"
            android:excludeFromRecents="true"
            android:exported="true"
```

New:

```xml
        <activity
            android:name=".BubbleChatActivity"
            android:allowEmbedded="true"
            android:excludeFromRecents="true"
            android:exported="false"
```

If the bubble tap stops opening the conversation, revert this hunk only and
record why in the commit message; the exposure is then accepted, not fixed.

## 5. L1-07 — clipboard `EXTRA_IS_SENSITIVE` at copy sites

Android 13+ shows a clipboard preview/overlay for `setPrimaryClip`; marking
sensitive clips hides message text, numbers, URLs, diagnostics and crash
reports from that preview (and from IME clipboard history surfacing). Min SDK
29 ≥ API 26 where `ClipDescription.EXTRA_IS_SENSITIVE` exists. Pattern per
site: build the clip, set the extras, then set it.

### 5a. ChatScreen — copy selected message text

File: `app/src/main/java/com/anindra/messages/ui/ChatScreen.kt` (lines 1410-1414)

Old:

```kotlin
            val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText(context.getString(R.string.chat_messages_label), text))
```

New:

```kotlin
            val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val clip = android.content.ClipData.newPlainText(context.getString(R.string.chat_messages_label), text).apply {
                description.extras = android.os.PersistableBundle().apply {
                    putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
                }
            }
            cm.setPrimaryClip(clip)
```

### 5b. ChatScreen — copy link URL

File: same (lines 3327-3329)

Old:

```kotlin
                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                            as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText(context.getString(R.string.chat_link_label), url))
```

New:

```kotlin
                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                            as android.content.ClipboardManager
                    val clip = android.content.ClipData.newPlainText(context.getString(R.string.chat_link_label), url).apply {
                        description.extras = android.os.PersistableBundle().apply {
                            putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
                        }
                    }
                    cm.setPrimaryClip(clip)
```

### 5c. AdvancedSettingsScreen — copy diagnostics report

File: `app/src/main/java/com/anindra/messages/ui/AdvancedSettingsScreen.kt` (lines 424-427)

Old:

```kotlin
                val cm = context.getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(
                    ClipData.newPlainText(context.getString(R.string.diagnostics_clip_label), report)
                )
```

New:

```kotlin
                val cm = context.getSystemService(ClipboardManager::class.java)
                val clip = ClipData.newPlainText(context.getString(R.string.diagnostics_clip_label), report).apply {
                    description.extras = android.os.PersistableBundle().apply {
                        putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
                    }
                }
                cm?.setPrimaryClip(clip)
```

### 5d. LegacyAdvancedSettingsScreen — copy diagnostics report

File: `app/src/main/java/com/anindra/messages/ui/legacy/LegacyAdvancedSettingsScreen.kt` (lines 523-526) — same old/new shape as 5c (identical block).

### 5e. MainActivity — copy crash reports (god file)

File: `app/src/main/java/com/anindra/messages/MainActivity.kt` (lines 1438-1445)

Old:

```kotlin
            val cm = getApplication<Application>()
                .getSystemService(android.content.ClipboardManager::class.java)
            cm?.setPrimaryClip(
                android.content.ClipData.newPlainText(
                    getApplication<Application>().getString(R.string.crash_report_clip_label),
                    text
                )
            )
```

New:

```kotlin
            val cm = getApplication<Application>()
                .getSystemService(android.content.ClipboardManager::class.java)
            val clip = android.content.ClipData.newPlainText(
                getApplication<Application>().getString(R.string.crash_report_clip_label),
                text
            ).apply {
                description.extras = android.os.PersistableBundle().apply {
                    putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
                }
            }
            cm?.setPrimaryClip(clip)
```

### 5f. ContactDetailsScreen — copy number (USER'S DIRTY FILE, do not apply until owner lands it)

File: `app/src/main/java/com/anindra/messages/ui/ContactDetailsScreen.kt` (lines 112-115 at time of writing)

Old:

```kotlin
                clipboard?.setPrimaryClip(
                    ClipData.newPlainText(context.getString(R.string.icon_copy), number)
                )
```

New: same transformation as 5c (`val clip = ...apply { description.extras = ... }; clipboard?.setPrimaryClip(clip)`).

Note: sensitivity is a preview/IME-surfacing control only — it does not stop
the foreground app or the user from reading the clipboard. Do not oversell it.
