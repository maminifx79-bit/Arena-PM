"""One-time signing setup. No key material is passed in command arguments."""

import argparse
import base64
import json
import os
from pathlib import Path
import secrets
import subprocess
import tempfile

from nacl.public import PublicKey, SealedBox

REPO = "maminifx79-bit/Arena-PM"
BASE = f"repos/{REPO}/actions/secrets"
NAMES = {
    "ANDROID_KEYSTORE_B64",
    "ANDROID_KEYSTORE_PASSWORD",
    "ANDROID_KEY_ALIAS",
    "ANDROID_KEY_PASSWORD",
}


def api(path, payload=None):
    args = ["gh", "api", path]
    if payload is not None:
        args += ["-X", "PUT", "--input", "-"]
    response = subprocess.run(
        args,
        input=json.dumps(payload).encode() if payload else None,
        stdout=subprocess.PIPE,
        stderr=subprocess.DEVNULL,
    )
    if response.returncode:
        raise SystemExit(
            "GitHub Secrets operation failed. Check permissions. No values logged."
        )
    return json.loads(response.stdout or b"{}")


def existing():
    page = 1
    names = set()
    while True:
        result = api(f"{BASE}?per_page=100&page={page}")
        names.update(item["name"] for item in result["secrets"])
        if len(result["secrets"]) < 100:
            return names
        page += 1


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--initialize", action="store_true")
    args = parser.parse_args()
    if not os.environ.get("GH_TOKEN"):
        raise SystemExit("GitHub authorization required")
    public = api(BASE + "/public-key")
    if NAMES & existing():
        raise SystemExit(
            "Existing signing configuration found; refusing to overwrite it."
        )
    if not args.initialize:
        print("Read access verified. Write access not verified.")
        return
    box = SealedBox(PublicKey(base64.b64decode(public["key"])))
    with tempfile.TemporaryDirectory(dir="/tmp") as tmp:
        store = Path(tmp) / "release.jks"
        password = secrets.token_urlsafe(40)
        keypass = secrets.token_urlsafe(40)
        alias = secrets.token_hex(12)
        proc = subprocess.run(
            [
                "keytool",
                "-genkeypair",
                "-storetype",
                "JKS",
                "-keystore",
                str(store),
                "-storepass:env",
                "STORE_PASS",
                "-keypass:env",
                "KEY_PASS",
                "-alias",
                alias,
                "-dname",
                "CN=Project Manager",
                "-keyalg",
                "RSA",
                "-keysize",
                "3072",
                "-validity",
                "9132",
            ],
            env={
                "PATH": os.environ["PATH"],
                "STORE_PASS": password,
                "KEY_PASS": keypass,
                "HOME": tmp,
            },
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        if proc.returncode:
            raise SystemExit("Key generation failed")
        values = {
            "ANDROID_KEYSTORE_PASSWORD": password,
            "ANDROID_KEY_PASSWORD": keypass,
            "ANDROID_KEY_ALIAS": alias,
            "ANDROID_KEYSTORE_B64": base64.b64encode(store.read_bytes()).decode(),
        }
        for name, value in values.items():
            encrypted = base64.b64encode(box.encrypt(value.encode())).decode()
            api(
                BASE + "/" + name,
                {"key_id": public["key_id"], "encrypted_value": encrypted},
            )
        if not NAMES.issubset(existing()):
            raise SystemExit("Incomplete configuration; do not release")
    print("Signing setup complete. Temporary key removed.")


if __name__ == "__main__":
    main()
