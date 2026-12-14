"""Continue the offline signed voice smoke check in the note editor."""
import sys
from smoke_voice import adb, find


def tap(label):
    adb('shell', 'input', 'tap', *find(label))


if __name__ == '__main__':
    sys.excepthook = lambda typ, value, tb: print(f'::error::Note voice test: {typ.__name__}: {value}')
    assert adb('shell', 'getprop', 'ro.kernel.qemu') == '1'
    assert adb('shell', 'settings', 'get', 'global', 'airplane_mode_on') == '1'
    tap('Close')
    tap('Notes')
    tap('Dictate a note')
    tap('Stop')
    find('characters')
    tap('Save and close')
    find('New note')
    print('::notice::Offline note microphone started, stopped and editor closed')
