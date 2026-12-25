#!/usr/bin/env python3
"""Runs scripts/setup-tv.sh against a stand-in for adb that records what the TV was asked to do.

Standard library only. Run it directly: python3 scripts/setup_tv_test.py
"""

import json
import os
import shlex
import subprocess
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parent / "setup-tv.sh"
SERVICE = "tv.tellypad.debug/tv.tellypad.apps.ButtonService"

FAKE_ADB = r'''#!/usr/bin/env python3
import json, os, shlex, sys
state = json.load(open(os.environ["STATE"]))
args = sys.argv[1:]
if args[0] == "connect":
    print("connected to " + args[1] if state["reachable"] else "failed to connect to " + args[1])
    sys.exit(0)
args = args[2:]
# As adb does: the words are joined, and the TV's shell splits them again.
words = shlex.split(" ".join(args[1:])) if args[0] == "shell" else args
state["calls"].append(words)
status = 0
if words[:2] == ["getprop", "ro.build.version.sdk"]:
    print(state["sdk"])
elif words[:3] == ["settings", "get", "secure"]:
    print(state["services"] + "\r")
elif words[:4] == ["settings", "put", "secure", "enabled_accessibility_services"]:
    state["services"] = words[4]
elif "/sdcard/Android/data/" in " ".join(args[1:]):
    import subprocess
    app_dir = os.environ["APP_DIR"]
    os.makedirs(app_dir, exist_ok=True)
    cmd = " ".join(args[1:]).replace("/sdcard", app_dir)
    proc = subprocess.run(["sh", "-c", cmd], stdin=sys.stdin, capture_output=True, text=True)
    if proc.stdout:
        sys.stdout.write(proc.stdout)
    if proc.stderr:
        sys.stderr.write(proc.stderr)
    if proc.returncode != 0:
        json.dump(state, open(os.environ["STATE"], "w"))
        sys.exit(proc.returncode)
for refused in state["refused"]:
    if refused in words:
        print("java.lang.SecurityException: no")
json.dump(state, open(os.environ["STATE"], "w"))
'''


class SetupTvTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.folder = Path(temporary.name)
        adb = self.folder / "adb"
        adb.write_text(FAKE_ADB)
        adb.chmod(0o755)
        run_as = self.folder / "run-as"
        run_as.write_text("#!/bin/sh\nshift\nexec \"$@\"\n")
        run_as.chmod(0o755)
        self.app_dir = self.folder / "app_data"
        self.apk = self.folder / "app.apk"
        self.apk.write_text("apk")

    def run_script(self, *arguments, services="null", sdk="34", reachable=True, refused=()):
        state = self.folder / "state.json"
        state.write_text(json.dumps({"services": services, "sdk": sdk, "reachable": reachable, "refused": list(refused), "calls": []}))
        path = f"{self.folder}{os.pathsep}{os.environ['PATH']}"
        result = subprocess.run(
            ["bash", str(SCRIPT), *(arguments or ("192.0.2.10:40123", str(self.apk)))],
            env={**os.environ, "PATH": path, "STATE": str(state), "APP_DIR": str(self.app_dir)}, capture_output=True, text=True,
        )
        return result, json.loads(state.read_text())

    def test_installs_allows_and_opens(self):
        result, state = self.run_script()
        self.assertEqual(result.returncode, 0, result.stderr)
        calls = state["calls"]
        self.assertEqual(calls[0], ["install", "-r", str(self.apk)])
        self.assertIn(["cmd", "notification", "allow_listener", "tv.tellypad.debug/tv.tellypad.apps.PlaybackListener"], calls)
        self.assertIn(["cmd", "package", "compile", "-m", "speed", "-f", "tv.tellypad.debug"], calls)
        self.assertIn(["settings", "put", "secure", "accessibility_enabled", "1"], calls)
        self.assertIn(["pm", "grant", "tv.tellypad.debug", "android.permission.READ_TV_LISTINGS"], calls)
        self.assertIn(["pm", "grant", "tv.tellypad.debug", "android.permission.WRITE_SECURE_SETTINGS"], calls)
        self.assertEqual(state["services"], SERVICE)
        self.assertEqual(calls[-1][:2], ["am", "start"])

    def test_succeeds_when_optional_write_secure_settings_is_refused(self):
        result, state = self.run_script(refused=["android.permission.WRITE_SECURE_SETTINGS"])
        self.assertEqual(result.returncode, 0, result.stderr + result.stdout)
        self.assertIn("Couldn't allow direct Remotes & Accessories shortcut (optional)", result.stdout)
        self.assertEqual(state["calls"][-1][:2], ["am", "start"])

    def test_keeps_other_accessibility_services(self):
        other = "com.example.reader/com.example.reader.Service$Main"
        _, state = self.run_script(services=other)
        self.assertEqual(state["services"], f"{other}:{SERVICE}")

    def test_running_it_again_changes_nothing(self):
        both = f"com.example.reader/.Service:{SERVICE}"
        result, state = self.run_script(services=both)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(state["services"], both)

    def test_android_12_has_no_restricted_settings(self):
        result, state = self.run_script(sdk="31", refused=["ACCESS_RESTRICTED_SETTINGS"])
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertFalse([call for call in state["calls"] if "ACCESS_RESTRICTED_SETTINGS" in call])

    def test_says_why_restricted_settings_stayed(self):
        result, _ = self.run_script(refused=["ACCESS_RESTRICTED_SETTINGS"])
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("SecurityException", result.stdout)

    def test_never_replaces_services_it_could_not_read(self):
        result, state = self.run_script(refused=["get"])
        self.assertNotEqual(result.returncode, 0)
        self.assertFalse([call for call in state["calls"] if "put" in call])

    def test_says_what_was_refused_but_still_opens_tellypad(self):
        result, state = self.run_script(refused=["allow_listener"])
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Couldn't allow notification access", result.stdout)
        self.assertEqual(state["calls"][-1][:2], ["am", "start"])

    def test_explains_pairing_when_it_cannot_connect(self):
        result, state = self.run_script(reachable=False)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("adb pair", result.stderr)
        self.assertEqual(state["calls"], [])

    def test_stops_before_touching_the_tv_when_the_apk_is_missing(self):
        result, state = self.run_script("192.0.2.10", str(self.folder / "missing.apk"))
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(state["calls"], [])

    def test_copies_settings_config_when_passed(self):
        cfg = self.folder / "tellypad-settings.json"
        payload = '{"version":1,"tmdbKey":"k123"}\n'
        cfg.write_text(payload)
        result, _ = self.run_script("--config", str(cfg), "192.0.2.10", str(self.apk))
        self.assertEqual(result.returncode, 0, result.stderr + result.stdout)
        staged = self.app_dir / "Android" / "data" / "tv.tellypad.debug" / "files" / "pending-settings.json"
        self.assertTrue(staged.is_file(), "expected external files/pending-settings.json to be written")
        self.assertEqual(staged.read_text(), payload)
        self.assertIn("Copied settings", result.stdout)

    def test_stops_before_touching_the_tv_when_config_is_missing(self):
        result, state = self.run_script("--config", str(self.folder / "missing.json"), "192.0.2.10", str(self.apk))
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(state["calls"], [])


if __name__ == "__main__":
    unittest.main()
