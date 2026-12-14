"""Measure the signed synthetic emulator test, including runs that time out."""
import os
import re
import subprocess as sp
import sys
from pathlib import Path

pkg = sys.argv[1]
out = Path(os.environ['RUNNER_TEMP'])


def adb(*args):
    return sp.run(['adb', *args], text=True, errors='replace', stdout=sp.PIPE, timeout=25).stdout


assert adb('shell', 'getprop', 'ro.kernel.qemu').strip() == '1'
assert re.fullmatch(r'ir\.projectmanager\.preview\d+', pkg)
adb('shell', 'dumpsys', 'gfxinfo', pkg, 'reset')
result = sp.run(['scripts/run_monkey.sh', *sys.argv[1:]])
frames = adb('shell', 'dumpsys', 'gfxinfo', pkg, 'framestats')
logs = adb('logcat', '-b', 'all', '-d', '-v', 'threadtime')
events = [line for line in logs.splitlines() if any(s in line for s in (
    'InputDispatcher', 'am_anr', 'am_crash', 'Displayed ', 'Choreographer', 'Davey!', 'Reason: Input',
    'am_proc_start', 'am_proc_died', 'wm_on_pause_called', 'wm_on_resume_called', 'wm_on_stop_called'))]
state = adb('shell', 'dumpsys', 'input')
(out/'perf.txt').write_text(frames+'\n'+'\n'.join(events)+'\n'+state)
print('::notice::Frames: '+' '.join(frames.split('Stats since:')[-1].split())[:550])
print('::notice::ANR: '+' '.join(l for l in events if 'am_anr' in l or 'am_crash' in l or 'Reason: Input' in l)[:1000])
print('::notice::Input queue: '+' '.join(l.strip() for l in state.splitlines() if 'WaitQueue:' in l or 'PendingEvent:' in l or 'OutboundQueue:' in l or 'age=' in l and '500' in l)[:900])
print('::notice::Lifecycle: '+' '.join(l for l in events if pkg in l and ('wm_' in l or 'am_proc' in l or 'Displayed ' in l))[-1300:])
print('::notice::Skips: '+' '.join(l for l in events if 'Choreographer' in l or 'Davey!' in l)[-1000:])
sys.exit(result.returncode)
