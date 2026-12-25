#!/usr/bin/env python3
"""Decides whether a push to main goes to Google Play, and writes its "What's new".

The notes are the subjects of the commits since the last release that reached Play, oldest
first. Commits users won't notice are left out: those with an AGENTS.md prefix, and those that
touch only Markdown or the repository's own dotfiles. With nothing to say, nothing is uploaded,
and those commits' versionCodes are simply never on Play.

A GitHub release that reached Play carries a MARKER file, added by release.yml after the
upload, so a failed or skipped upload leaves its commits for the next one. Likewise,
LISTING_MARKER tracks the last release whose app/src/main/play/ listing was synced.

Usage: play_release_notes.py <output directory>
Writes whatsnew-en-US there, and `upload=true|false` plus `publish_listing=true|false`
to $GITHUB_OUTPUT. Needs gh, GH_TOKEN and GH_REPO, and a complete clone. FORCE=true
uploads both with nothing new.
"""

import json
import os
import re
import subprocess
import sys
from pathlib import Path

MARKER = "on-google-play.txt"
LISTING_MARKER = "play-listing-synced.txt"
LISTING_PREFIX = "app/src/main/play/"
MAX_CHARACTERS = 500  # Play's limit for each language.
UNNOTICED = re.compile(r"^(ci|docs|todo|internal|refactor|tests?):", re.IGNORECASE)
NOTHING_NEW = "Fixes and improvements"


def is_housekeeping(paths):
    """True if a commit changed only Markdown and files or folders starting with a dot."""
    return all(path.endswith(".md") or path.startswith(".") for path in paths)


def worth_saying(commits):
    """The subjects users would care about, once each. `commits` are (subject, paths), oldest first."""
    subjects = [subject for subject, paths in commits if not UNNOTICED.match(subject) and not is_housekeeping(paths)]
    return list(dict.fromkeys(subjects))


def listing_changed(commits):
    """True if any commit touched Play Store listing metadata or graphics."""
    return any(path.startswith(LISTING_PREFIX) for _, paths in commits for path in paths)


def format_notes(subjects):
    """A bulleted list that fits Play's limit, saying so with "…" when later ones were cut."""
    lines = [f"• {subject}" for subject in subjects]
    text = "\n".join(lines)
    if len(text) <= MAX_CHARACTERS:
        return text
    while len(lines) > 1:
        lines.pop()
        text = "\n".join(lines) + "\n…"
        if len(text) <= MAX_CHARACTERS:
            return text
    return lines[0][: MAX_CHARACTERS - 1] + "…"


def last_on_play(releases, marker=MARKER):
    """The versionCode of the newest release carrying `marker`, or 0."""
    return max(
        (
            int(release["tag_name"][1:])
            for release in releases
            if re.fullmatch(r"v\d+", release["tag_name"])
            and any(asset["name"] == marker for asset in release["assets"])
        ),
        default=0,
    )


def run(*command):
    return subprocess.run(command, check=True, capture_output=True, text=True).stdout


def releases():
    repo = os.environ["GH_REPO"]
    pages = json.loads(run("gh", "api", "--paginate", "--slurp", f"repos/{repo}/releases?per_page=100"))
    return [release for page in pages for release in page]


def commits_since(code):
    span = f"v{code}..HEAD" if code else "HEAD"
    found = []
    for sha in run("git", "rev-list", "--reverse", span).split():
        subject = run("git", "log", "-1", "--format=%s", sha).strip()
        paths = run("git", "show", "--format=", "--name-only", sha).split("\n")
        found.append((subject, [path for path in paths if path]))
    return found


def main():
    folder = Path(sys.argv[1])
    code = int(run("git", "rev-list", "--count", "HEAD"))
    print(f"play_release_notes: started for versionCode {code}")
    published = releases()
    last = last_on_play(published)
    last_listing = last_on_play(published, LISTING_MARKER)
    newest = max((int(r["tag_name"][1:]) for r in published if re.fullmatch(r"v\d+", r["tag_name"])), default=0)
    force = os.environ.get("FORCE") == "true"
    if newest > code:
        print(f"versionCode {newest} is already out, so this is an old run: not uploading.")
        upload = False
        publish_listing = False
    else:
        if last >= code:
            print(f"Google Play already has versionCode {last}: not uploading.")
            upload = False
        else:
            subjects = worth_saying(commits_since(last))
            upload = bool(subjects) or force
            if upload:
                folder.mkdir(parents=True, exist_ok=True)
                notes = format_notes(subjects or [NOTHING_NEW])
                (folder / "whatsnew-en-US").write_text(notes, encoding="utf-8")
                print(notes)
            else:
                print(f"Nothing users would notice since versionCode {last}: not uploading.")
        if force:
            publish_listing = True
        elif last_listing >= code:
            publish_listing = False
        else:
            publish_listing = listing_changed(commits_since(last_listing))
    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
        output.write(f"upload={'true' if upload else 'false'}\n")
        output.write(f"publish_listing={'true' if publish_listing else 'false'}\n")
    print("play_release_notes: ended")


if __name__ == "__main__":
    try:
        main()
    except subprocess.CalledProcessError as e:
        sys.exit(f"play_release_notes: {e.cmd[0]} failed ({e.returncode}): {e.stderr}")
