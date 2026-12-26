"""Paired fresh-install timings on a disposable CI emulator only, before launching the app."""
import hashlib
import pathlib
import statistics
import subprocess
import sys
import time
import zipfile


def adb(*args):
    return subprocess.check_output(['adb', *args], text=True).strip()


def profile(candidate, package):
    if adb('shell', 'getprop', 'ro.kernel.qemu') != '1':
        raise RuntimeError('Disposable emulator required')
    reference = pathlib.Path('reference.apk')
    if hashlib.sha256(reference.read_bytes()).hexdigest() != 'a777ac9351af07a297fc6aac178b6381c74e5ebd55dfae46f2ec07cb497e6fdf':
        raise ValueError('RC1 checksum mismatch')
    badging = subprocess.check_output(['aapt','dump','badging',reference], text=True)
    packages = [badging.split("package: name='")[1].split("'")[0], package]
    if package not in ('ir.projectmanager.preview2', 'ir.projectmanager.preview3', 'ir.projectmanager.preview4', 'ir.projectmanager.preview5', 'ir.projectmanager.preview6', 'ir.projectmanager.preview7','ir.projectmanager.preview8','ir.projectmanager.preview9','ir.projectmanager.preview10','ir.projectmanager.preview11','ir.projectmanager.preview12','ir.projectmanager.preview13','ir.projectmanager.preview14','ir.projectmanager.preview15','ir.projectmanager.preview16','ir.projectmanager.preview17','ir.projectmanager.preview18','ir.projectmanager.preview19','ir.projectmanager.preview20','ir.projectmanager.preview21','ir.projectmanager.preview22','ir.projectmanager.preview23','ir.projectmanager.preview24','ir.projectmanager.preview25','ir.projectmanager.preview26','ir.projectmanager.preview27','ir.projectmanager.preview28'):
        raise ValueError(package)
    paths = ['/data/local/tmp/control.apk', '/data/local/tmp/candidate.apk']
    for file, path in zip([reference, candidate], paths):
        with zipfile.ZipFile(file) as apk:
            dex = [(v.filename, v.compress_type, v.file_size) for v in apk.infolist() if v.filename.endswith('.dex')]
            print(f'::notice::{path} dex {dex}')
        adb('push', str(file), path)
    samples = [[], []]
    # Warm each package once before taking counterbalanced samples.
    for trial, i in enumerate([0, 1] + [0, 1, 1, 0] * 3):
        if adb('shell', 'pm', 'list', 'packages', packages[i]):
            raise RuntimeError('Expected clean emulator')
        start = time.monotonic_ns()
        result = adb('shell', 'pm', 'install', paths[i])
        elapsed = round((time.monotonic_ns() - start) / 1e6)
        if result != 'Success':
            raise RuntimeError(result)
        if trial >= 2:
            samples[i].append(elapsed)
        if adb('uninstall', packages[i]) != 'Success':
            raise RuntimeError('Uninstall failed')
    for path, values in zip(paths, samples):
        adb('shell', 'rm', path)
        print(f'::notice::{path} pm install median={statistics.median(values)} ms samples={values}')


if __name__ == '__main__':
    profile(pathlib.Path(sys.argv[1]), sys.argv[2])
