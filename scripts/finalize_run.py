#!/usr/bin/env python3
"""Finalize one analysis attempt: persist state, open a PR, or dispatch a continuation run."""

from __future__ import annotations

import argparse
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import subprocess
import sys
import time
from urllib.parse import quote

sys.path.insert(0, str(Path(__file__).resolve().parent))
import play_common as common
from scaffold_app import sync_unified_registry_and_scope


def now_iso() -> str:
    return datetime.now(timezone.utc).replace(microsecond=0).isoformat()


def read_json(path: Path, default=None):
    if not path.exists():
        return default if default is not None else {}
    return json.loads(path.read_text(encoding="utf-8"))


def write_json(path: Path, value) -> None:
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def run_git(repo: Path, *args: str, check: bool = True) -> subprocess.CompletedProcess:
    return subprocess.run(["git", *args], cwd=repo, check=check, capture_output=True, text=True)


def commit_and_push(repo: Path, branch: str, message: str, token: str, repository: str) -> None:
    run_git(repo, "config", "user.name", "github-actions[bot]")
    run_git(repo, "config", "user.email", "41898282+github-actions[bot]@users.noreply.github.com")
    run_git(repo, "add", "-A")
    staged = run_git(repo, "diff", "--cached", "--quiet", check=False)
    if staged.returncode != 0:
        run_git(repo, "commit", "-m", message)
    remote = f"https://x-access-token:{token}@github.com/{repository}.git"
    last_error = ""
    for _ in range(3):
        result = run_git(repo, "push", remote, f"HEAD:refs/heads/{branch}", check=False)
        if result.returncode == 0:
            return
        last_error = result.stderr.strip()
        time.sleep(5)
    raise RuntimeError(f"git push failed for {branch}: {last_error}")


def build_pr_body(repo: Path, app_dir: Path, slug: str, app_json: dict, input_json: dict,
                  state: dict, run_url: str, agent_summary: str) -> tuple[str, str]:
    name = app_json.get("name") or input_json.get("name") or slug
    version = input_json.get("target_version", "")
    version_code = input_json.get("target_version_code", "")
    title = f"feat({slug}): support {name} {version} ({version_code}) in unified LSPosed module"
    summary = ""
    summary_file = app_dir / "analysis" / "summary.md"
    if summary_file.is_file():
        summary = summary_file.read_text(encoding="utf-8").strip()
    if not summary:
        summary = (agent_summary or "").strip()
    if len(summary) > 8000:
        summary = summary[:8000].rstrip() + "\n\n…(truncated)"
    prompt = str(input_json.get("prompt", "")).strip()
    if len(prompt) > 2000:
        prompt = prompt[:2000].rstrip() + "…"
    handler_class = app_json.get("handler_class") or input_json.get("handler_class") or ""
    source_dir = app_json.get("source_dir") or input_json.get("handler_source_dir") or ""
    lines = [
        f"## {name} `{version}` (`{version_code}`)",
        "",
        "- Unified module: `:app` (`dev.tqmane.apkanaly.ApkAnalyModule`)",
        f"- App metadata: `apps/{slug}`",
        f"- Handler class: `{handler_class}`" if handler_class else "",
        f"- Handler source: `{source_dir}`" if source_dir else "",
        f"- Package: `{app_json.get('package', input_json.get('package', ''))}`",
        f"- Google Play: {app_json.get('play_url', input_json.get('play_url', ''))}",
        f"- Run: {run_url}" if run_url else "",
        "",
        "### 指示プロンプト",
        "",
        prompt,
        "",
        "### 解析・実装サマリ",
        "",
        summary or "(エージェント出力なし)",
        "",
        "### 必須ルール・CI検証確認",
        "",
        "- 単一統合モジュール `:app` にバンドル (`AppHookRegistry` / `META-INF/xposed/scope.list` 更新)",
        "- libxposed API 102 (`io.github.libxposed:api:102.0.0`, `minApiVersion=102`, `targetApiVersion=102`)",
        "- DexKit 必須使用 (`org.luckypray:dexkit:2.3.0`, `DexKitBridge` による動的解決)",
        "- 難読化クラスの直接フックなし（DexKit で解決したハンドルをフック）",
        "- `scripts/validate_app.py`・`:app` Gradle ビルド・Android エミュレータ (arm64-v8a) 検証成功",
    ]
    issue_number = str(state.get("issue_number") or input_json.get("issue_number") or "").strip()
    if issue_number:
        lines.extend(["", f"Closes #{issue_number}"])
    return title, "\n".join(line for line in lines if line != "").rstrip() + "\n"


def open_or_update_pr(repo: str, token: str, branch: str, title: str, body: str) -> int:
    owner = repo.split("/", 1)[0]
    head = f"{owner}:{branch}"
    existing = common.github_api(
        f"repos/{repo}/pulls?state=open&head={quote(head, safe='')}&per_page=10", token
    )
    if existing:
        number = existing[0]["number"]
        common.github_api(
            f"repos/{repo}/pulls/{number}", token,
            {"title": title, "body": body}, method="PATCH",
        )
        return int(number)
    created = common.github_api(
        f"repos/{repo}/pulls", token,
        {"title": title, "head": branch, "base": "main", "body": body},
    )
    return int(created["number"])


