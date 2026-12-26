"""Deterministic editor stress, complementary to unrestricted Monkey."""
import os
import sys
import xml.etree.ElementTree as ET
from smoke_voice import adb, find


def probe(exact):
    result = adb('shell','am','instrument','-w','-e','exact',exact,'qa.pmprobe/.Probe')
    if 'INSTRUMENTATION_CODE: -1' not in result:
        raise RuntimeError('Editor text or focus probe failed: ' + result[-150:])


def check_editor(package, expected):
    if adb('shell','getprop','ro.build.version.sdk') == '28':
        return probe('yes')
    find(expected)
    nodes = ET.fromstring(adb('exec-out', 'cat', '/sdcard/voice.xml'))
    if not any(n.get('package') == package and n.get('class') == 'android.widget.EditText'
               and n.get('text') == expected for n in nodes.iter('node')):
        raise RuntimeError('The editor lost or changed the sentinel text')


def run():
    package = os.environ['PM_TEST_PACKAGE']
    if (package not in ('ir.projectmanager.preview6','ir.projectmanager.preview8','ir.projectmanager.preview9','ir.projectmanager.preview10','ir.projectmanager.preview11','ir.projectmanager.preview12','ir.projectmanager.preview13','ir.projectmanager.preview14','ir.projectmanager.preview15','ir.projectmanager.preview16','ir.projectmanager.preview17','ir.projectmanager.preview18','ir.projectmanager.preview19','ir.projectmanager.preview20','ir.projectmanager.preview21','ir.projectmanager.preview22','ir.projectmanager.preview23','ir.projectmanager.preview24','ir.projectmanager.preview25','ir.projectmanager.preview26','ir.projectmanager.preview27','ir.projectmanager.preview28') or adb('shell','getprop','ro.kernel.qemu') != '1'
            or adb('shell','settings','get','global','airplane_mode_on') != '1'):
        raise RuntimeError('Only on an offline preview emulator')
    launch = ['shell','am','start','-W','-n',package + '/ir.projectmanager.MainActivity']
    adb(*launch)
    find('Start with voice')
    new_task_pos = find('New task')
    adb('shell','input','tap',*new_task_pos)
    if adb('shell','getprop','ro.build.version.sdk') == '28':
        for retry in range(2):
            try:
                probe('no')
                break
            except RuntimeError as err:
                if retry == 1:
                    raise
                if 'No editor' in str(err):
                    adb('shell','input','tap',*new_task_pos)
    else:
        find('What needs doing?')
    marker = 'pm6789'
    adb('shell','input','text',marker)
    check_editor(package,marker)
    pid = adb('shell','pidof',package)
    # Insert before the last character, delete the insertion, move right.
    # 50 x 25 x 4 key presses, each consisting of DOWN and UP.
    burst = ['KEYCODE_DPAD_LEFT','KEYCODE_B','KEYCODE_DEL','KEYCODE_DPAD_RIGHT'] * 25
    for i in range(50):
        adb('shell','input','keyevent',*burst)
        if i % 10 == 9:
            print(f'::notice::Checking after {(i+1)*200} events',flush=True)
            check_editor(package,marker)
            adb('shell','input','keyevent','KEYCODE_HOME')
            adb(*launch)
            print('::notice::Verifying resumed editor',flush=True)
            check_editor(package,marker)
            if adb('shell','pidof',package) != pid:
                raise RuntimeError('Process restarted during editing')
            print(f'::notice::{200*(i+1)} key events; text and process verified after resume')
    events = adb('logcat','-b','events','-d')
    if any(package in line and ('am_anr' in line or 'am_crash' in line) for line in events.splitlines()):
        raise RuntimeError('App crash or ANR in event log')


if __name__ == '__main__':
    sys.excepthook = lambda typ, value, tb: print(f'::error::Editor pressure: {typ.__name__}: {str(value)[:300]}')
    run()
