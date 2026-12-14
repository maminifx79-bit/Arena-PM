"""Offline signed APK: save mute through the UI, cold start, post, restore sound."""
import os
import re
import sys
import time
from xml.etree import ElementTree
from smoke_voice import adb, find
from smoke_locale import tap


def shell(*args):
    return adb('shell', *args)


def center(node):
    a,b,c,d = map(int,re.findall(r'\d+',node.get('bounds')))
    return ((a+c)//2,(b+d)//2)


def locate(label, switch=False, up=False):
    for _ in range(15):
        if 'dumped' not in shell('uiautomator','dump','/sdcard/check.xml').lower():
            continue
        nodes = list(ElementTree.fromstring(adb('exec-out','cat','/sdcard/check.xml')).iter('node'))
        for node in nodes:
            if node.get('text') != label or node.get('package') != package:
                continue
            x,y = center(node)
            if switch:
                candidates = [n for n in nodes if n.get('checkable')=='true' and abs(center(n)[1]-y)<35]
                if not candidates:
                    continue
                return candidates[0]
            return node
        a,b = (480,950) if up else (950,480)
        shell('input','swipe','320',str(a),'320',str(b),'450')
    raise RuntimeError('Not found: '+label+'; '+str([n.get('text') for n in nodes if n.get('text')])[:450])


def press(node):
    shell('input','tap',*map(str,center(node)))


def settings():
    shell('am','start','-S','-W','-n',package+'/ir.projectmanager.MainActivity')
    tap('Projects')
    tap('Settings')
    find('Check app permissions')


def main():
    assert package == 'ir.projectmanager.preview9' and shell('getprop','ro.kernel.qemu')=='1'
    assert shell('settings','get','global','airplane_mode_on') == '1'
    shell('pm','grant',package,'android.permission.POST_NOTIFICATIONS')
    # Establish a non-muted phone as the baseline (test emulator only).
    # AOSP API 33 first boot may still have mDisableNotificationEffects=true
    # even when device_provisioned=1. Perform a real lock/unlock cycle before
    # testing both modes, just as on a phone past setup. Never do this in-app.
    shell('locksettings','set-disabled','false')
    shell('input','keyevent','KEYCODE_SLEEP')
    time.sleep(3)
    shell('input','keyevent','KEYCODE_WAKEUP')
    time.sleep(1)
    shell('wm','dismiss-keyguard')
    time.sleep(2)
    assert 'mDisableNotificationEffects=true' not in shell('dumpsys','notification'), 'OS globally suppresses all effects'
    print('::notice::Normal emulator alert policy verified after lock/unlock')
    for silent in (True,False):
        settings()
        button = locate('Notification sound',switch=True)
        assert button.get('checked') == str(silent).lower(), 'Unexpected starting switch'
        press(button)
        press(locate('Save',up=True))
        find('New project')
        settings()
        assert locate('Notification sound',switch=True).get('checked') == str(not silent).lower(), 'Stale after restart'
        test = locate('Send test notification')
        # Let the accessibility automation service detach before alerting.
        time.sleep(3)
        adb('logcat','-b','events','-c')
        press(test)
        time.sleep(1)
        log = shell('logcat','-b','events','-d')
        lines = [line for line in log.splitlines() if 'notification_alert' in line and package in line]
        entries = [line for line in log.splitlines() if 'notification_enqueue' in line and package in line]
        audio = shell('dumpsys','audio')
        records = shell('dumpsys','notification','--noredact').split('Historical notifications')[0]
        channel = 'reminders.silent.1' if silent else 'reminders.bell.1'
        assert any(package in n.splitlines()[0] and 'sample' in n and channel in n for n in records.split('NotificationRecord(')[1:]), 'No test notification on '+channel
        samples = [n for n in records.split('NotificationRecord(')[1:] if package in n.splitlines()[0] and 'sample' in n.splitlines()[0]]
        assert channel in samples[0].splitlines()[0], 'Incorrect active channel'
        assert any('notification_enqueue' in line for line in entries), 'No fresh event log'
        beep = any(package in line and re.search(r',[01],1,[01]\]',line) for line in lines)
        if beep == silent:
            debug = shell('dumpsys','notification')
            print('::error::Provisioned: '+shell('settings','get','global','device_provisioned')+' '+str(shell('cmd','media_session','volume','--stream','5','--get').splitlines()))
            print('::error::Normal: '+str([v.strip() for v in debug.splitlines() if 'disable' in v.lower() and 'effect' in v.lower()][-5:])[:600])
            print('::error::Streams: '+str(audio.split('STREAM_NOTIFICATION:')[-1][:420].splitlines()))
            print('::error::Effects: '+str([v.strip() for v in debug.splitlines() if 'disable_effects' in v.lower() or 'mDisableNotificationEffects' in v or 'mListenerHints=' in v or 'mCallState=' in v][-6:])[:700])
            print('::error::Ringer: '+str([v.strip() for v in audio.splitlines() if 'ringer mode' in v.lower() or 'internal =' in v or 'external =' in v or 'muted streams' in v][:8]))
            print('::error::Log: '+str([v for v in shell('logcat','-d','-s','NotificationService:V').splitlines() if 'Muting' in v or 'suppress' in v][-3:])[:500])
        assert beep != silent, f'{channel} unexpected beep={beep}: {lines[-2:]}'
        print(f'::notice::{channel} persisted after restart, sample delivered, system beep={beep}')


if __name__ == '__main__':
    package = os.environ['PM_TEST_PACKAGE']
    sys.excepthook = lambda typ,value,tb: print(f'::error::Sound check: {typ.__name__}: {value}')
    main()
