"""Build a test-only injected fixture package for the overlay history check.

The container comes from the already verified overlay-v2 UILab package. Its
launcher dex, bridge dex and runtime are kept; only the acceptance module and
the injected asset JSON are replaced. The output is signed separately with the
host debug key, so it is never a production or distribution artifact.
"""
from pathlib import Path
import json
import zipfile

check = Path(__file__).resolve().parent
root = check.parents[2]
template = root / "samples/cpp-studio-verification/overlay-v2/UILab-periodic-injected.apk"
module = check / "artifacts/native_ui.so"
output = root / "build/overlay-history-check/repacked-unsigned.apk"
output.parent.mkdir(parents=True, exist_ok=True)

with zipfile.ZipFile(template) as src:
    old_config = json.loads(src.read("assets/ggtool_inject.json"))
    config = old_config
    config["modules"][0]["intervalMs"] = 1000
    overlay = config["overlay"]
    overlay["title"] = "UI 历史恢复验收"
    controls = next(p for p in overlay["pages"] if p["id"] == "page_controls")
    button = next(w for w in controls["widgets"] if w["type"] == "button")
    button["id"] = "apply"
    button["label"] = "发送到 C++"
    button["eventName"] = "click"
    speed = next(w for w in controls["widgets"] if w["id"] == "speed")
    speed["value"] = "75"
    arm = next(w for w in controls["widgets"] if w["id"] == "arm")
    arm["value"] = "false"
    config_bytes = json.dumps(config, ensure_ascii=False, indent=2).encode("utf-8")
    checked_in = (check / "artifacts/native-ui-config.json").read_bytes()
    if config_bytes != checked_in:
        raise SystemExit("generated config differs from artifacts/native-ui-config.json")

    with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED) as dst:
        for info in src.infolist():
            name = info.filename
            if name.startswith("META-INF/"):
                continue
            data = src.read(info)
            if name == "assets/ggtool_inject.json":
                data = config_bytes
            elif name == "lib/arm64-v8a/libggm_m_0a11ab01.so":
                data = module.read_bytes()
            zi = zipfile.ZipInfo(name, date_time=info.date_time)
            zi.compress_type = zipfile.ZIP_DEFLATED
            zi.external_attr = info.external_attr
            dst.writestr(zi, data)

print(output)
