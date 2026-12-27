#!/usr/bin/env python3
"""Fallback watchdog: dispatch a continuation for stale in-progress analysis branches."""

from __future__ import annotations

import argparse
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import subprocess
import sys
import time

sys.path.insert(0, str(Path(__file__).resolve().parent))
import play_common as common
from finalize_run import dispatch_continuation


def git(*args: str, check: bool = True) -> subprocess.CompletedProcess:
    return subprocess.run(["git", *args], check=check, capture_output=True, text=True)


def parse_time(value: str | None):
    if not value:
        return None
    try:
        return datetime.fromisoformat(value.replace("Z", "+00:00"))
    except ValueError:
        return None


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--stale-minutes", type=int, default=375)
    parser.add_argument("--completed-grace-minutes", type=int, default=10)
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args()

    token = os.environ.get("GH_TOKEN", "")
    repository = os.environ.get("GITHUB_REPOSITORY", "")
    if not token or not repository:
        raise RuntimeError("GH_TOKEN and GITHUB_REPOSITORY are required")

    refs = git("for-each-ref", "--format=%(refname:short)", "refs/remotes/origin/analyze/").stdout.splitlines()
    now = datetime.now(timezone.utc)
    dispatched = 0

    for ref in refs:
        ref = ref.strip()
        parts = ref.split("/")
        if len(parts) < 4:
            continue
        slug = parts[2]
        state_result = git("show", f"{ref}:apps/{slug}/analysis/state.json", check=False)
        if state_result.returncode != 0:
            continue
        try:
            state = json.loads(state_result.stdout)
        except json.JSONDecodeError:
            continue
        if state.get("status") != "in_progress":
            continue
        attempt = int(state.get("attempt", 1))
        max_attempts = int(state.get("max_attempts", 8))
        if attempt >= max_attempts:
            continue

        run_status = ""
        run_id = str(state.get("workflow_run_id", "")).strip()
        if run_id.isdecimal():
            try:
                run = common.github_api(f"repos/{repository}/actions/runs/{run_id}", token)
                run_status = str(run.get("status", ""))
            except Exception:  # noqa: BLE001
                run_status = ""
        if run_status in {"queued", "in_progress", "waiting", "requested", "pending"}:
            continue

        requested_at = parse_time(state.get("continuation_requested_at"))
        if requested_at and (now - requested_at).total_seconds() < 3600:
            continue

        commit_ts = int(git("log", "-1", "--format=%ct", ref).stdout.strip() or "0")
        age_minutes = (now.timestamp() - commit_ts) / 60
        threshold = args.completed_grace_minutes if run_status == "completed" else args.stale_minutes
        if age_minutes < threshold:
            continue

        print(
            f"{slug}: dispatching attempt {attempt + 1}/{max_attempts} "
            f"(branch={ref}, age={age_minutes:.1f}m, run_status={run_status or 'unknown'})"
        )
        if not args.dry_run:
            dispatch_continuation(repository, token, slug, state, {}, attempt + 1)
        dispatched += 1

    common.write_github_output({"dispatched": dispatched})
    print(f"Dispatched {dispatched} continuation run(s)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
