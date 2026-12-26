"""Exercise real Android permission dialogs on a fresh offline emulator."""
import os
import re
import sys
import time
from xml.etree import ElementTree
from smoke_voice import adb, find


def shell(*args):
    return adb('shell', *args)


def answer(allow):
    until = time.monotonic() + 25
    ids = set()
    while time.monotonic() < until:
        if 'dumped' not in shell('uiautomator','dump','/sdcard/access.xml').lower():
            continue
        tree = ElementTree.fromstring(adb('exec-out','cat','/sdcard/access.xml'))
        for node in tree.iter('node'):
            name = node.get('resource-id','').split('/')[-1]
            ids.add(name)
            if node.get('package') not in ('com.android.packageinstaller','com.android.permissioncontroller','com.google.android.permissioncontroller'):
                continue
            if name in (['permission_allow_foreground_only_button','permission_allow_button'] if allow else ['permission_deny_button']):
                x,y,r,b = map(int,re.findall(r'\d+',node.get('bounds')))
                shell('input','tap',str((x+r)//2),str((y+b)//2))
                return
    raise RuntimeError(f'No runtime permission prompt: {sorted(ids)}')


def test():
    pkg = os.environ['PM_TEST_PACKAGE']
    assert pkg in ('ir.projectmanager','ir.projectmanager.preview8','ir.projectmanager.preview9','ir.projectmanager.preview10','ir.projectmanager.preview11','ir.projectmanager.preview12','ir.projectmanager.preview13','ir.projectmanager.preview14','ir.projectmanager.preview15','ir.projectmanager.preview16','ir.projectmanager.preview17','ir.projectmanager.preview18','ir.projectmanager.preview19','ir.projectmanager.preview20','ir.projectmanager.preview21','ir.projectmanager.preview22','ir.projectmanager.preview23','ir.projectmanager.preview24','ir.projectmanager.preview25','ir.projectmanager.preview26','ir.projectmanager.preview27','ir.projectmanager.preview28') and shell('getprop','ro.kernel.qemu') == '1'
    api = int(shell('getprop','ro.build.version.sdk'))
    for allow in [False,True]:
        if allow:
            assert shell('pm','clear',pkg) == 'Success'
        shell('am','start','-W','-n',pkg+'/ir.projectmanager.MainActivity')
        for label in ['Set up reminders and voice','Request missing permissions']:
            shell('input','tap',*find(label))
        for _ in range(2 if api >= 33 else 1):
            answer(allow)
        find('Microphone: allowed' if allow else 'Microphone: not granted')
        dump = shell('dumpsys','package',pkg)
        for name in ['RECORD_AUDIO'] + (['POST_NOTIFICATIONS'] if api >= 33 else []):
            assert f'android.permission.{name}: granted={str(allow).lower()}' in dump, name
        shell('input','tap',*find('Close'))
        find('Start with voice')
        time.sleep(0.5)
        new_task_pos = find('New task')
        shell('input','tap',*new_task_pos)
        if api == 28:
            from editor_pressure import probe
            time.sleep(1.0)
            for retry in range(2):
                try:
                    probe('no')
                    break
                except RuntimeError as err:
                    if retry == 1:
                        raise
                    time.sleep(0.5)
                    if 'No editor' in str(err):
                        shell('input','tap',*new_task_pos)
            shell('input','text','pm6789')
            probe('yes')
        else:
            find('What needs doing?')
        print(f'::notice::API {api} runtime permissions allow={allow}: native prompts, OS state and task editor verified')


if __name__ == '__main__':
    def report(typ, value, tb):
        print(f"::error::Permission setup: {typ.__name__}: {value}")
        tree = ElementTree.fromstring(adb("exec-out", "cat", "/sdcard/voice.xml"))
        print("::notice::Screen: " + str([n.get("text") for n in tree.iter("node") if n.get("text")])[:900])
    sys.excepthook = report
    test()
