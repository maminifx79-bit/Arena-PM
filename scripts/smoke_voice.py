"""Exercise the actual minified JNA binding and microphone on an offline emulator."""
import os
import re
import sys
import subprocess
import time
from xml.etree import ElementTree


def adb(*args):
    return subprocess.check_output(['adb', *args], text=True, timeout=20).strip()


def find(label, timeout=40):
    deadline = time.monotonic() + timeout
    package = os.getenv('PM_TEST_PACKAGE', 'ir.projectmanager.preview2')
    visible_packages = set()
    while time.monotonic() < deadline:
        if 'dumped' not in adb('shell', 'uiautomator', 'dump', '/sdcard/voice.xml').lower():
            continue
        tree = ElementTree.fromstring(adb('exec-out', 'cat', '/sdcard/voice.xml'))
        visible_packages = {node.get('package', '') for node in tree.iter('node')}
        for node in tree.iter('node'):
            if node.get('package') != package:
                continue
            text = node.get('text', '')
            if 'Could not prepare' in text or 'Dictation stopped' in text:
                raise RuntimeError(text)
            if label in text or label == node.get('content-desc'):
                x, y, x2, y2 = map(int, re.findall(r'\d+', node.get('bounds')))
                if x2 > x and y2 > y:
                    return str((x + x2) // 2), str((y + y2) // 2)
    raise RuntimeError(f'Not visible: {label}; last window packages: {sorted(visible_packages)}')


if __name__ == '__main__':
    sys.excepthook = lambda typ, value, tb: print(f"::error::Voice smoke test: {typ.__name__}: {value}")
    package = os.environ.get('PM_TEST_PACKAGE', 'ir.projectmanager.preview2')
    assert adb('shell', 'getprop', 'ro.kernel.qemu') == '1'
    assert adb('shell', 'settings', 'get', 'global', 'airplane_mode_on') == '1'
    adb('shell', 'pm', 'grant', package, 'android.permission.RECORD_AUDIO')
    adb('shell', 'am', 'start', '-W', '-n', package + '/ir.projectmanager.MainActivity')
    adb('shell', 'input', 'tap', *find('Voice capture'))
    find('Listening')
    adb('shell', 'input', 'tap', *find('Finish dictation'))
    find('Persian voice')
    print('::notice::Signed APK: first offline model load, microphone start and stop passed')
