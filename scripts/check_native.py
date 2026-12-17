"""Reject incomplete APK architectures or 64-bit libraries unsuitable for 16 KiB pages."""
import struct
import sys
from zipfile import ZipFile, ZIP_DEFLATED

ABIS = {'armeabi-v7a': (1, 40), 'arm64-v8a': (2, 183), 'x86': (1, 3), 'x86_64': (2, 62)}
REQUIRED = {'libvosk.so', 'libjnidispatch.so', 'libandroidx.graphics.path.so', 'libsherpa-onnx-jni.so'}


def check_elf(data, abi, name):
    bits, machine = ABIS[abi]
    if data[:6] != b'\x7fELF' + bytes([bits, 1]) or struct.unpack_from('<H', data, 18)[0] != machine:
        raise ValueError(f'Incorrect ELF architecture: {name}')
    wide = bits == 2
    offset, = struct.unpack_from('<Q' if wide else '<I', data, 32 if wide else 28)
    stride, count = struct.unpack_from('<HH', data, 54 if wide else 42)
    page = 16384 if wide else 4096
    loads = 0
    for i in range(count):
        header = struct.unpack_from('<IIQQQQQQ' if wide else '<IIIIIIII', data, offset + i * stride)
        if header[0] != 1:
            continue
        loads += 1
        pos, addr = header[2:4] if wide else header[1:3]
        if header[-1] < page or (addr - pos) % page:
            raise ValueError(f'Misaligned LOAD segment: {name}')
    if not loads:
        raise ValueError(f'No LOAD segments: {name}')


def check_apk(path, abi_filter=None):
    required = {abi_filter} if abi_filter else set(ABIS)
    with ZipFile(path) as apk:
        if len(apk.namelist()) != len(set(apk.namelist())):
            raise ValueError('Duplicate archive members')
        for name in ('AndroidManifest.xml', 'resources.arsc', 'classes.dex', 'assets/fa.zip', 'assets/shenava.zip'):
            if not apk.getinfo(name).file_size:
                raise ValueError(f'Empty {name}')
        found = {}
        for member in apk.infolist():
            if not member.filename.startswith('lib/') or member.is_dir():
                continue
            _, abi, name = member.filename.split('/')
            if abi not in ABIS or member.compress_type != ZIP_DEFLATED:
                raise ValueError(f'Unexpected ABI or uncompressed library: {member.filename}')
            check_elf(apk.read(member), abi, member.filename)
            found.setdefault(abi, set()).add(name)
        if set(found) != required or any(not REQUIRED <= names for names in found.values()):
            raise ValueError(f'Incomplete native libraries: {found}')
        if apk.testzip() is not None:
            raise ValueError('APK member failed CRC verification')
    print('::notice::CRC, ELF, compression and LOAD alignment verified:', sorted(required))


if __name__ == '__main__':
    check_apk(*sys.argv[1:])
