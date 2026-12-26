#!/usr/bin/env python3
"""Check a signed module set using the very same public key as the Android app."""
import base64
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
ABIS = {"arm64-v8a": (2, 183), "armeabi-v7a": (1, 40), "x86_64": (2, 62)}


def require(ok, msg):
    if not ok:
        raise SystemExit(msg)


def verify(folder, xray, awg):
    manifest = folder / "cores.json"
    code = (ROOT / "app/src/main/java/com/zen/blaster/core/CoreModules.kt").read_text()
    key = re.search(r'const val PUBLIC_KEY\s*=\s*"([a-zA-Z0-9+/=]+)"', code)
    require(key, "Не найден открытый ключ Android")
    with tempfile.TemporaryDirectory() as work:
        pub = Path(work) / "public.der"
        sig = Path(work) / "signature.der"
        pub.write_bytes(base64.b64decode(key[1], validate=True))
        sig.write_bytes(base64.b64decode((folder / "cores.json.sig").read_text().strip(), validate=True))
        subprocess.run(["openssl", "dgst", "-sha256", "-keyform", "DER", "-verify", pub,
                        "-signature", sig, manifest], check=True)

    catalog = json.loads(manifest.read_bytes())
    require(catalog["schema"] == 1, "Неизвестный формат манифеста")
    remaining = {(core, variant, abi) for core, variant in
                 [("xray", "main"), ("awg", "main"), ("awg", "legacy")] for abi in ABIS}
    for item in catalog["modules"]:
        core, variant, abi = item["core"], item["variant"], item["abi"]
        slot = (core, variant, abi)
        require(slot in remaining, f"Дубликат или неизвестный модуль {slot}")
        remaining.remove(slot)
        ver = item["version"]
        if core == "xray":
            require(ver == xray.removeprefix("v") and item["api"] == 1, "Не та версия Xray")
            name = f"xray-{ver}-{abi}"
        else:
            require(item["api"] == 2 and (variant != "main" or ver == awg), "Не та версия AWG")
            name = f"{'awg1' if variant == 'legacy' else 'awg'}-{ver}-{abi}.so"
        require(item["file"] == name and Path(name).name == name, "Неверное имя модуля")
        path = folder / name
        require(not path.is_symlink() and path.stat().st_size == item["size"], f"Размер {name}")
        with path.open("rb") as stream:
            header = stream.read(20)
            require(header[:4] == b"\x7fELF" and header[5] == 1 and
                    (header[4], int.from_bytes(header[18:20], "little")) == ABIS[abi] and
                    int.from_bytes(header[16:18], "little") == 3, f"Неверный ELF {name}")
            stream.seek(0)
            require(hashlib.file_digest(stream, "sha256").hexdigest() == item["sha256"], f"SHA-256 {name}")
    require(not remaining, f"Не хватает модулей {remaining}")
    print("Проверены подпись Android, версии, архитектуры, размеры и SHA-256 всех 9 модулей")


if __name__ == "__main__":
    verify(Path(sys.argv[1]), sys.argv[2], sys.argv[3])
