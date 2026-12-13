import re
import sys
from zipfile import ZipFile

pattern = re.compile(
    rb"AIza[\w-]{30,}|sk-[\w-]{16,}|ghp_\w{20,}|github_pat_\w{20,}|-----BEGIN (?:\w+ )?PRIVATE KEY-----"
)
with ZipFile(sys.argv[1]) as archive:
    for member in archive.namelist():
        if member.endswith((".jks", ".keystore", ".env")) or pattern.search(
            archive.read(member)
        ):
            raise SystemExit("Possible secret in APK")
