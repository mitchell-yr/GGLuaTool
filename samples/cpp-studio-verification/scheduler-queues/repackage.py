"""Build test-only multi-module fixture APKs for scheduler verification.

The shell is the previously verified UILab periodic fixture. Its launcher dex,
current bridge dex and runtime are retained; only the module list and module
.so files are replaced. Outputs are unsigned and must not be used as product
builds. The checked-in module binaries were produced by GGTool Clang through
AuthoringCheck on the test device.
"""
from pathlib import Path
import hashlib
import json
import zipfile

check = Path(__file__).resolve().parent
root = check.parents[2]
template = root / "samples/cpp-studio-verification/overlay-v2/UILab-periodic-injected.apk"
artifacts = check / "artifacts"
configs = artifacts / "configs"
outdir = root / "build/scheduler-queues"
configs.mkdir(parents=True, exist_ok=True)
outdir.mkdir(parents=True, exist_ok=True)

SCENARIOS = {
    "cadence": (
        "调度排队验收",
        [
            ("m_500_adv", "高级 SDK · 500 ms", "libggm_m_500_adv.so", 500, "sched_a.so"),
            ("m_1000_legacy", "旧式手写 · 1000 ms", "libggm_m_1000_legacy.so", 1000, "sched_b_legacy.so"),
            ("m_2000_adv", "高级 SDK · 2000 ms", "libggm_m_2000_adv.so", 2000, "sched_c.so"),
        ],
    ),
    "inflight": (
        "执行中关闭验收",
        [("m_inflight", "执行中关闭探针", "libggm_m_inflight.so", 2000, "inflight_probe.so")],
    ),
    "version-v1": (
        "重注入版本验收",
        [("m_vercheck", "重注入版本探针", "libggm_m_vercheck.so", 0, "version_v1.so")],
    ),
    "version-v2": (
        "重注入版本验收",
        [("m_vercheck", "重注入版本探针", "libggm_m_vercheck.so", 0, "version_v2.so")],
    ),
}

with zipfile.ZipFile(template) as src:
    entries = {info.filename: src.read(info) for info in src.infolist()}
    template_names = list(entries)
    old = json.loads(entries["assets/ggtool_inject.json"])
    for name, expected in {
        "classes2.dex": "b477daf01b8aec556d6ba6321f8913e51cc06fc1ef5b03039fa8f551643843ee",
        "lib/arm64-v8a/libggtool_runtime.so": "a2332e8c305c5a3077803eff0ee628e8cd34d42a03c16ee1ae1153ea3b77f4c9",
    }.items():
        actual = hashlib.sha256(entries[name]).hexdigest()
        if actual != expected:
            raise SystemExit(f"template runtime mismatch {name}: {actual}")
    for name in (artifacts / "sched_a.so", artifacts / "sched_b_legacy.so", artifacts / "sched_c.so",
                 artifacts / "inflight_probe.so", artifacts / "version_v1.so", artifacts / "version_v2.so"):
        if not name.is_file():
            raise SystemExit(f"missing plugin-compiled module: {name}")

    for scenario, (title, modules) in SCENARIOS.items():
        config = json.loads(json.dumps(old))
        config["modules"] = [
            {"id": module_id, "name": display, "library": library, "enabled": True, "intervalMs": interval}
            for module_id, display, library, interval, _ in modules
        ]
        config["overlay"]["title"] = title
        config_bytes = json.dumps(config, ensure_ascii=False, indent=2).encode("utf-8")
        (configs / f"{scenario}.json").write_bytes(config_bytes)
        libraries = {f"lib/arm64-v8a/{library}": artifacts / source
                     for _, _, library, _, source in modules}
        output = outdir / f"{scenario}-unsigned.apk"
        with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED) as dst:
            for name in template_names:
                if name.startswith("META-INF/") or name.startswith("lib/arm64-v8a/libggm_"):
                    continue
                data = config_bytes if name == "assets/ggtool_inject.json" else entries[name]
                info = src.getinfo(name)
                zi = zipfile.ZipInfo(name, date_time=info.date_time)
                # Android 11+ rejects a compressed resources.arsc when targetSdk >= 30.
                zi.compress_type = info.compress_type
                zi.external_attr = info.external_attr
                dst.writestr(zi, data)
            for name, path in libraries.items():
                zi = zipfile.ZipInfo(name, date_time=(2026, 12, 24, 0, 0, 0))
                zi.compress_type = zipfile.ZIP_DEFLATED
                zi.external_attr = 0o100644 << 16
                dst.writestr(zi, path.read_bytes())
        print(scenario, output)
