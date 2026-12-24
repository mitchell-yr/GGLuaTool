#!/usr/bin/env python3
"""Build a clean, unsigned injected APK from the original fixture APK.

The original entries keep their compression methods. The revised binary
manifest comes from Apktool's rebuilt APK. New dex/native entries use ordinary
DEFLATE with no ZIP data descriptors (Android 10's installer on the test device
failed to extract a native entry using descriptors).
"""

import argparse
import os
import zipfile


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--original", required=True)
    parser.add_argument("--manifest-from", required=True)
    parser.add_argument("--bridge-dex", required=True)
    parser.add_argument("--native-library", required=True)
    parser.add_argument("--output", required=True)
    args = parser.parse_args()

    with zipfile.ZipFile(args.manifest_from) as patched:
        manifest = patched.read("AndroidManifest.xml")

    with zipfile.ZipFile(args.original) as source, zipfile.ZipFile(args.output, "w") as target:
        for info in source.infolist():
            name = info.filename
            if name.startswith("META-INF/") and (
                name.endswith((".SF", ".RSA", ".DSA", ".EC")) or name.endswith("/MANIFEST.MF")
            ):
                continue
            data = manifest if name == "AndroidManifest.xml" else source.read(name)
            copy = zipfile.ZipInfo(name, date_time=info.date_time)
            copy.compress_type = info.compress_type
            copy.external_attr = info.external_attr
            target.writestr(copy, data)

        for name, path, compression in (
            ("classes2.dex", args.bridge_dex, zipfile.ZIP_DEFLATED),
            ("lib/arm64-v8a/libggplugin.so", args.native_library, zipfile.ZIP_DEFLATED),
        ):
            if name in target.namelist():
                raise SystemExit(f"duplicate target entry: {name}")
            info = zipfile.ZipInfo(name, date_time=(2026, 1, 1, 0, 0, 0))
            info.compress_type = compression
            info.external_attr = 0o644 << 16
            with open(path, "rb") as stream:
                target.writestr(info, stream.read())

        bad = target.testzip()
        if bad is not None:
            raise SystemExit(f"bad zip entry: {bad}")
    print(os.path.getsize(args.output), args.output)


if __name__ == "__main__":
    main()
