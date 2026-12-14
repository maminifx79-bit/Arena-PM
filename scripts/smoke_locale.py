"""Verify both language settings survive a process restart on the signed APK."""
import time
from smoke_voice import adb, find


def tap(label):
    find(label)
    time.sleep(0.35)  # let the bottom bar and system insets settle after launch
    adb('shell', 'input', 'tap', *find(label))


def launch():
    adb('shell', 'am', 'start', '-S', '-W', '-n', package + '/ir.projectmanager.MainActivity')


if __name__ == '__main__':
    import os
    import sys
    sys.excepthook = lambda typ, value, tb: print(f"::error::Locale smoke test: {typ.__name__}: {value}")
    package = os.environ.get('PM_TEST_PACKAGE', 'ir.projectmanager.preview2')
    assert adb('shell', 'getprop', 'ro.kernel.qemu') == '1'
    assert adb('shell', 'settings', 'get', 'global', 'airplane_mode_on') == '1'
    launch()
    find('Today')
    tap('Projects')
    tap('Settings')
    tap('About Project Manager')
    find('Mohammad Amini')
    tap('Close')
    tap('فارسی')
    tap('Save')
    find('تنظیمات')
    launch()
    find('امروز')
    tap('پروژه‌ها')
    tap('تنظیمات')
    tap('English')
    tap('ذخیره')
    find('Settings')
    launch()
    find('Today')
    print('::notice::Verified About, English to Persian to English, and persistence on two cold restarts')
