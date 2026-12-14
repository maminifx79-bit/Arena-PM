"""Record frame and input diagnostics on disposable, offline preview emulators."""
import os
import re
import subprocess as sp
import sys
from pathlib import Path


def adb(*args):
    return sp.check_output(['adb', *args], text=True, errors='replace', timeout=25)


def summarize(frames, events, pkg):
    # gfxinfo also lists individual windows, including empty ones whose p99
    # can be 4950 ms. Report only the first (process-wide) section.
    stats = frames.split('Stats since:', 2)
    totals = stats[1] if len(stats) > 1 else frames
    lines = [line for line in totals.splitlines() if line.startswith((
        'Total frames rendered:', 'Janky frames:', '99th percentile:',
        'Number Missed Vsync:', 'Number High input latency:', 'Number Slow UI thread:'))]
    failures = [line for line in events if any(tag in line for tag in (
        'am_anr:', 'am_crash:', 'Reason: Input dispatching'))]
    switches = [line for line in events if pkg in line and 'wm_on_' in line]
    return '\n'.join(lines + failures[-4:] + switches[-6:])


def main(args):
    pkg = args[0]
    out = Path(os.environ['RUNNER_TEMP'])
    if not (re.fullmatch(r'ir\.projectmanager\.preview\d+', pkg) and
            adb('shell', 'getprop', 'ro.kernel.qemu').strip() == '1' and
            adb('shell', 'settings', 'get', 'global', 'airplane_mode_on').strip() == '1'):
        raise SystemExit('Requires an offline preview emulator')
    adb('shell', 'dumpsys', 'gfxinfo', pkg, 'reset')
    # Opt in only on a dedicated test emulator: system-wide scheduling traces
    # have overhead. Keep an untraced control in the same test matrix.
    trace = os.getenv('PM_INPUT_TRACE') == '1'
    if trace:
        adb('shell', 'atrace', '--async_start', '-b', '32768', 'input', 'view', 'wm', 'sched')
    try:
        result = sp.run(['scripts/run_monkey.sh', *args])
    finally:
        if trace:
            with (out / 'input.atrace').open('wb') as stream:
                sp.run(['adb', 'exec-out', 'atrace', '--async_stop'], stdout=stream,
                       check=True, timeout=90)

    frames = adb('shell', 'dumpsys', 'gfxinfo', pkg, 'framestats')
    logs = adb('logcat', '-b', 'all', '-d', '-v', 'threadtime')
    events = [line for line in logs.splitlines() if any(tag in line for tag in (
        'InputDispatcher', 'am_anr', 'am_crash', 'Displayed ', 'Choreographer', 'Davey!',
        'Reason: Input', 'am_proc_start', 'am_proc_died', 'wm_on_pause_called',
        'wm_on_resume_called', 'wm_on_stop_called'))]
    (out / 'perf.txt').write_text(frames + '\n' + '\n'.join(events) + '\n')
    with (out / 'perf.txt').open('a') as report:
        report.write(adb('shell', 'dumpsys', 'input'))
    summary = summarize(frames, events, pkg)
    print(summary)
    if os.getenv('GITHUB_STEP_SUMMARY'):
        with Path(os.environ['GITHUB_STEP_SUMMARY']).open('a') as report:
            report.write('### Monkey: process frame statistics and recent events\n\n')
            report.writelines('    ' + line + '\n' for line in summary.splitlines())
    return result.returncode


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
