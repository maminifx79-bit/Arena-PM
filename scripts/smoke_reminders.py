"""Exercise the reminder window on a clean, English install, offline."""
import os
import re
import sys
import time

from smoke_voice import adb, find
from smoke_locale import tap


def main():
    package = os.getenv('PM_TEST_PACKAGE', 'ir.projectmanager.preview2')
    if not (re.fullmatch(r'ir\.projectmanager(?:\.preview\d+)?', package) and
            adb('shell', 'getprop', 'ro.kernel.qemu') == '1' and
            adb('shell', 'settings', 'get', 'global', 'airplane_mode_on') == '1'):
        raise SystemExit('Requires offline emulator')
    activity = package + '/ir.projectmanager.MainActivity'
    adb('logcat', '-c')
    # Use the launcher intent for both launches. Starting the first activity
    # with a different base intent can create a new task on return from Home.
    launcher = ('-f', '0x10200000', '-a', 'android.intent.action.MAIN',
                '-c', 'android.intent.category.LAUNCHER', '-n', activity)
    adb('shell', 'am', 'start', '-S', '-W', *launcher)
    find('Today')
    pid = adb('shell', 'pidof', package)
    for exit_path in ('close', 'back', 'resume', 'settings'):
        print('::notice::Reminder navigation:', exit_path, flush=True)
        tap('Reminders')
        find('Set a reminder on a task or note.')
        if exit_path == 'resume':
            time.sleep(16)  # cross the 15-second list update
            adb('shell', 'input', 'keyevent', 'KEYCODE_HOME')
            time.sleep(1)
            adb('shell', 'am', 'start', '-W', *launcher)
            print('::notice::Checking resumed reminder list', flush=True)
            find('Set a reminder on a task or note.')
        if exit_path == 'settings':
            tap('Notification settings')
            tap('Cancel')
        elif exit_path == 'back':
            adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
        else:
            tap('Close')
        find('New task')
        if adb('shell', 'pidof', package) != pid:
            raise RuntimeError('Process changed during ' + exit_path)
    events = adb('logcat', '-b', 'events', '-d')
    if any(package in line and ('am_anr' in line or 'am_crash' in line) for line in events.splitlines()):
        raise RuntimeError('ANR or crash during reminder navigation')
    print('::notice::Reminders: empty list, close, back, timed refresh, resume and settings passed')


if __name__ == '__main__':
    try:
        main()
    except Exception as exc:
        print(f'::error::Reminder smoke failed: {exc}')
        sys.exit(1)
