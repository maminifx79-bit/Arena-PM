#!/usr/bin/env bash
set -euo pipefail
pkg=${1:-ir.projectmanager}
report="$RUNNER_TEMP/startup.txt"
: > "$report"
for trial in 1 2 3 4 5; do
    adb shell am start -S -W -n "$pkg/ir.projectmanager.MainActivity" > "$RUNNER_TEMP/launch-trial.txt"
    grep -q 'Status: ok' "$RUNNER_TEMP/launch-trial.txt"
    grep 'TotalTime:' "$RUNNER_TEMP/launch-trial.txt" >> "$report"
done
python - "$report" <<'PY'
import statistics,sys
samples=[int(line.split(':')[1]) for line in open(sys.argv[1])]
assert len(samples)==5 and min(samples)>0
print(f'::notice::Cold process startup: median={statistics.median(samples)}ms; samples={samples}')
PY
