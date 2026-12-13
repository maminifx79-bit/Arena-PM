"""Exercise the actual minified JNA binding and microphone on an offline emulator."""
import re
import sys
sys.excepthook = lambda typ, value, tb: print(f"::error::Voice smoke test: {typ.__name__}: {value}")
import subprocess
import time
from xml.etree import ElementTree


def adb(*args):
    return subprocess.check_output(['adb', *args], text=True, timeout=20).strip()


def find(label, timeout=40):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if 'dumped' not in adb('shell', 'uiautomator', 'dump', '/sdcard/voice.xml').lower():
            continue
        tree = ElementTree.fromstring(adb('exec-out', 'cat', '/sdcard/voice.xml'))
        for node in tree.iter('node'):
            text = node.get('text', '')
            if 'آماده نشد' in text or 'دیکته متوقف' in text:
                raise RuntimeError(text)
            if label in text or label == node.get('content-desc'):
                x, y, x2, y2 = map(int, re.findall(r'\d+', node.get('bounds')))
                return str((x + x2) // 2), str((y + y2) // 2)
    raise RuntimeError('Not visible: ' + label)


if __name__ == '__main__':
    package = 'ir.avayekar.rc7'
    assert adb('shell', 'getprop', 'ro.kernel.qemu') == '1'
    assert adb('shell', 'settings', 'get', 'global', 'airplane_mode_on') == '1'
    adb('shell', 'pm', 'grant', package, 'android.permission.RECORD_AUDIO')
    adb('shell', 'am', 'start', '-W', '-n', package + '/ir.avayekar.MainActivity')
    adb('shell', 'input', 'tap', *find('ثبت با صدا'))
    find('گوش می‌دهم')
    adb('shell', 'input', 'tap', *find('پایان گفتار'))
    find('گفتار فارسی')
    print('::notice::Signed APK: first offline model load, microphone start and stop passed')
