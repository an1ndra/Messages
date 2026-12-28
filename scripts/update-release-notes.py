#!/usr/bin/env python3
"""Replace the detailed notes block inside a published GitHub release body.

The Release workflow writes markers around the notes rendered from
docs/releases/v<version>.md. Later edits to that file should update only that
block, leaving the toolchain, comparison link and VirusTotal report intact.
"""
import argparse
import sys
from pathlib import Path

START = "<!-- release-notes:start -->"
END = "<!-- release-notes:end -->"


def render(body: str, notes: str) -> str:
    start = body.find(START)
    end = body.find(END)
    if start < 0 or end < 0 or end < start:
        raise ValueError(
            "release body has no release-notes markers; cannot sync notes safely"
        )
    block = f"{START}\n{notes.strip()}\n{END}"
    return body[:start] + block + body[end + len(END):]


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--body", required=True, help="current release body markdown")
    parser.add_argument("--notes", required=True, help="docs/releases/vX.Y.Z.md")
    parser.add_argument("--out", required=True, help="output markdown file")
    args = parser.parse_args()
    body_path, notes_path, out_path = Path(args.body), Path(args.notes), Path(args.out)
    try:
        new_body = render(body_path.read_text(encoding="utf-8"), notes_path.read_text(encoding="utf-8"))
    except Exception as exc:
        print(f"update-release-notes: {exc}", file=sys.stderr)
        return 1
    out_path.write_text(new_body, encoding="utf-8")
    return 0


if __name__ == "__main__":
    sys.exit(main())
