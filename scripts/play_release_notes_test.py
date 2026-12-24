#!/usr/bin/env python3
"""Tests play_release_notes.py, against a real Git repository and a stand-in for gh.

Standard library only. Run it directly: python3 scripts/play_release_notes_test.py
"""

import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.dont_write_bytecode = True
import play_release_notes as notes  # noqa: E402

SCRIPT = Path(__file__).resolve().parent / "play_release_notes.py"


class FormatTest(unittest.TestCase):
    def test_leaves_out_what_users_would_not_notice(self):
        commits = [
            ("Add search", ["app/a.kt"]),
            ("ci: Tidy", ["app/a.kt"]),
            ("Reword the plan", ["TODO.md", ".github/x.yml"]),
            ("Tidy the docs: everywhere", ["app/a.kt"]),
            ("Add search", ["app/b.kt"]),
        ]
        self.assertEqual(notes.worth_saying(commits), ["Add search", "Tidy the docs: everywhere"])

    def test_cuts_the_latest_to_fit(self):
        text = notes.format_notes([f"Change number {n} {'x' * 80}" for n in range(9)])
        self.assertLessEqual(len(text), 500)
        self.assertTrue(text.startswith("• Change number 0"))
        self.assertTrue(text.endswith("\n…"))

    def test_cuts_one_long_line(self):
        self.assertEqual(len(notes.format_notes(["x" * 900])), 500)


class ScriptTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.folder = Path(self.temporary.name)
        self.repo = self.folder / "repo"
        self.repo.mkdir()
        self.git("init", "-q")
        gh = self.folder / "gh"
        gh.write_text(f'#!/bin/sh\ncat "{self.folder}/releases.json"\n')
        gh.chmod(0o755)

    def git(self, *arguments):
        identity = ["-c", "user.name=Example", "-c", "user.email=example@example.com", "-c", "commit.gpgsign=false"]
        subprocess.run(["git", *identity, *arguments], cwd=self.repo, check=True, capture_output=True)

    def commit(self, subject, path="app.kt"):
        with open(self.repo / path, "a", encoding="utf-8") as f:
            f.write(subject + "\n")
        self.git("add", "-A")
        self.git("commit", "-q", "-m", subject)

    def run_script(self, on_play=(), not_on_play=(), newer=None, **environment):
        releases = [{"tag_name": f"v{n}", "assets": [{"name": notes.MARKER}]} for n in on_play]
        releases += [{"tag_name": f"v{n}", "assets": [{"name": "a.apk"}]} for n in not_on_play]
        if newer:
            releases.append({"tag_name": f"v{newer}", "assets": []})
        (self.folder / "releases.json").write_text(json.dumps([releases]))
        for n in (*on_play, *not_on_play):
            self.git("tag", "-f", f"v{n}", f"HEAD~{self.count() - n}")
        output = self.folder / "output"
        output.write_text("")
        subprocess.run(
            [sys.executable, str(SCRIPT), str(self.folder / "whatsnew")],
            cwd=self.repo,
            check=True,
            capture_output=True,
            env={**os.environ, "PATH": f"{self.folder}{os.pathsep}{os.environ['PATH']}", "GH_REPO": "example/example",
                 "GITHUB_OUTPUT": str(output), "FORCE": "", **environment},
        )
        written = self.folder / "whatsnew" / "whatsnew-en-US"
        return output.read_text().strip(), written.read_text(encoding="utf-8") if written.exists() else None

    def count(self):
        return int(subprocess.run(["git", "rev-list", "--count", "HEAD"], cwd=self.repo, check=True, capture_output=True).stdout)

    def test_starts_after_the_last_release_that_reached_play(self):
        for subject in ("Add one", "Add two", "Add three"):
            self.commit(subject)
        self.assertEqual(self.run_script(on_play=[1], not_on_play=[2]), ("upload=true", "• Add two\n• Add three"))

    def test_the_first_upload_covers_everything(self):
        self.commit("Add one")
        self.commit("Add two")
        self.assertEqual(self.run_script(), ("upload=true", "• Add one\n• Add two"))

    def test_uploads_nothing_when_there_is_nothing_to_say(self):
        self.commit("Add one")
        self.commit("docs: Explain", "README.md")
        self.assertEqual(self.run_script(on_play=[1]), ("upload=false", None))

    def test_a_manual_run_uploads_anyway(self):
        self.commit("Add one")
        self.commit("docs: Explain", "README.md")
        self.assertEqual(self.run_script(on_play=[1], FORCE="true"), ("upload=true", "• " + notes.NOTHING_NEW))

    def test_never_uploads_the_same_version_twice(self):
        self.commit("Add one")
        self.assertEqual(self.run_script(on_play=[1], FORCE="true"), ("upload=false", None))

    def test_never_uploads_an_older_version_than_the_newest_release(self):
        self.commit("Add one")
        self.commit("Add two")
        self.git("tag", "v2")
        self.git("reset", "-q", "--hard", "HEAD~1")
        self.assertEqual(self.run_script(not_on_play=[], newer=2), ("upload=false", None))


if __name__ == "__main__":
    unittest.main()
