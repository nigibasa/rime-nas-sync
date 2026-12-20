# SPDX-License-Identifier: GPL-3.0-or-later
"""Generate clean Rime profiles from an unmodified, checksummed Wanxiang Lite release."""
from pathlib import Path
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED
import argparse
import hashlib
import io
import urllib.request

ROOT = Path(__file__).resolve().parent
URL = "https://github.com/amzxyz/rime-wanxiang/releases/download/v18.4.1/rime-wanxiang-lite.zip"
SHA256 = "5da07fe83b286e389ba1aa936f392e69e3599ee1d72e0762944d4285dee562a8"
FIXED = (2026, 12, 20, 0, 0, 0)


def load(base):
    if base:
        data = base.read_bytes()
    else:
        with urllib.request.urlopen(URL, timeout=150) as response:
            data = response.read()
    if hashlib.sha256(data).hexdigest() != SHA256:
        raise ValueError("Expected the official v18.4.1 rime-wanxiang-lite.zip")
    shared = {}
    with ZipFile(io.BytesIO(data)) as z:
        for name in z.namelist():
            if name.endswith("/") or name in ("wanxiang_t9i.schema.yaml", "lua/data/predict.userdb.txt"):
                continue
            if name.startswith(("dicts/", "lua/", "opencc/")) or (
                "/" not in name and name.endswith((".yaml", "version.txt"))
            ):
                shared[name] = z.read(name)
    shared["dicts/cuoyin.dict.yaml"] = shared["dicts/cuoyin.lite.dict.yaml"]
    shared["RIME-SOURCES.md"] = (ROOT / "SOURCES.md").read_bytes()
    shared["OpenCC-Apache-2.0.txt"] = (ROOT / "OpenCC-Apache-2.0.txt").read_bytes()
    return shared


def build(shared, platform, out):
    files = shared.copy()
    phone = platform == "android"
    if phone:
        del files["weasel.yaml"]
        files["trime.yaml"] = (ROOT / "android/trime.yaml").read_bytes()
        files["lua/candidate_preview.lua"] = (ROOT / "android/candidate_preview.lua").read_bytes()
        files["Trime-GPL-3.0.txt"] = (ROOT / "Trime-GPL-3.0.txt").read_bytes()
    for settings in sorted((ROOT / platform).glob("*.custom.yaml")):
        files[settings.name] = settings.read_bytes()
    for name in files:
        if name.startswith(("/", "sync/", "build/")) or ".." in name.split("/") or "\\" in name:
            raise ValueError("Invalid relative name")
        if name in {"installation.yaml", "user.yaml"} or name.endswith((".gram", ".userdb.txt", ".db")):
            raise ValueError("Unexpected runtime file")
    out.mkdir(parents=True, exist_ok=True)
    path = out / f"rime-nas-schema-{platform}.zip"
    with ZipFile(path, "w") as z:
        for name in sorted(files):
            info = ZipInfo(name, FIXED)
            info.compress_type = ZIP_DEFLATED
            info.create_system = 3
            info.external_attr = 0o100644 << 16
            z.writestr(info, files[name])
    with ZipFile(path) as z:
        if z.testzip() or any(z.read(n) != d for n, d in files.items()):
            raise ValueError("Bad package")
    print(hashlib.sha256(path.read_bytes()).hexdigest(), path.name)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", type=Path, help="Official ZIP, downloaded if absent")
    parser.add_argument("--out", type=Path, default=Path("dist"))
    args = parser.parse_args()
    shared = load(args.base)
    for platform in ("android", "windows"):
        build(shared, platform, args.out)
