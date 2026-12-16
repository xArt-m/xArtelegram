#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

src="${1:-}"
if [ -z "$src" ] || [ ! -f "$src" ]; then
  echo "Usage: ./setup_firebase.sh /path/to/google-services.json" >&2
  exit 2
fi
python3 - "$src" <<'PY'
import json, sys
from pathlib import Path
p = Path(sys.argv[1])
try:
    data = json.loads(p.read_text(encoding='utf-8'))
except Exception as e:
    raise SystemExit(f"Invalid JSON: {e}")
if not data.get('project_info', {}).get('project_id'):
    raise SystemExit('Missing project_info.project_id')
clients = data.get('client') or []
if not any(c.get('client_info', {}).get('android_client_info', {}).get('package_name') == 'com.xartelegram.app' for c in clients):
    raise SystemExit('No Firebase Android client for package com.xartelegram.app')
print('Firebase configuration validated for com.xartelegram.app')
PY
mkdir -p TMessagesProj_App
install -m 600 "$src" TMessagesProj_App/google-services.json
echo 'Installed TMessagesProj_App/google-services.json (ignored by Git).'
