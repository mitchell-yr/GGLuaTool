#!/usr/bin/env python3
"""Build the in-app C++ manual from the repository tutorial.

The app reader cannot open repository-relative Markdown links, so this script
flattens them to their labels and replaces the trailing file index with plain
repository paths. Code, tables and prose stay identical to the source document.
Run from any directory:

    python tools/sync_cpp_tutorial.py
"""

import argparse
from pathlib import Path
import re


ROOT = Path(__file__).resolve().parent.parent
SOURCE = ROOT / "docs" / "cpp-scripting-tutorial.md"
DESTINATION = ROOT / "app" / "src" / "main" / "assets" / "GGtutorial" / "cpp" / "manual.md"
PREVIEW = ROOT / "samples" / "cpp-authoring" / "ui_preview.cpp"
TEMPLATE = ROOT / "app" / "src" / "main" / "assets" / "cpp_sdk" / "examples" / "ui_preview.cpp"
NATIVE_BASE = ROOT / "samples" / "cpp-authoring" / "native" / "base_offset.cpp"
RECIPE = ROOT / "samples" / "cpp-authoring" / "recipe" / "base_offset.cpp"
MINIMAL = ROOT / "samples" / "cpp-authoring" / "script_minimal.cpp"
QUICK = ROOT / "samples" / "cpp-script-tutorial" / "quick_memory.cpp"
QUICK_GROUP = ROOT / "samples" / "cpp-script-tutorial" / "quick_group_memory.cpp"
UI_DEMO = ROOT / "samples" / "cpp-script-tutorial" / "ui_memory_demo.cpp"
LINK = re.compile(r"\[([^\]\n]+)\]\(([^)\n]+)\)")


def flatten_link(match: re.Match[str]) -> str:
    label, target = match.group(1), match.group(2)
    if target.startswith(("http://", "https://", "mailto:")):
        return match.group(0)
    return label


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--check", action="store_true", help="verify the offline manual and template")
    args = parser.parse_args()
    source = SOURCE.read_text(encoding="utf-8").replace("\r\n", "\n").replace("\r", "\n")
    preview = PREVIEW.read_text(encoding="utf-8").rstrip() + "\n"
    if f"```cpp\n{preview}```" not in source:
        raise SystemExit("tutorial preview differs from samples/cpp-authoring/ui_preview.cpp")
    native_base = NATIVE_BASE.read_text(encoding="utf-8").replace("\r\n", "\n").replace("\r", "\n").rstrip() + "\n"
    if f"```cpp\n{native_base}```" not in source:
        raise SystemExit("tutorial memory example differs from samples/cpp-authoring/native/base_offset.cpp")
    recipe = RECIPE.read_text(encoding="utf-8").rstrip() + "\n"
    if f"```cpp\n{recipe}```" not in source:
        raise SystemExit("tutorial recipe differs from samples/cpp-authoring/recipe/base_offset.cpp")
    for path, label in [(QUICK, "quick_memory.cpp"),
                        (QUICK_GROUP, "quick_group_memory.cpp"),
                        (UI_DEMO, "ui_memory_demo.cpp")]:
        example = path.read_text(encoding="utf-8").replace("\r\n", "\n").rstrip() + "\n"
        if f"```cpp\n{example}```" not in source:
            raise SystemExit(f"tutorial quick search example differs from samples/cpp-script-tutorial/{label}")
    marker = "\n## 相关文件\n"
    if marker not in source:
        raise SystemExit(f"missing appendix marker in {SOURCE}")
    body = source.split(marker, 1)[0].rstrip() + "\n\n"
    body = LINK.sub(flatten_link, body)
    appendix = """
## 相关文件

以下路径相对 GGtool 源码仓库，供拿到仓库或源码包时继续查阅：

- 工作台与多模块注入：`docs/cpp-project-studio.md`
- 脚本 SDK：`app/src/main/assets/cpp_sdk/ggtool.h`
- 控件回显示例：`samples/cpp-authoring/ui_preview.cpp`
- 简易模式完整源码：`samples/cpp-authoring/recipe/base_offset.cpp`
- 新版值搜索完整源码：`samples/cpp-authoring/recipe/memory_search.cpp`
- 导出符号只读及修改：`samples/cpp-authoring/recipe/symbol.cpp`、`symbol_write.cpp`
- 指针链只读及修改：`samples/cpp-authoring/recipe/pointer_chain.cpp`、`pointer_chain_write.cpp`
- 脚本模式最小示例：`samples/cpp-authoring/script_minimal.cpp`
- 正式后端示例：`samples/cpp-authoring/native/`
- 唯一整数搜索修改内置模板：`app/src/main/assets/cpp_sdk/examples/search_refine_write.cpp`
- 基址+偏移内置模板：`app/src/main/assets/cpp_sdk/examples/base_offset_write.cpp`
- 教程配套源码与运行说明：`samples/cpp-script-tutorial/`
- 模板真机验收记录：`samples/cpp-studio-verification/templates/README.md`
- 快捷搜索和控件写入教程示例：`samples/cpp-script-tutorial/quick_memory.cpp`、`quick_group_memory.cpp`、`ui_memory_demo.cpp`
- 悬浮窗 v2 验收记录：`samples/cpp-studio-verification/overlay-v2/README.md`
- 可选模拟测试验收记录：`samples/cpp-studio-verification/m4a-simulation/README.md`
- 统一脚本 SDK：`app/src/main/assets/cpp_sdk/ggtool.h`
- 同步搜索 SDK：`app/src/main/assets/cpp_sdk/ggsearch.h`；宿主异步句柄：`app/src/main/assets/cpp_sdk/gghost.h`
- 内存搜索完整语义：`docs/cpp-memory-search-api.md`
"""
    output = body + appendix.lstrip("\n")
    minimal = MINIMAL.read_text(encoding="utf-8").rstrip() + "\n"
    for path, content in [(DESTINATION, output), (TEMPLATE, preview), (TEMPLATE.with_name("minimal.cpp"), minimal)]:
        if args.check:
            if not path.exists() or path.read_text(encoding="utf-8") != content:
                raise SystemExit(f"out of sync: {path.relative_to(ROOT)}")
            print(f"checked {path.relative_to(ROOT)}")
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(content, encoding="utf-8", newline="\n")
            print(f"wrote {path.relative_to(ROOT)} ({len(content)} chars)")


if __name__ == "__main__":
    main()
