#!/usr/bin/env python3
"""Count known package and asset names in an APK. Renamed or copied code can escape this check."""

import argparse
import re
import struct
import sys
import zipfile
from collections import Counter

PACKAGES = (
    "com.apk.axml", "com.reandroid.arsc", "mituran.gglua.tool.apktools", "neoe",
    "zhao.arsceditor", "com.android.tools.smali", "org.spongycastle",
    "io.github.rosemoe.sora", "j$", "org.junit", "junit",
)
FORMATTER = "assets/luaformatter.jar"
SMALI = "assets/smali/"
EXCLUDED = ("com.apk.axml", "neoe", FORMATTER)
REQUIRED_CLASSES = {
    "LuaIndent": b"Lmituran/gglua/tool/luaTool/LuaIndent;",
    "AndroidManifestBlock": b"Lcom/reandroid/arsc/chunk/xml/AndroidManifestBlock;",
    **{name: f"Lmituran/gglua/tool/apktools/{name};".encode() for name in (
        "ModifierActivity", "FunctionManagerActivity", "ManifestModifier", "ApkModifier",
        "ArscEditor", "DexModifier", "ScriptEmbedder", "GgFunctionAdder", "apksign/ApkSignerWrapper",
    )},
}
REQUIRED = tuple("assets/licenses/" + name for name in (
    "Apache-2.0.txt", "LGPL-2.1.txt", "LuaJ.txt", "unluac.txt", "lua.tmbundle.txt", "better-cpp-syntax.txt",
)) + ("assets/smali/96/scriptEmbed96.smali", "assets/smali/101/scriptEmbed101.smali")


def class_names(data):
    """Follow class_defs -> type_ids -> string_ids to avoid counting references."""
    if not re.fullmatch(rb"dex\n0(?:35|37|38|39|40)\0", data[:8]):
        raise ValueError("unsupported DEX header")

    def uint(offset):
        return struct.unpack_from("<I", data, offset)[0]

    if uint(32) != len(data) or uint(36) != 112 or uint(40) != 0x12345678:
        raise ValueError("invalid DEX header")
    strings, string_offset, types, type_offset = struct.unpack_from("<4I", data, 56)
    classes, class_offset = struct.unpack_from("<2I", data, 96)
    for i in range(classes):
        type_id = uint(class_offset + 32 * i)
        if type_id >= types:
            raise ValueError("invalid class type index")
        name_id = uint(type_offset + 4 * type_id)
        if name_id >= strings:
            raise ValueError("invalid class descriptor index")
        pos = uint(string_offset + 4 * name_id)
        while data[pos] & 128:  # skip the ULEB128 string length
            pos += 1
        pos += 1
        yield data[pos:data.index(b"\0", pos)]


def inspect(apk):
    prefixes = {pkg: b"L" + pkg.replace(".", "/").encode() + b"/" for pkg in PACKAGES}
    exact = {desc: key for key, desc in REQUIRED_CLASSES.items()}
    counts = Counter()
    dex_count = 0
    with zipfile.ZipFile(apk) as archive:
        for entry in archive.infolist():
            name = entry.filename
            if re.fullmatch(r"classes[0-9]*\.dex", name):
                dex_count += 1
                for desc in class_names(archive.read(entry)):
                    if desc in exact:
                        counts[exact[desc]] += 1
                    for pkg, prefix in prefixes.items():
                        if desc.startswith(prefix):
                            counts[pkg] += 1
                            break
            elif name == FORMATTER or (name in REQUIRED and entry.file_size > 0):
                counts[name] += 1
            if name.startswith(SMALI) and not entry.is_dir():
                counts[SMALI] += 1
    if not dex_count:
        raise ValueError("APK contains no classes*.dex")
    return counts


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk")
    parser.add_argument("--review", action="store_true",
                        help="check unified APK tools, old dependencies and required licenses")
    args = parser.parse_args()
    try:
        counts = inspect(args.apk)
    except (OSError, zipfile.BadZipFile, ValueError, IndexError, struct.error) as exc:
        parser.error(str(exc))
    for key in (*PACKAGES, FORMATTER, SMALI, *REQUIRED_CLASSES, *REQUIRED):
        print(f"{key:<32} {counts[key]}")
    found = [key for key in EXCLUDED if counts[key]]
    if args.review:
        missing = [key for key in (*REQUIRED_CLASSES, *REQUIRED, "com.android.tools.smali", "org.spongycastle") if not counts[key]]
        if found:
            print("Unexpected in unified APK: " + ", ".join(found), file=sys.stderr)
        if missing:
            print("Missing from unified APK: " + ", ".join(missing), file=sys.stderr)
        if found or missing:
            return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
