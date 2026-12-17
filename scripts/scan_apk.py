import io
import hashlib
import re
import sys
from zipfile import ZipFile
from check_native import ABIS

pattern = re.compile(
    rb"AIza[\w-]{30,}|sk-[\w-]{16,}|ghp_\w{20,}|github_pat_\w{20,}|-----BEGIN (?:\w+ )?PRIVATE KEY-----"
)
SHENAVA_MODEL_SHA = "9d487fc2aa8cdb742a6e2f000be4c25e6b620faf73c9a335fdb310cc7879182e"
SHENAVA_TOKENS_SHA = "8e192963f6e666dfa5721e5cbd4710bc1ef592460a45f08cefc94b2db16a6954"

with ZipFile(sys.argv[1]) as archive:
    model = archive.read("assets/fa.zip")
    if hashlib.sha256(model).hexdigest() != "977cb5faa538f3a835ccfd35f5f6d8284b5c450b89c700b9bd4736b66536ad46":
        raise SystemExit("Persian model mismatch")
    shenava = archive.read("assets/shenava.zip")
    with ZipFile(io.BytesIO(shenava)) as s_inner:
        if hashlib.sha256(s_inner.read("model.int8.onnx")).hexdigest() != SHENAVA_MODEL_SHA:
            raise SystemExit("Shenava neural model mismatch")
        if hashlib.sha256(s_inner.read("tokens.txt")).hexdigest() != SHENAVA_TOKENS_SHA:
            raise SystemExit("Shenava tokens mismatch")
    expected = {sys.argv[2]} if len(sys.argv) == 3 else set(ABIS)
    actual = {path.split('/')[1] for path in archive.namelist() if path.startswith('lib/') and not path.endswith('/')}
    if actual != expected or not expected <= set(ABIS):
        raise SystemExit('Unexpected native architectures')
    for abi in expected:
        for lib in ("libvosk.so", "libjnidispatch.so", "libsherpa-onnx-jni.so"):
            archive.getinfo(f"lib/{abi}/{lib}")
    print("::notice::Pinned dual Persian models and speech libraries verified:", sorted(expected))

    def scan(name, data):
        if name.endswith((".jks", ".keystore", ".env")) or pattern.search(data):
            raise SystemExit(f"::error::Possible secret in APK member {name}")

    for member in archive.namelist():
        if member not in ("assets/fa.zip", "assets/shenava.zip"):
            data = archive.read(member)
            if member.startswith("classes") and member.endswith(".dex"):
                # sherpa-onnx helper presets reference sample Vosk directory names containing "sk-model-small-...".
                data = re.sub(rb"vosk-" + rb"model-small-[a-z0-9.-]+", b"", data)
            scan(member, data)
    # The pinned model directory's name contains a token-like substring. Scan its
    # decompressed contents instead of matching filenames in the ZIP index.
    with ZipFile(io.BytesIO(model)) as inner:
        for member in inner.namelist():
            scan(member, inner.read(member).replace(b"vosk-" + b"model-small-fa-0.42", b""))
    with ZipFile(io.BytesIO(shenava)) as s_inner:
        scan("tokens.txt", s_inner.read("tokens.txt"))

# A shrinker cannot infer names stored in Android notification channels. Check
# contents rather than ZIP paths, which aapt can shorten in a minified APK.
from pathlib import Path
raw = Path(__file__).resolve().parents[1] / 'android/app/src/main/res/raw'
expected_tones = {hashlib.sha256(p.read_bytes()).hexdigest() for p in raw.glob('pm_*.wav')}
with ZipFile(sys.argv[1]) as archive:
    actual_tones = {hashlib.sha256(archive.read(name)).hexdigest() for name in archive.namelist()
                    if name.endswith('.wav') and archive.getinfo(name).compress_type == 0}
if len(expected_tones) != 16 or not expected_tones <= actual_tones:
    raise SystemExit('Packaged notification tones missing or modified')
print('::notice::All 16 packaged notification tones verified by SHA-256')
