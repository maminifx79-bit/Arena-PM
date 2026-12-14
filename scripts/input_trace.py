"""Summarize a raw Android 11 atrace alongside monkey.txt (no SDK required).

Times are relative to the device trace clock. An unmatched event may simply
cross the recording boundary; this report does not establish the ANR cause.
"""
import argparse
import re
from collections import Counter
from pathlib import Path


STAMP = re.compile(r'\s(\d+\.\d+):\s*(.*)')
ENTRY = re.compile(r'\|deliverInputEvent src=(0x[\da-f]+) eventTimeNano=\d+ id=0x([\da-f]+)')
STAGE = re.compile(r'\|(\w+InputStage) id=0x([\da-f]+)')
FINISH = re.compile(r'F\|\d+\|deliverInputEvent\|(-?\d+)')


def summarize(lines, pid):
    main = re.compile(rf'-{pid}\s+(?:\(.*?\)\s+)?\[')
    switch = re.compile(rf'(prev|next)_pid={pid}\s')
    wake = re.compile(rf' pid={pid}\s')
    waiting_since = None
    runnable = []
    pending = {}
    slowest = []
    queues = Counter()
    counts = Counter()
    for line in lines:
        if 'sched_switch:' in line:
            match = switch.search(line)
            if not match:
                continue
            kind = match[1]
        elif 'sched_wakeup:' in line:
            if not wake.search(line):
                continue
            kind = 'wake'
        elif 'tracing_mark_write:' in line and main.search(line):
            kind = 'app'
        else:
            continue
        stamp = STAMP.search(line)
        if not stamp:
            continue
        t, text = float(stamp[1]), stamp[2]
        if kind == 'wake':
            if waiting_since is None:
                waiting_since = t
        elif kind == 'prev':
            waiting_since = t if 'prev_state=R' in text else None
        elif kind == 'next':
            if waiting_since is not None:
                runnable.append((round(1000 * (t - waiting_since)), waiting_since))
            waiting_since = None
        elif match := ENTRY.search(text):
            counts[match[1]] += 1
            pending[int(match[2], 16)] = (t, match[1], 'entry')
        elif match := STAGE.search(text):
            event = int(match[2], 16)
            if event in pending:
                pending[event] = (*pending[event][:2], match[1])
        elif match := FINISH.search(text):
            # S/F markers use signed decimal cookies, whereas B uses hex.
            event = int(match[1]) & 0xffffffff
            if event in pending:
                start, source, stage = pending.pop(event)
                slowest.append((round(1000 * (t - start)), start, source, stage, hex(event)))
        elif '|aq:' in text:
            name, _, value = text.partition('|aq:')[2].rpartition('|')
            if value.isdigit():
                queues[name] = max(queues[name], int(value))
    return {
        'events by source': dict(counts), 'matched': len(slowest),
        'unmatched': len(pending), 'first unmatched': list(pending.items())[:5],
        'longest delivery (ms, start, source, last stage, id)': sorted(slowest, reverse=True)[:5],
        'peak queue counts': dict(queues),
        'longest runnable waits (ms, start)': sorted(runnable, reverse=True)[:5],
    }


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('trace', type=Path)
    parser.add_argument('--pid', type=int, help='Default: app ANR PID from adjacent monkey.txt')
    args = parser.parse_args()
    if args.pid is None:
        log = args.trace.with_name('monkey.txt').read_text(errors='replace')
        match = re.search(r'NOT RESPONDING: ir\.projectmanager(?:\.preview\d+)? \(pid (\d+)\)', log)
        if not match:
            parser.error('No app ANR in monkey.txt; specify --pid explicitly')
        args.pid = int(match[1])
    with args.trace.open(errors='replace') as stream:
        report = summarize(stream, args.pid)
    if not report['events by source']:
        parser.error('No matching input markers; check PID, format and trace coverage')
    print('Main thread', args.pid)
    for label, value in report.items():
        print(label, value)
