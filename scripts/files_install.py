"""Exercise the ordinary Files -> Package Installer route on a fresh, offline AOSP emulator."""
import re
import subprocess
import time
from xml.etree import ElementTree


def adb(*args):
    return subprocess.check_output(['adb', *args], text=True, timeout=35).strip()


def nodes():
    adb('shell', 'uiautomator', 'dump', '/sdcard/files.xml')
    root = ElementTree.fromstring(adb('exec-out', 'cat', '/sdcard/files.xml'))
    return [n for n in root.iter('node') if n.get('text') or n.get('content-desc') or n.get('class') == 'android.widget.Switch']


def click(node):
    x, y, x2, y2 = map(int, re.findall(r'\d+', node.get('bounds')))
    adb('shell', 'input', 'tap', str((x+x2)//2), str((y+y2)//2))


if __name__ == '__main__':
    assert adb('shell', 'getprop', 'ro.kernel.qemu') == '1'
    assert adb('shell', 'settings', 'get', 'global', 'airplane_mode_on') == '1'
    apk = 'Avaye-Kar-RC7.apk'
    target = 'ir.avayekar.rc7'
    assert not adb('shell', 'pm', 'list', 'packages', target)
    adb('push', 'delivery/' + apk, '/sdcard/Download/' + apk)
    adb('shell', 'am', 'start', '-W', '-a', 'android.intent.action.VIEW', '-t', 'vnd.android.document/directory', '-d', 'content://com.android.externalstorage.documents/document/primary%3ADownload')
    install = False
    for attempt in range(16):
        if adb('shell', 'pm', 'list', 'packages', target) == 'package:' + target:
            assert install
            print('::notice::Offline install from Downloads via system Files and Install confirmation succeeded')
            break
        current = nodes()
        screen = {x.get('text') or x.get('content-desc'): x for x in current}
        package = current[0].get('package') if current else ''
        print('::notice::', package, str(list(screen))[:350])
        if package == 'com.android.documentsui':
            match = next((node for name,node in screen.items() if name and 'Avaye-Kar' in name),None)
            if match is not None:
                click(match)
        elif package == 'com.android.packageinstaller':
            if 'Install' in screen:
                click(screen['Install'])
                install = True
            elif 'Settings' in screen:
                click(screen['Settings'])
        elif package == 'com.android.settings' and 'Allow from this source' in screen:
            toggle = next((n for n in current if n.get('class') == 'android.widget.Switch'),None)
            if toggle is not None and toggle.get('checked') == 'false':
                click(toggle)
            adb('shell','input','keyevent','BACK')
        time.sleep(1)
    else:
        raise SystemExit('::error::File manager installation did not complete')
