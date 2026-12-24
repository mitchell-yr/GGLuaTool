#!/usr/bin/env python3
"""Cleanly repack an original APK with overlay bridge dex + compiled plugin .so.

Only AndroidManifest.xml is taken from Apktool's rebuilt APK. Every other
original entry is copied from the original APK with its compression method.
Old signatures are removed. New entries use ordinary DEFLATE and flag=0 (no
ZIP data descriptors), which the MI 8 Android 10 installer accepts.
"""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import zipfile


def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def next_dex_name(names):
    indexes = []
    for name in names:
        if name == "classes.dex":
            indexes.append(1)
        elif re.fullmatch(r"classes\d+\.dex", name):
            indexes.append(int(name[len("classes"):-len(".dex")]))
    if 1 not in indexes:
        raise SystemExit("original APK has no classes.dex; not an Android app APK")
    following = max(indexes) + 1
    if following < 2:
        following = 2
    candidate = f"classes{following}.dex"
    if candidate in names:
        raise SystemExit(f"unexpected dex collision: {candidate}")
    return candidate


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--original", required=True)
    parser.add_argument("--manifest-from", required=True)
    parser.add_argument("--bridge-dex", required=True)
    parser.add_argument("--native-library", required=True)
    parser.add_argument("--output", required=True)
    args = parser.parse_args()

    original = Path(args.original)
    output = Path(args.output)
    output.parent.mkdir(parents=True, exist_ok=True)
    bridge = Path(args.bridge_dex).read_bytes()
    native = Path(args.native_library).read_bytes()
    if not native.startswith(b"\x7fELF"):
        raise SystemExit("native library is not ELF")

    with zipfile.ZipFile(args.manifest_from) as patched:
        manifest = patched.read("AndroidManifest.xml")

    summary = {"dex": None, "library": "lib/arm64-v8a/libggplugin.so"}
    with zipfile.ZipFile(original) as source, zipfile.ZipFile(output, "w") as target:
        original_names = set(source.namelist())
        dex_name = next_dex_name(original_names)
        library_name = summary["library"]
        if library_name in original_names:
            raise SystemExit("original APK already contains lib/arm64-v8a/libggplugin.so; "
                             "inject from the unmodified original APK")
        summary["dex"] = dex_name

        for info in source.infolist():
            name = info.filename
            # An APK signature covers the whole archive. Remove v1 entries;
            # v2/v3 blocks disappear automatically because this is a new ZIP.
            if name.startswith("META-INF/") and (
                    name.endswith((".SF", ".RSA", ".DSA", ".EC"))
                    or name == "META-INF/MANIFEST.MF"):
                continue
            data = manifest if name == "AndroidManifest.xml" else source.read(name)
            copy = zipfile.ZipInfo(name, date_time=info.date_time)
            copy.compress_type = info.compress_type
            copy.external_attr = info.external_attr
            copy.internal_attr = info.internal_attr
            copy.create_system = info.create_system
            copy.comment = info.comment
            target.writestr(copy, data)

        for name, data in ((dex_name, bridge), (library_name, native)):
            if name in original_names:
                raise SystemExit(f"duplicate target entry: {name}")
            info = zipfile.ZipInfo(name, date_time=(2026, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            info.external_attr = 0o644 << 16
            info.create_system = 3
            target.writestr(info, data)

        bad = target.testzip()
        if bad is not None:
            raise SystemExit(f"bad output ZIP entry: {bad}")

    with zipfile.ZipFile(output) as check:
        if check.read(dex_name) != bridge:
            raise SystemExit("bridge dex readback mismatch")
        if check.read(library_name) != native:
            raise SystemExit("native library readback mismatch")
        entry = check.getinfo(library_name)
        if entry.flag_bits != 0:
            raise SystemExit(f"new native entry has unexpected ZIP flags: {entry.flag_bits}")
        summary["native_flag_bits"] = entry.flag_bits
        summary["native_compress_type"] = entry.compress_type
        summary["manifest_bytes"] = len(manifest)
        summary["bridge_dex_bytes"] = len(bridge)
        summary["bridge_dex_sha256"] = sha256(bridge)
    summary["native_bytes"] = len(native)
    summary["native_sha256"] = sha256(native)
    summary["output_bytes"] = output.stat().st_size
    summary["output_sha256"] = sha256(output.read_bytes())
    print(json.dumps(summary, ensure_ascii=False))


if __name__ == "__main__":
    main()
