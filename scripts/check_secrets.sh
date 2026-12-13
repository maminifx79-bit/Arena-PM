#!/usr/bin/env bash
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
python3 - <<'PY'
import os, re, subprocess, sys

def git(*args):
    return subprocess.check_output(['git', *args])

pattern = re.compile(rb'AIza[\w-]{30,}|sk-[\w-]{16,}|ghp_\w{20,}|github_pat_\w{20,}|-----BEGIN (?:\w+ )?PRIVATE KEY-----|api_key\s*=\s*[\x22\x27]?[\w-]{12,}|[a-z0-9+/]{100,}={0,2}', re.I)
failed = False
for item in git('ls-files','-z').split(b'\0'):
    if not item:
        continue
    name = os.fsdecode(item)
    if name.lower().endswith(('.keystore','.jks','.p12','.pem','/.env')) or name == '.env':
        print('Sensitive file:',name)
        failed = True
        continue
    content = git('show', ':' + name)
    if b'\0' not in content and pattern.search(content):
        print('Potential credential:',name)
        failed = True
sys.exit(int(failed))
PY
