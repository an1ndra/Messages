# Privacy Policy — Messages

Messages (`com.anindra.messages`) is an offline SMS/MMS app for Android.
This policy describes the data the app accesses, why, and where it goes.
It goes nowhere else.

## Summary

- **All processing is on-device.** Messages are stored in a local database
  on this device (and, when Messages is the default SMS app, in Android's
  system SMS provider, also on this device).
- **No collection, no sharing, no sale.** The app has no accounts, no ads,
  no analytics, no trackers, and no developer-operated server. Nothing is
  collected by the developer, shared with third parties, or sold.
- **No network permission.** The manifest declares no `INTERNET`
  permission and removes `ACCESS_NETWORK_STATE` (see "Verifying the
  no-network claim" below). A message leaves the device only through your
  carrier's SMS/MMS network, exactly like any other text — and a location
  you share leaves only as the text of the message you chose to send.

## Data the app accesses

| Data | Why | Where it stays |
|---|---|---|
| SMS/MMS content (senders, recipients, bodies, attachments, timestamps, delivery state) | To provide the messaging service: list, read, send, and receive messages | On-device database / system SMS provider. Sent to the recipient only via your carrier when you send |
| Contacts (display name and phone number) | To label conversations, offer pickers, and address new messages | Read live from the Android contacts provider; not copied into a developer service. A default-off opt-in for work-profile (enterprise) contacts is specified in `audit-fixes/lane-7-integrator.md` (L7-08, awaiting maintainer confirm) |
| SIM / subscription info (slot, carrier/display name) | To let you choose and label the SIM a message is sent from | On-device; read only when you open a SIM picker or label a send |
| Coarse location (last known fix) | Only when you tap "Use my location" in the location-share dialog | Put into an editable `geo:` link in the dialog; sent only if you press Send, as message text. Coordinates are rounded to 5 decimal places (~1.1 m) and the dialog warns that the recipient can see it — edit the field first if you want only a rough area |
| Microphone audio | Only while you hold the mic button to record a voice note | Recorded to a local file and sent as an MMS attachment; saved copies go to the folder you choose |
| Photos, videos, files you attach | MMS attachments you pick yourself | Sent via your carrier as part of the message you compose |
| Photos, videos, audio, files you explicitly save | "Save" actions write to `Pictures/Messages`, `Movies/Messages`, `Music/Messages`, or `Downloads/Messages` via MediaStore | Only the item you tapped Save on |
| Drafts, settings, blocked numbers/keywords, scheduled messages | App behaviour you configure | App-private storage on this device (`allowBackup="false"` — Android never cloud-backs this up) |
| Backup files | Only when you export a backup yourself, to a file you choose (PIN encryption is offered) | That file only; never uploaded |

Location sharing details: the app requests **coarse** location only, only
on demand, and only reads the last known fix already held by the device —
it does not start GPS tracking, poll location in the background, or keep a
location history. The editable dialog is the safeguard: nothing is sent
that you did not see and confirm.

## Permissions and their purposes

| Permission | Purpose |
|---|---|
| `SEND_SMS` | Send SMS you compose, when Messages is the default SMS app |
| `RECEIVE_SMS` | Receive incoming SMS (`SMS_DELIVER`) |
| `READ_SMS` | Read message history so threads can be listed in full |
| `WRITE_SMS` | Persist delivered SMS to the system provider as the default handler |
| `RECEIVE_MMS`, `RECEIVE_WAP_PUSH` | Receive MMS via the platform MMS service / WAP push |
| `READ_CONTACTS` | Contact names for conversations and pickers |
| `ACCESS_COARSE_LOCATION` | The on-demand "Use my location" fill described above. Precise/fine location is not used by the code |
| `POST_NOTIFICATIONS` | Notify you about incoming messages |
| `RECORD_AUDIO` | Record a voice note while you hold the mic; requested at that press, not at launch |
| `READ_PHONE_STATE` | SIM names/slots for the SIM picker. Should be requested only from that picker (see integrator note) — the app degrades gracefully without it, showing no SIMs |
| `WAKE_LOCK` | Briefly wake the CPU to store an incoming message or fire a scheduled send |
| `RECEIVE_BOOT_COMPLETED` | Re-arm scheduled messages after a reboot or app update |
| `USE_FULL_SCREEN_INTENT` | Wake the screen for an incoming message while locked (default-SMS-handler entitlement) |

Permissions a previous manifest declared but **no code path used** have
been removed: `ACCESS_FINE_LOCATION` (only coarse location is ever
requested), `USE_EXACT_ALARM` (restricted to alarm-clock apps), and the
pre-Android-10 `WRITE_EXTERNAL_STORAGE` (`maxSdkVersion="28"`; the app's
minimum SDK is 29 and saves go through MediaStore). `SCHEDULE_EXACT_ALARM`
remains declared - scheduled sends arm exact alarms with it, and fall
back to inexact alarms when the user has not granted it. No code path
reads fine location or writes raw external storage.

Every dangerous permission degrades gracefully: deny contacts, phone
state, notifications, microphone, or location and the affected feature
simply shows nothing / stays empty instead of crashing or nagging.

## Retention and deletion

- Trash and Spam & blocked items are auto-purged after a retention period
  (default 30 days, configurable in Settings, or retention can be turned
  off entirely). Keyword-blocked messages land in Spam & blocked, not
  Trash, and age out under the spam retention.
- You can permanently delete individual messages/conversations, empty
  Trash or Spam & blocked, and delete the whole message store from the
  app at any time.
- Drafts are held per conversation until you send or clear them.
- Uninstalling the app removes its private storage (database, settings,
  drafts). Entries written to Android's system SMS provider while
  Messages was the default handler are removed through Android's own
  message deletion / when another default SMS app takes over.
- Saved media in `Pictures/Messages` etc. is ordinary device storage,
  managed like any other file there.

## Verifying the no-network claim

You do not have to take this document's word for it:

1. **Installed-APK badging (strongest):** pull the installed APK and run
   `aapt2 dump badging base.apk | grep uses-permission`. There is no
   `INTERNET`, `ACCESS_NETWORK_STATE`, or `CHANGE_NETWORK_STATE` line.
   `scripts/test-no-network-permission.sh` automates this against the
   installed build.
2. **Source manifest:** `app/src/main/AndroidManifest.xml` declares no
   `INTERNET` permission and explicitly removes WorkManager's merged
   `ACCESS_NETWORK_STATE` (`tools:node="remove"`), and the application
   sets `android:allowBackup="false"`.
3. **Unit test:** `NoNetworkPermissionTest` pins the same absence in the
   merged manifest the build produces.

If a future build ever added a network permission, check (1) would fail
and the store listing would have to change first.

## Changes to this policy

The developer-operated surface is nil — there is no server to add
collection to 'later' — but if the permission set or data handling ever
changes, this file changes in the same commit, and the Play/F-Droid
listing is updated with it.

Questions go to the project repository's issue tracker.
