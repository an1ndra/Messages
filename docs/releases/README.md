# GitHub release notes

Every release has two notes files:

| Audience | File | Style |
|---|---|---|
| F-Droid / Play store | `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` | Short: ≤ 500 characters, ≤ 7 `•` bullets, no issue numbers |
| GitHub release | `docs/releases/v<versionName>.md` | Detailed: grouped sections, every user-visible change with issue and PR links |

## How GitHub notes are generated

1. An AI agent (OpenCode, using the `release-notes` skill/command) writes both files from the
   commits since the previous stable tag.
2. `docs/releases/v<versionName>.md` contains only the themed release notes, starting with
   `### New in <versionName>` (or `### Fixes since <versionName>`). Do **not** include the
   toolchain block, `**Full Changelog**` link, or VirusTotal report — the workflows add those.
3. The `Release` workflow requires this file at tag time. It composes the published GitHub
   body as: toolchain block + the `.md` notes + comparison link.
4. The `Sync GitHub release notes` workflow watches `docs/releases/v*.md`; when the file is
   edited after a release, it replaces only the notes section of the matching GitHub release
   (preserving toolchain, compare link and VirusTotal report). You can also run it manually
   with a tag input.

## Template

```markdown
### New in 1.0.39

#### Messages, gallery and search
- User-visible change ([#701](https://github.com/an1ndra/Messages/issues/701), [PR #703](https://github.com/an1ndra/Messages/pull/703)).
```

Include issue and PR links where applicable; GitHub auto-links plain `#NNN`, but explicit links
are preferred so issue and PR references are unambiguous.
