"""Cold-wake integration test on an offline emulator, without force-stopping the package."""
from datetime import datetime
import os
import re
import sys
import time
from zoneinfo import ZoneInfo
from smoke_voice import adb, find


def shell(*args):
    return adb('shell', *args)


def locked():
    power = shell('dumpsys', 'power')
    window = shell('dumpsys', 'window', 'policy')
    return bool(re.search(r'mWakefulness=(Asleep|Dozing)', power) and
                re.search(r'(showing|mShowingLockscreen|isKeyguardShowing|mKeyguardShowing)=true', window))


def test():
    pkg = os.environ['PM_TEST_PACKAGE']
    assert pkg in ('ir.projectmanager.preview7','ir.projectmanager.preview8','ir.projectmanager.preview9','ir.projectmanager.preview10','ir.projectmanager.preview11','ir.projectmanager.preview12','ir.projectmanager.preview13','ir.projectmanager.preview14','ir.projectmanager.preview15','ir.projectmanager.preview16','ir.projectmanager.preview17','ir.projectmanager.preview18','ir.projectmanager.preview19','ir.projectmanager.preview20','ir.projectmanager.preview21','ir.projectmanager.preview22','ir.projectmanager.preview23','ir.projectmanager.preview24','ir.projectmanager.preview25','ir.projectmanager.preview26','ir.projectmanager.preview27','ir.projectmanager.preview28') and shell('getprop','ro.kernel.qemu') == '1'
    assert shell('settings','get','global','airplane_mode_on') == '1'
    api = int(shell('getprop','ro.build.version.sdk'))
    if api >= 33:
        shell('pm','grant',pkg,'android.permission.POST_NOTIFICATIONS')
    if api >= 31:
        shell('appops','set',pkg,'SCHEDULE_EXACT_ALARM','allow')
    shell('locksettings','set-disabled','false')
    shell('am','start','-W','-n',pkg+'/ir.projectmanager.MainActivity')
    shell('input','tap',*find('New task'))
    find('What needs doing?')
    due = (int(shell('date','+%s'))//60 + 2) * 60
    hour = datetime.fromtimestamp(due,ZoneInfo('Asia/Tehran')).strftime('%H:%M')
    titles = ['pmalarmcheck']
    if os.getenv('PM_TWO_ALERTS') == '1':
        titles.append('pmsecondalert')
    for index, title in enumerate(titles):
        if index:
            shell('input','tap',*find('New task'))
            find('What needs doing?')
        shell('input','text',hour+'%s'+title)
        find('Reminder at due time')
        find(hour)
        shell('input','tap',*find('Add task'))
        find('New task')
    time.sleep(2)
    if 'ir.projectmanager.DUE' not in shell('dumpsys','alarm'):
        raise RuntimeError('Alarm not registered after saving')
    shell('input','keyevent','KEYCODE_HOME')
    time.sleep(4)
    shell('am','kill',pkg)
    time.sleep(2)
    if shell('pidof '+pkg+' || true'):
        raise RuntimeError('Preview still running before alarm')
    shell('input','keyevent','KEYCODE_SLEEP')
    for attempt in range(12):
        time.sleep(1)
        if locked():
            break
        if attempt == 4 and 'mWakefulness=Awake' in shell('dumpsys', 'power'):
            shell('input','keyevent','KEYCODE_SLEEP')
    if not locked():
        raise RuntimeError('Keyguard not showing with display asleep')
    shell('dumpsys','battery','unplug')
    try:
        shell('dumpsys','deviceidle','enable','deep')
        forced = shell('dumpsys','deviceidle','force-idle','deep')
        state = shell('dumpsys','deviceidle','get','deep')
        if state != 'IDLE':
            raise RuntimeError(f'Could not enter idle mode: {forced}, deep={state}')
        print('::notice::Scheduled from UI; process absent, screen asleep, keyguard showing and Doze forced',flush=True)
        remaining = due - int(shell('date','+%s'))
        if not 8 <= remaining <= 125:
            raise RuntimeError('Invalid cold wake test interval')
        time.sleep(remaining - 3)
        for _ in range(22):
            records = shell('dumpsys','notification','--noredact').split('Historical notifications')[0]
            stamp = int(shell('date','+%s'))
            notices = [n for n in records.split('NotificationRecord(')[1:]
                       if re.search(r'pkg='+re.escape(pkg)+r'\s',n.splitlines()[0])]
            if len(notices) >= len(titles) and all(any(title in n for n in notices) for title in titles):
                if not locked() or not due <= stamp <= due+10:
                    raise RuntimeError(f'Unexpected delivery delta {stamp-due}s or keyguard not showing')
                print(f'::notice::API {api}: {len(titles)} cold reminder(s) visible to NotificationManager under lock in Doze, observed {stamp-due}s after due')
                if pkg.endswith(('preview9','preview10','preview11','preview12','preview13','preview14','preview15','preview16','preview17','preview18','preview19','preview20','preview21','preview22','preview23','preview24','preview25','preview26','preview27','preview28')):
                    for title in titles:
                        if not any(title in n and 'reminders.bell.1' in n and 'pm_bell' in n for n in notices):
                            raise RuntimeError('Missing bundled bell channel or sound URI on ' + title)
                    time.sleep(1.5)
                    events = shell('logcat','-b','events','-d','-s','notification_alert:I')
                    # EventLog adds politeness (API 35) and mute reason (API 36)
                    # after key,buzz,beep,blink. Only the beep field counts.
                    beeps = [line for line in events.splitlines() if pkg in line and
                             re.search(r'notification_alert\s*:\s*\[[^,]+,[01],1,[01](?:,-?\d+){0,2}\]',line)]
                    if not beeps:
                        raise RuntimeError(f'No Android API {api} beep event: ' + str([line for line in events.splitlines() if pkg in line])[:220])
                    print(f'::notice::API {api} posted bell URI on each alert; Android beep events: {len(beeps)}')
                return
            time.sleep(.65)
        raise RuntimeError('No matching posted notification')
    finally:
        shell('dumpsys','deviceidle','unforce')
        shell('dumpsys','battery','reset')
        shell('input','keyevent','KEYCODE_WAKEUP')


if __name__ == '__main__':
    sys.excepthook = lambda typ,value,tb: print(f'::error::Cold alarm: {typ.__name__}: {str(value)[:300]}')
    test()
