#!/usr/bin/env python3
"""Open, update, or close a GitHub issue when CI on main fails or recovers.

Invoked by .github/workflows/main-ci-alert.yml on workflow_run completion.
Uses only the Python standard library and the `gh` CLI (authenticated via
GITHUB_TOKEN with `actions: read` and `issues: write`).
"""

from __future__ import annotations

import json
import os
import subprocess
import sys
from typing import Callable, Optional

LABEL = "ci-main-red"
LABEL_COLOR = "d93f0b"
LABEL_DESCRIPTION = "CI workflow failed on main"
ISSUE_TITLE = "CI failed on main"
ALLOWED_EVENTS = frozenset({"push", "workflow_dispatch"})

RunCmd = Callable[[list[str]], subprocess.CompletedProcess]


def _default_run(cmd: list[str]) -> subprocess.CompletedProcess:
    return subprocess.run(cmd, capture_output=True, text=True, check=False)


def _fetch_failed_jobs(repo: str, run_id: str, run: RunCmd) -> Optional[list[str]]:
    if not run_id:
        return None
    res = run(
        [
            "gh",
            "api",
            f"repos/{repo}/actions/runs/{run_id}/jobs",
            "--paginate",
            "--jq",
            '.jobs[] | select(.conclusion == "failure" or .conclusion == "timed_out") | .name',
        ]
    )
    if res.returncode != 0:
        print(
            f"main_ci_alert: warning: failed to query jobs for run {run_id}: {res.stderr.strip()}",
            file=sys.stderr,
        )
        return None
    return [line.strip() for line in res.stdout.splitlines() if line.strip()]


def _find_open_alert_issue(repo: str, run: RunCmd) -> Optional[int]:
    res = run(
        [
            "gh",
            "issue",
            "list",
            "--repo",
            repo,
            "--label",
            LABEL,
            "--state",
            "open",
            "--limit",
            "1",
            "--json",
            "number",
        ]
    )
    if res.returncode != 0:
        raise RuntimeError(f"failed to list open {LABEL} issues: {res.stderr.strip()}")
    issues = json.loads(res.stdout or "[]")
    if not issues:
        return None
    return int(issues[0]["number"])


def _ensure_label(repo: str, run: RunCmd) -> None:
    res = run(
        [
            "gh",
            "label",
            "create",
            LABEL,
            "--repo",
            repo,
            "--color",
            LABEL_COLOR,
            "--description",
            LABEL_DESCRIPTION,
            "--force",
        ]
    )
    if res.returncode != 0:
        raise RuntimeError(f"failed to ensure label {LABEL}: {res.stderr.strip()}")


def _format_failure_body(
    workflow_name: str,
    run_url: str,
    head_sha: str,
    trigger_event: str,
    failed_jobs: Optional[list[str]],
) -> str:
    short_sha = head_sha[:7] if head_sha else "unknown"
    lines = [
        f"Workflow **{workflow_name}** failed on `main` (`{short_sha}`, trigger: `{trigger_event}`).",
        "",
        f"Run: {run_url}",
    ]
    if failed_jobs is None:
        lines.extend(["", "Failed jobs: *(unavailable — see run link)*"])
    elif failed_jobs:
        lines.append("")
        lines.append("Failed jobs:")
        for job in failed_jobs:
            lines.append(f"- {job}")
    return "\n".join(lines) + "\n"


def _format_recovery_body(workflow_name: str, run_url: str, head_sha: str) -> str:
    short_sha = head_sha[:7] if head_sha else "unknown"
    return (
        f"Workflow **{workflow_name}** is green again on `main` (`{short_sha}`).\n\n"
        f"Run: {run_url}\n"
    )


def _fetch_main_head_sha(repo: str, run: RunCmd) -> Optional[str]:
    res = run(
        [
            "gh",
            "api",
            f"repos/{repo}/git/ref/heads/main",
            "--jq",
            ".object.sha",
        ]
    )
    if res.returncode != 0:
        print(
            f"main_ci_alert: warning: failed to query heads/main SHA: {res.stderr.strip()}",
            file=sys.stderr,
        )
        return None
    sha = res.stdout.strip()
    return sha or None


