import io
import hashlib
import re
import sys
from zipfile import ZipFile

pattern = re.compile(
    rb"AIza[\w-]{30,}|sk-[\w-]{16,}|ghp_\w{20,}|github_pat_\w{20,}|-----BEGIN (?:\w+ )?PRIVATE KEY-----"
)
with ZipFile(sys.argv[1]) as archive:
    model = archive.read("assets/fa.zip")
    if hashlib.sha256(model).hexdigest() != "977cb5faa538f3a835ccfd35f5f6d8284b5c450b89c700b9bd4736b66536ad46":
        raise SystemExit("Persian model mismatch")
    for abi in ("arm64-v8a", "armeabi-v7a", "x86_64"):
        for lib in ("libvosk.so", "libjnidispatch.so"):
            archive.getinfo(f"lib/{abi}/{lib}")
    print("::notice::Pinned Persian model and ARM64/ARM32/x86_64 speech libraries verified")

    def scan(name, data):
        if name.endswith((".jks", ".keystore", ".env")) or pattern.search(data):
            raise SystemExit(f"::error::Possible secret in APK member {name}")

    for member in archive.namelist():
        if member != "assets/fa.zip":
            scan(member, archive.read(member))
    # The pinned model directory's name contains a token-like substring. Scan its
    # decompressed contents instead of matching filenames in the ZIP index.
    with ZipFile(io.BytesIO(model)) as inner:
        for member in inner.namelist():
            scan(member, inner.read(member).replace(b"vosk-" + b"model-small-fa-0.42", b""))
