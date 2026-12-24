#!/usr/bin/env python3
"""Unit tests for scripts/main_ci_alert.py."""

from __future__ import annotations

import json
import subprocess
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import main_ci_alert  # noqa: E402


def _ok(stdout: str = "") -> subprocess.CompletedProcess:
    return subprocess.CompletedProcess(args=[], returncode=0, stdout=stdout, stderr="")


def _err(stderr: str = "boom") -> subprocess.CompletedProcess:
    return subprocess.CompletedProcess(args=[], returncode=1, stdout="", stderr=stderr)


class MainCiAlertTest(unittest.TestCase):
    def test_failure_opens_new_issue_with_failed_jobs(self) -> None:
        calls: list[list[str]] = []

        def fake_run(cmd: list[str]) -> subprocess.CompletedProcess:
            calls.append(cmd)
            if cmd[:2] == ["gh", "api"] and "git/ref/heads/main" in cmd[2]:
                return _ok("abcdef1234567890\n")
            if cmd[:2] == ["gh", "api"] and "/jobs" in cmd[2]:
                return _ok("Build and unit test\nBuild the release AAB\n")
            if cmd[:3] == ["gh", "issue", "list"]:
                return _ok("[]")
            if cmd[:3] == ["gh", "label", "create"]:
                return _ok()
            if cmd[:3] == ["gh", "issue", "create"]:
                return _ok("https://github.com/mikelward/stopdash/issues/999\n")
            raise AssertionError(f"unexpected command: {cmd}")

        action = main_ci_alert.handle_workflow_run(
            repo="mikelward/stopdash",
            workflow_name="ci",
            trigger_event="push",
            head_branch="main",
            conclusion="failure",
            run_id="12345",
            run_url="https://github.com/mikelward/stopdash/actions/runs/12345",
            head_sha="abcdef1234567890",
            run=fake_run,
        )
        self.assertEqual(action, "opened")
        create_cmd = [c for c in calls if c[:3] == ["gh", "issue", "create"]][0]
        self.assertEqual(create_cmd[create_cmd.index("--assignee") + 1], "mikelward")
        body = create_cmd[create_cmd.index("--body") + 1]
        self.assertIn("abcdef1", body)
        self.assertIn("- Build and unit test", body)
        self.assertIn("- Build the release AAB", body)
        self.assertIn("https://github.com/mikelward/stopdash/actions/runs/12345", body)

    def test_failure_comments_when_issue_already_open(self) -> None:
        calls: list[list[str]] = []

        def fake_run(cmd: list[str]) -> subprocess.CompletedProcess:
            calls.append(cmd)
            if cmd[:2] == ["gh", "api"] and "git/ref/heads/main" in cmd[2]:
                return _ok("111222333444\n")
            if cmd[:2] == ["gh", "api"] and "/jobs" in cmd[2]:
                return _ok("Build and unit test\n")
            if cmd[:3] == ["gh", "issue", "list"]:
                return _ok(json.dumps([{"number": 42}]))
            if cmd[:3] == ["gh", "issue", "comment"]:
                return _ok()
            raise AssertionError(f"unexpected command: {cmd}")

        action = main_ci_alert.handle_workflow_run(
            repo="mikelward/stopdash",
            workflow_name="ci",
            trigger_event="push",
            head_branch="main",
            conclusion="failure",
            run_id="12346",
            run_url="https://github.com/mikelward/stopdash/actions/runs/12346",
            head_sha="111222333444",
            run=fake_run,
        )
        self.assertEqual(action, "commented")
        comment_cmd = [c for c in calls if c[:3] == ["gh", "issue", "comment"]][0]
        self.assertEqual(comment_cmd[3], "42")

    def test_failure_still_alerts_when_jobs_api_fails(self) -> None:
        calls: list[list[str]] = []

        def fake_run(cmd: list[str]) -> subprocess.CompletedProcess:
            calls.append(cmd)
            if cmd[:2] == ["gh", "api"] and "git/ref/heads/main" in cmd[2]:
                return _ok("deadbeef0000\n")
            if cmd[:2] == ["gh", "api"] and "/jobs" in cmd[2]:
                return _err("HTTP 502")
            if cmd[:3] == ["gh", "issue", "list"]:
                return _ok("[]")
            if cmd[:3] == ["gh", "label", "create"]:
                return _ok()
            if cmd[:3] == ["gh", "issue", "create"]:
                return _ok("https://github.com/mikelward/stopdash/issues/1000\n")
            raise AssertionError(f"unexpected command: {cmd}")

        action = main_ci_alert.handle_workflow_run(
            repo="mikelward/stopdash",
            workflow_name="ci",
            trigger_event="push",
            head_branch="main",
            conclusion="failure",
            run_id="12347",
            run_url="https://github.com/mikelward/stopdash/actions/runs/12347",
            head_sha="deadbeef0000",
            run=fake_run,
        )
        self.assertEqual(action, "opened")
        create_cmd = [c for c in calls if c[:3] == ["gh", "issue", "create"]][0]
        body = create_cmd[create_cmd.index("--body") + 1]
        self.assertIn("unavailable", body)

    def test_success_closes_open_issue(self) -> None:
        calls: list[list[str]] = []

        def fake_run(cmd: list[str]) -> subprocess.CompletedProcess:
            calls.append(cmd)
            if cmd[:2] == ["gh", "api"] and "git/ref/heads/main" in cmd[2]:
                return _ok("999888777666\n")
            if cmd[:3] == ["gh", "issue", "list"]:
                return _ok(json.dumps([{"number": 42}]))
            if cmd[:3] == ["gh", "issue", "close"]:
                return _ok()
            raise AssertionError(f"unexpected command: {cmd}")

        action = main_ci_alert.handle_workflow_run(
            repo="mikelward/stopdash",
            workflow_name="ci",
            trigger_event="push",
            head_branch="main",
            conclusion="success",
            run_id="12348",
            run_url="https://github.com/mikelward/stopdash/actions/runs/12348",
            head_sha="999888777666",
            run=fake_run,
        )
        self.assertEqual(action, "closed")
        close_cmd = [c for c in calls if c[:3] == ["gh", "issue", "close"]][0]
        self.assertEqual(close_cmd[3], "42")
        self.assertIn("green again", close_cmd[close_cmd.index("--comment") + 1])

    def test_success_without_open_issue_is_noop(self) -> None:
        def fake_run(cmd: list[str]) -> subprocess.CompletedProcess:
            if cmd[:2] == ["gh", "api"] and "git/ref/heads/main" in cmd[2]:
                return _ok("999888777666\n")
            if cmd[:3] == ["gh", "issue", "list"]:
                return _ok("[]")
            raise AssertionError(f"unexpected command: {cmd}")

        action = main_ci_alert.handle_workflow_run(
            repo="mikelward/stopdash",
            workflow_name="ci",
            trigger_event="push",
            head_branch="main",
            conclusion="success",
            run_id="12349",
            run_url="https://github.com/mikelward/stopdash/actions/runs/12349",
            head_sha="999888777666",
            run=fake_run,
        )
        self.assertEqual(action, "noop")

    def test_superseded_runs_are_ignored(self) -> None:
        def fake_run(cmd: list[str]) -> subprocess.CompletedProcess:
            if cmd[:2] == ["gh", "api"] and "git/ref/heads/main" in cmd[2]:
                return _ok("newer_sha_on_main\n")
            raise AssertionError(f"superseded run should not touch issues: {cmd}")

        for conclusion in ("failure", "success"):
            action = main_ci_alert.handle_workflow_run(
                repo="mikelward/stopdash",
                workflow_name="ci",
                trigger_event="push",
                head_branch="main",
                conclusion=conclusion,
                run_id="12350",
                run_url="https://github.com/mikelward/stopdash/actions/runs/12350",
                head_sha="older_sha_on_main",
                run=fake_run,
            )
            self.assertEqual(action, "stale")

    def test_success_refuses_close_when_main_sha_unavailable(self) -> None:
        def fake_run(cmd: list[str]) -> subprocess.CompletedProcess:
            if cmd[:2] == ["gh", "api"] and "git/ref/heads/main" in cmd[2]:
                return _err("HTTP 502")
            raise AssertionError(f"should not close issue without verified main SHA: {cmd}")

        action = main_ci_alert.handle_workflow_run(
            repo="mikelward/stopdash",
            workflow_name="ci",
            trigger_event="push",
            head_branch="main",
            conclusion="success",
            run_id="12351",
            run_url="https://github.com/mikelward/stopdash/actions/runs/12351",
            head_sha="999888777666",
            run=fake_run,
        )
        self.assertEqual(action, "stale")

    def test_ignores_pr_events_non_main_and_cancelled(self) -> None:
        def fail_if_called(cmd: list[str]) -> subprocess.CompletedProcess:
            raise AssertionError(f"should not call gh: {cmd}")

        for kwargs in [
            {"trigger_event": "pull_request_target", "head_branch": "main", "conclusion": "failure"},
            {"trigger_event": "push", "head_branch": "feature", "conclusion": "failure"},
            {"trigger_event": "push", "head_branch": "main", "conclusion": "cancelled"},
        ]:
            action = main_ci_alert.handle_workflow_run(
                repo="mikelward/stopdash",
                workflow_name="ci",
                run_id="1",
                run_url="https://example.com/run/1",
                head_sha="1234567",
                run=fail_if_called,
                **kwargs,
            )
            self.assertEqual(action, "ignored")


if __name__ == "__main__":
    unittest.main()
