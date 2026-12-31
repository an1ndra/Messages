# Messages

[![VirusTotal](https://img.shields.io/endpoint?url=https://raw.githubusercontent.com/an1ndra/Messages/Develop/.github/virustotal.json&style=for-the-badge)](https://github.com/an1ndra/Messages/releases/latest)
[![Release](https://img.shields.io/github/v/release/an1ndra/Messages?label=Release&logo=github&style=for-the-badge)](https://github.com/an1ndra/Messages/releases/latest)
[![Downloads](https://img.shields.io/endpoint?url=https://raw.githubusercontent.com/an1ndra/Messages/Develop/.github/downloads.json&style=for-the-badge)](#download)
[![F-Droid](https://img.shields.io/endpoint?url=https://raw.githubusercontent.com/an1ndra/Messages/Develop/.github/fdroid.json&logo=fdroid&style=for-the-badge)](https://f-droid.org/en/packages/com.anindra.messages/)
[![License](https://img.shields.io/github/license/an1ndra/Messages?label=License&style=for-the-badge)](LICENSE)

Simple, private SMS messaging. Offline-first, no ads, no tracking.

Built with **Kotlin + Jetpack Compose + Material 3 (M3)**. No internet permission — everything is local SMS + local database.

## ⚠️ Keep Android Open — Important

> **Unless you oppose it, Google will lock down Android in 2027** — silencing independent
> developers, F-Droid, and open-source distribution worldwide, with no opt-out [keepandroidopen.org](https://keepandroidopen.org).

## Features

- **Real SMS + MMS**: Send/receive SMS with multi-SIM support; imports and displays MMS (text, photos and voice notes) from the system provider
- **Voice Messages**: An empty composer turns the send circle into a record button — hold it to record, slide to cancel, release to send as an MMS; received voice notes play back as a waveform in the bubble
- **Google Messages UI**: Material 3 design, dark/light themes, conversation avatars, animated message bubbles
- **Backup & Restore**: PIN-encrypted backup/restore with a chosen save location (including external SD cards)
- **Message Management**: Pin, archive, delete, block numbers, trash with 30-day auto-purge
- **Drafts**: Auto-save drafts, restore on conversation open
- **Scheduled Messages**: Long-press send to schedule messages with DatePicker + TimePicker
- **Quick Reply**: Reply directly from notifications
- **Message Lock**: Biometric-protect sensitive messages
- **OTP Highlighting**: One-time passwords automatically highlighted in blue
- **Contact Photos**: Loads real contact profile pictures
- **Delayed Sending**: Configurable delay before sending messages
- **Work Profile Contacts**: Search contacts in both the personal and work (managed) profile; work contacts are shown with a briefcase badge in the picker, home list, and chat header
- **Accessibility Mode**: TalkBack descriptions, high-contrast themes, larger text and touch targets, and reduced motion

## Screenshots

| Conversations | Advanced settings | Contact details | Reactions |
|---|---|---|---|
| <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/01-chats.png" alt="Conversations" width="160" height="356"> | <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/07-advanced.png" alt="Advanced settings" width="160" height="356"> | <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/05-contact.png" alt="Contact details" width="160" height="356"> | <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/03-reactions.png" alt="Reactions" width="160" height="356"> |

| Typing | Import messages | Settings | New chat |
|---|---|---|---|
| <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/02-replying.png" alt="Typing" width="160" height="356"> | <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/08-import.png" alt="Import messages" width="160" height="356"> | <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/06-themes.png" alt="Settings" width="160" height="356"> | <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/04-new-chat.png" alt="New chat" width="160" height="356"> |

## Download

### GitHub Releases
<a href="https://github.com/an1ndra/Messages/releases/latest"><img src="docs/get-it-on-github.png" alt="Get it on GitHub" height="80"></a>

Download the latest APK directly from [GitHub Releases](https://github.com/an1ndra/Messages/releases/latest) — no store account needed. Every release is scanned with VirusTotal (report posted on the release page).

### F-Droid
<a href="https://f-droid.org/en/packages/com.anindra.messages/"><img src="docs/get-it-on-fdroid.png" alt="Get it on F-Droid" height="80"></a>

F-Droid rebuilds the app from source, verifies the build reproduces the GitHub release APK, and publishes that same developer-signed APK — so F-Droid and GitHub builds share one signing key and are interchangeable.

## Requirements

- Android 10 (API 29) or higher
- SMS/MMS permissions (send, receive, read, MMS/WAP push)
- Contact permission (READ_CONTACTS)
- Notification permission (Android 13+), phone state (dual-SIM), and photo access (attachments)
- No internet permission

## Technical Details

- **Package**: `com.anindra.messages`
- **Min SDK**: 29 (Android 10)
- **Compile / Target SDK**: 36 (Android 16)
- **Database**: SQLite with Flow-based reactive queries
- **Architecture**: Single-Activity, manual `navRoute` state (no Navigation-Compose)

## License

This project is licensed under the GNU General Public License v3.0 - see the [LICENSE](LICENSE) file for details.

## Contributing

See [docs/Developer.md](docs/Developer.md) for development setup instructions.