def dispatch_continuation(repo: str, token: str, slug: str, state: dict, input_json: dict, attempt: int) -> None:
    inputs = {
        "prompt": str(state.get("prompt") or input_json.get("prompt") or ""),
        "target": str(state.get("target") or input_json.get("target") or ""),
        "app_name": slug,
        "target_version": str(state.get("target_version") or input_json.get("target_version") or ""),
        "attempt": str(attempt),
        "max_attempts": str(state.get("max_attempts") or 8),
        "issue_number": str(state.get("issue_number") or input_json.get("issue_number") or ""),
        "reset_progress": "false",
    }
    last_error = None
    for _ in range(3):
        try:
            common.github_api(
                f"repos/{repo}/actions/workflows/analyze.yml/dispatches",
                token,
                {"ref": "main", "inputs": inputs},
            )
            return
        except Exception as error:  # noqa: BLE001
            last_error = error
            time.sleep(5)
    raise RuntimeError(f"Failed to dispatch continuation workflow: {last_error}")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo-root", default=".")
    parser.add_argument("--slug", required=True)
    parser.add_argument("--branch", required=True)
    parser.add_argument("--build-ok", required=True, choices=["true", "false"])
    parser.add_argument("--agent-outcome", default="unknown")
    parser.add_argument("--run-id", default="")
    parser.add_argument("--run-url", default="")
    parser.add_argument("--agent-summary", default="")
    args = parser.parse_args()

    repo_root = Path(args.repo_root).resolve()
    app_dir = repo_root / "apps" / args.slug
    analysis_dir = app_dir / "analysis"
    state_path = analysis_dir / "state.json"
    input_path = analysis_dir / "input.json"
    app_json_path = app_dir / "app.json"

    state = read_json(state_path)
    input_json = read_json(input_path)
    app_json = read_json(app_json_path)
    build_ok = args.build_ok == "true"
    done_marker = analysis_dir / "DONE"
    completed = done_marker.is_file() and build_ok
    timestamp = now_iso()

    token = os.environ.get("GH_TOKEN", "")
    repository = os.environ.get("GITHUB_REPOSITORY", "")
    if not token or not repository:
        raise RuntimeError("GH_TOKEN and GITHUB_REPOSITORY are required")

    state["updated_at"] = timestamp
    state["workflow_run_id"] = args.run_id or state.get("workflow_run_id", "")
    if args.run_url:
        state["run_url"] = args.run_url
    state["last_agent_outcome"] = args.agent_outcome
    state["last_build_ok"] = build_ok
    app_json["updated_at"] = timestamp

    if completed:
        state["status"] = "complete"
        state["completed_at"] = timestamp
        state["last_error"] = None
        app_json["status"] = "complete"
        app_json["version"] = str(input_json.get("target_version", app_json.get("version", "")))
        app_json["version_code"] = str(input_json.get("target_version_code", app_json.get("version_code", "")))
        play_updated = input_json.get("play_updated")
        if isinstance(play_updated, int) and play_updated > 0:
            app_json["updated"] = play_updated
        app_json["analyzed_at"] = timestamp
    else:
        if done_marker.is_file() and not build_ok:
            done_marker.unlink()
        state["status"] = "in_progress"
        state["last_error"] = "verification build/emulator check failed" if not build_ok else "agent did not create analysis/DONE"
        app_json["status"] = "in_progress"
        attempt = int(state.get("attempt", 1))
        max_attempts = int(state.get("max_attempts", 8))
        if attempt < max_attempts:
            state["continuation_requested_attempt"] = attempt + 1
            state["continuation_requested_at"] = timestamp

    write_json(state_path, state)
    write_json(app_json_path, app_json)
    sync_unified_registry_and_scope(repo_root)

    commit_message = (
        f"feat({args.slug}): support {app_json.get('name', args.slug)} "
        f"{input_json.get('target_version', '')} in unified LSPosed module"
        if completed
        else f"chore({args.slug}): checkpoint analysis attempt {state.get('attempt', 1)} [skip ci]"
    )
    commit_and_push(repo_root, args.branch, commit_message, token, repository)

    output = {"completed": completed, "pr_number": "", "dispatched": False}
    if completed:
        title, body = build_pr_body(
            repo_root, app_dir, args.slug, app_json, input_json, state,
            args.run_url or state.get("run_url", ""), args.agent_summary,
        )
        pr_number = open_or_update_pr(repository, token, args.branch, title, body)
        output["pr_number"] = pr_number
        print(f"Opened/updated PR #{pr_number}: {title}")
    else:
        attempt = int(state.get("attempt", 1))
        max_attempts = int(state.get("max_attempts", 8))
        if attempt < max_attempts:
            dispatch_continuation(repository, token, args.slug, state, input_json, attempt + 1)
            output["dispatched"] = True
            print(f"Dispatched continuation attempt {attempt + 1}/{max_attempts}")
        else:
            print(f"Attempt limit reached ({attempt}/{max_attempts}); progress remains on {args.branch}")
            issue_number = str(state.get("issue_number") or "").strip()
            if issue_number and not state.get("exhausted_notified"):
                try:
                    common.github_api(
                        f"repos/{repository}/issues/{issue_number}/comments",
                        token,
                        {
                            "body": (
                                f"自動解析が上限 {max_attempts} 回に達しました。"
                                f"進捗は `{args.branch}` に保存されています。"
                                f" 手動で再実行する場合は workflow_dispatch の `app_name={args.slug}` を指定してください。"
                            )
                        },
                    )
                    state["exhausted_notified"] = True
                    write_json(state_path, state)
                    commit_and_push(
                        repo_root, args.branch,
                        f"chore({args.slug}): record attempt limit [skip ci]", token, repository,
                    )
                except Exception as error:  # noqa: BLE001
                    print(f"Could not comment on issue #{issue_number}: {error}", file=sys.stderr)

    common.write_github_output(output)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
