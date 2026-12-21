#!/usr/bin/env python3
"""Create a local Android release keystore and GitHub Actions signing bundle.

Requires JDK keytool on PATH. The generated private key and bundle stay local;
this script does not upload, print, or commit either file.
"""
from __future__ import annotations

import base64
import json
import os
import secrets
import shutil
import subprocess
import sys
from pathlib import Path


def main() -> int:
    keytool = shutil.which("keytool")
    if not keytool:
        print("ERROR: keytool was not found. Install a JDK (Java 17 or newer) and retry.", file=sys.stderr)
        return 1

    output_dir = Path(sys.argv[1]).expanduser().resolve() if len(sys.argv) > 1 else Path.cwd()
    output_dir.mkdir(parents=True, exist_ok=True)
    keystore = output_dir / "nnbbot-release.p12"
    bundle_file = output_dir / "ANDROID_SIGNING_BUNDLE.txt"
    if keystore.exists() or bundle_file.exists():
        print("ERROR: output file already exists. Move it to a secure backup or choose another directory.", file=sys.stderr)
        return 1

    password = secrets.token_urlsafe(36)
    command = [
        keytool, "-genkeypair", "-noprompt",
        "-keystore", str(keystore),
        "-storetype", "PKCS12",
        "-alias", "nnbbot-release",
        "-keyalg", "RSA",
        "-keysize", "3072",
        "-validity", "10000",
        "-dname", "CN=NNBBot Release,O=NNBBot",
        "-storepass:env", "NNBBOT_KEY_PASSWORD",
        "-keypass:env", "NNBBOT_KEY_PASSWORD",
    ]
    environment = os.environ.copy()
    environment["NNBBOT_KEY_PASSWORD"] = password
    try:
        subprocess.run(command, check=True, stdout=subprocess.DEVNULL, env=environment)
        os.chmod(keystore, 0o600)
        bundle = {
            "keystoreBase64": base64.b64encode(keystore.read_bytes()).decode("ascii"),
            "storePassword": password,
            "keyPassword": password,
            "keyAlias": "nnbbot-release",
            "storeType": "PKCS12",
        }
        bundle_file.write_text(json.dumps(bundle, separators=(",", ":")) + "\n", encoding="utf-8")
        os.chmod(bundle_file, 0o600)
    except Exception:
        keystore.unlink(missing_ok=True)
        bundle_file.unlink(missing_ok=True)
        raise

    print("Created local signing files:")
    print(f"  Keystore: {keystore}")
    print(f"  GitHub secret payload: {bundle_file}")
    print("Next: securely back up BOTH files, then paste the complete bundle file contents")
    print("into GitHub Actions repository secret ANDROID_SIGNING_BUNDLE.")
    print("Never commit either file, attach them to an issue, or send them in chat.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
