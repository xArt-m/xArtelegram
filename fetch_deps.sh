#!/usr/bin/env bash
# Downloads the native dependencies at the exact commits in deps.lock. Safe to re-run.
set -euo pipefail
cd "$(dirname "$0")"
while read -r path sha url; do
  if [ -e "$path/.git" ] && [ "$(git -C "$path" rev-parse -q --verify HEAD 2>/dev/null)" = "$sha" ] && [ -e "$path/.complete" ]; then
    continue
  fi
  echo "==> $path"
  git init -q "$path"
  git -C "$path" fetch -q --depth 1 "$url" "$sha"
  git -C "$path" checkout -q --force FETCH_HEAD
  git -C "$path" remote get-url origin >/dev/null 2>&1 || git -C "$path" remote add origin "$url"
  git -C "$path" submodule update -q --init --recursive --depth 1
  touch "$path/.complete"
done < deps.lock
echo "All dependencies ready."
