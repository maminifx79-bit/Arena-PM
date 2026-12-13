#!/usr/bin/env bash
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
[[ -z "$(git status --porcelain)" ]] || { echo 'Working tree not clean'; exit 1; }
python3 - <<'PY'
from pathlib import Path
import subprocess
import os
files = {os.fsdecode(p) for p in subprocess.check_output(['git','ls-files','-z']).split(b'\0') if p}
paths = {s[3:-1] for s in Path('docs/DELIVERABLES.md').read_text().splitlines() if s.startswith('- `') and s.endswith('`')}
if not paths or paths - files:
    raise SystemExit(f'Empty manifest or missing files: {paths-files}')
for file in files:
    p = Path(file)
    if p.suffix.lower() in ('.apk','.aab','.jks','.keystore') or p.stat().st_size > 50 * 1024**2:
        raise SystemExit(f'Forbidden file: {file}')
print(f'{len(paths)} required files present')
PY
scripts/check_secrets.sh
