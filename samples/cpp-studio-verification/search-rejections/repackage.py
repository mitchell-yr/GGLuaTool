"""Build a test-only one-shot fixture for zero/multiple/truncated search rejection."""
from pathlib import Path
import hashlib
import json
import zipfile

check = Path(__file__).resolve().parent
root = check.parents[2]
template = root / "samples/cpp-studio-verification/overlay-v2/UILab-periodic-injected.apk"
artifacts = check / "artifacts"
outdir = root / "build/search-rejections"
outdir.mkdir(parents=True, exist_ok=True)
modules = [
    ("m_search_zero", "零命中探针", "libggm_m_search_zero.so", "search_zero.so"),
    ("m_search_multi", "多命中探针", "libggm_m_search_multi.so", "search_multi.so"),
    ("m_search_trunc", "截断探针", "libggm_m_search_trunc.so", "search_trunc.so"),
]
with zipfile.ZipFile(template) as src:
    entries = {info.filename: src.read(info) for info in src.infolist()}
    old = json.loads(entries["assets/ggtool_inject.json"])
    for name, expected in {
        "classes2.dex": "b477daf01b8aec556d6ba6321f8913e51cc06fc1ef5b03039fa8f551643843ee",
        "lib/arm64-v8a/libggtool_runtime.so": "a2332e8c305c5a3077803eff0ee628e8cd34d42a03c16ee1ae1153ea3b77f4c9",
    }.items():
        if hashlib.sha256(entries[name]).hexdigest() != expected:
            raise SystemExit(f"template runtime mismatch {name}")
    config = json.loads(json.dumps(old))
    config["modules"] = [
        {"id": module_id, "name": display, "library": library, "enabled": True, "intervalMs": 0}
        for module_id, display, library, _ in modules
    ]
    config["overlay"]["title"] = "搜索拒绝验收"
    config_bytes = json.dumps(config, ensure_ascii=False, indent=2).encode("utf-8")
    (artifacts / "config.json").write_bytes(config_bytes)
    output = outdir / "search-rejections-unsigned.apk"
    with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED) as dst:
        for name, data in entries.items():
            if name.startswith("META-INF/") or name.startswith("lib/arm64-v8a/libggm_"):
                continue
            info = src.getinfo(name)
            zi = zipfile.ZipInfo(name, date_time=info.date_time)
            zi.compress_type = info.compress_type
            zi.external_attr = info.external_attr
            dst.writestr(zi, config_bytes if name == "assets/ggtool_inject.json" else data)
        for _, _, library, source in modules:
            zi = zipfile.ZipInfo(f"lib/arm64-v8a/{library}", date_time=(2026, 12, 24, 0, 0, 0))
            zi.compress_type = zipfile.ZIP_DEFLATED
            zi.external_attr = 0o100644 << 16
            dst.writestr(zi, (artifacts / source).read_bytes())
print(output)
