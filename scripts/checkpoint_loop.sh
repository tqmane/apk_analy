#!/usr/bin/env bash
# Periodically commits and pushes the working tree so an interrupted/timed-out
# runner does not lose analysis progress. Started before the AI step and killed
# after it by the workflow.
set -euo pipefail

branch="${CHECKPOINT_BRANCH:?CHECKPOINT_BRANCH is required}"
repo="${GITHUB_REPOSITORY:?GITHUB_REPOSITORY is required}"
token="${GH_TOKEN:?GH_TOKEN is required}"
interval="${CHECKPOINT_INTERVAL_SECONDS:-60}"
remote="https://x-access-token:${token}@github.com/${repo}.git"

git config user.name "github-actions[bot]"
git config user.email "41898282+github-actions[bot]@users.noreply.github.com"

while true; do
  sleep "$interval"
  (
    flock -n 9 || exit 0
    if [[ -n "$(git status --porcelain)" ]]; then
      git add -A
      if ! git diff --cached --quiet; then
        git commit -m "chore(checkpoint): save analysis progress [skip ci]" >/dev/null
        pushed=false
        for _ in 1 2 3; do
          if git push "$remote" "HEAD:refs/heads/${branch}" >/dev/null 2>&1; then
            pushed=true
            break
          fi
          sleep 5
        done
        if [[ "$pushed" != "true" ]]; then
          echo "checkpoint push failed for $branch" >&2
        fi
      fi
    fi
  ) 9>/tmp/apk-analy-checkpoint.lock
done
