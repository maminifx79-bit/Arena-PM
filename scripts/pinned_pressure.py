"""Isolate additional Monkey audits from accidental launcher/notification trips.

Disposable emulator only. The signed installation and instrumented jobs run
ordinary unrestricted Monkey independently, including Home and app switches.
"""
import re
import sys

from pressure import adb, main


def foreground_task(dump, package):
    for line in dump.splitlines():
        if 'mResumedActivity:' in line or 'topResumedActivity=' in line or 'mResumedActivity=' in line:
            match = re.search(r'\s' + re.escape(package) + r'/\S+ t(\d+)\b', line)
            if match:
                return match[1]
    raise RuntimeError('Expected the preview in the foreground')


def pinned(args):
    if args[0] not in ('ir.projectmanager.preview6','ir.projectmanager.preview7','ir.projectmanager.preview8','ir.projectmanager.preview9','ir.projectmanager.preview10','ir.projectmanager.preview11','ir.projectmanager.preview12','ir.projectmanager.preview13','ir.projectmanager.preview14','ir.projectmanager.preview15','ir.projectmanager.preview16','ir.projectmanager.preview17','ir.projectmanager.preview18','ir.projectmanager.preview19','ir.projectmanager.preview20','ir.projectmanager.preview21','ir.projectmanager.preview22','ir.projectmanager.preview23','ir.projectmanager.preview24','ir.projectmanager.preview25','ir.projectmanager.preview26','ir.projectmanager.preview27','ir.projectmanager.preview28') or adb('shell', 'getprop', 'ro.kernel.qemu').strip() != '1':
        raise RuntimeError('Requires a disposable preview emulator')
    task = foreground_task(adb('shell', 'dumpsys', 'activity', 'activities'), args[0])
    try:
        adb('shell', 'am', 'task', 'lock', task)
        state = adb('shell', 'dumpsys', 'activity', 'activities')
        if not re.search(r'mLockTaskModeState=(?:LOCK_TASK_MODE_)?PINNED', state):
            raise RuntimeError('Screen pinning was not established')
        print('::notice::Additional audit in Android screen pinning mode', flush=True)
        return main(args)
    finally:
        adb('shell', 'am', 'task', 'lock', 'stop')


if __name__ == '__main__':
    sys.exit(pinned(sys.argv[1:]))