def handle_workflow_run(
    *,
    repo: str,
    workflow_name: str,
    trigger_event: str,
    head_branch: str,
    conclusion: str,
    run_id: str,
    run_url: str,
    head_sha: str,
    run: RunCmd = _default_run,
) -> str:
    """Process a completed workflow_run event and return the action taken."""
    if trigger_event not in ALLOWED_EVENTS or head_branch != "main":
        print(
            f"main_ci_alert: ignoring event={trigger_event!r} branch={head_branch!r}",
            file=sys.stderr,
        )
        return "ignored"

    if conclusion not in ("failure", "timed_out", "success"):
        print(f"main_ci_alert: ignoring conclusion={conclusion!r}", file=sys.stderr)
        return "ignored"

    main_sha = _fetch_main_head_sha(repo, run)
    if main_sha is not None and head_sha and head_sha != main_sha:
        print(
            f"main_ci_alert: ignoring superseded run ({head_sha[:7]} != main {main_sha[:7]})",
            file=sys.stderr,
        )
        return "stale"

    if conclusion in ("failure", "timed_out"):
        failed_jobs = _fetch_failed_jobs(repo, run_id, run)
        body = _format_failure_body(
            workflow_name=workflow_name,
            run_url=run_url,
            head_sha=head_sha,
            trigger_event=trigger_event,
            failed_jobs=failed_jobs,
        )
        open_number = _find_open_alert_issue(repo, run)
        if open_number is None:
            _ensure_label(repo, run)
            owner = repo.split("/", 1)[0]
            cmd = [
                "gh",
                "issue",
                "create",
                "--repo",
                repo,
                "--title",
                ISSUE_TITLE,
                "--label",
                LABEL,
                "--body",
                body,
            ]
            if owner:
                cmd.extend(["--assignee", owner])
            res = run(cmd)
            if res.returncode != 0:
                raise RuntimeError(f"failed to create alert issue: {res.stderr.strip()}")
            print(f"main_ci_alert: opened issue: {res.stdout.strip()}", file=sys.stderr)
            return "opened"

        res = run(
            [
                "gh",
                "issue",
                "comment",
                str(open_number),
                "--repo",
                repo,
                "--body",
                body,
            ]
        )
        if res.returncode != 0:
            raise RuntimeError(
                f"failed to comment on alert issue #{open_number}: {res.stderr.strip()}"
            )
        print(f"main_ci_alert: commented on issue #{open_number}", file=sys.stderr)
        return "commented"

    if conclusion == "success":
        if main_sha is None:
            print(
                "main_ci_alert: refusing to close alert issue without verified heads/main SHA",
                file=sys.stderr,
            )
            return "stale"
        open_number = _find_open_alert_issue(repo, run)
        if open_number is None:
            print("main_ci_alert: main is green and no alert issue is open", file=sys.stderr)
            return "noop"

        body = _format_recovery_body(
            workflow_name=workflow_name,
            run_url=run_url,
            head_sha=head_sha,
        )
        res = run(
            [
                "gh",
                "issue",
                "close",
                str(open_number),
                "--repo",
                repo,
                "--comment",
                body,
            ]
        )
        if res.returncode != 0:
            raise RuntimeError(
                f"failed to close alert issue #{open_number}: {res.stderr.strip()}"
            )
        print(f"main_ci_alert: closed issue #{open_number}", file=sys.stderr)
        return "closed"

    print(f"main_ci_alert: ignoring conclusion={conclusion!r}", file=sys.stderr)
    return "ignored"


def main() -> int:
    print("main_ci_alert: starting", file=sys.stderr)
    try:
        action = handle_workflow_run(
            repo=os.environ["ALERT_REPO"],
            workflow_name=os.environ.get("ALERT_WORKFLOW_NAME", "ci"),
            trigger_event=os.environ.get("ALERT_TRIGGER_EVENT", ""),
            head_branch=os.environ.get("ALERT_HEAD_BRANCH", ""),
            conclusion=os.environ.get("ALERT_CONCLUSION", ""),
            run_id=os.environ.get("ALERT_RUN_ID", ""),
            run_url=os.environ.get("ALERT_RUN_URL", ""),
            head_sha=os.environ.get("ALERT_HEAD_SHA", ""),
        )
    except Exception as exc:
        print(f"main_ci_alert: error: {exc}", file=sys.stderr)
        return 1
    print(f"main_ci_alert: completed ({action})", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())
