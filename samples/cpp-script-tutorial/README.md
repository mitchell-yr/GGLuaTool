# C++ 模块编写教程：配套示例

主教程在 [`docs/cpp-scripting-tutorial.md`](../../docs/cpp-scripting-tutorial.md)。本目录保存教程里的完整源码、可以单独运行的主机侧协议测试，以及本轮实际执行的检查日志。

## 文件

| 文件 | 用途 |
| --- | --- |
| [`hello.cpp`](hello.cpp) | 最小入口，只回显 `input` 并返回 `0` |
| [`ui_memory_demo.cpp`](ui_memory_demo.cpp) | 第 4 节的完整示例：`gg::Input` 的 `arm`/`speed`/`note`/`apply` 四个控件 → `Library::symbol` + `Address::writeVerified` 写入并读回 T1 |
| [`quick_memory.cpp`](quick_memory.cpp) | 第 2.5 节：`gg::memory::replaceUnique` 查找唯一 U32、复核旧值、写入并读回 T0 |
| [`quick_group_memory.cpp`](quick_group_memory.cpp) | 第 2.5 节：`findGroup` 联合匹配三种字段，再用 `Found::read/patch(8)` 修改 T2 |
| [`tests/ui_flow_test.cpp`](tests/ui_flow_test.cpp) | 主机侧协议测试，用实际 `ggui=2` 形状检查 `gg::Input` 的按钮点击、纯 tick、其他按钮、`overlay-on` 旧输入、损坏 JSON |
| [`logs/strict-compile.txt`](logs/strict-compile.txt) | 三个 C++ 文件用 Android NDK aarch64 clang++ 严格编译成功 |
| [`logs/quick-memory-strict-compile.txt`](logs/quick-memory-strict-compile.txt) | 两个便捷搜索示例的 Android 29 / arm64 严格编译成功输出 |
| [`logs/round6-sdk-strict-compile.txt`](logs/round6-sdk-strict-compile.txt) | Round 6 统一 SDK 后教程示例、内置模板与主机测试的回归输出 |
| [`logs/ui-flow-test.txt`](logs/ui-flow-test.txt) | 主机侧编译器版本、编译/执行结果 |
| [`SHA256SUMS.txt`](SHA256SUMS.txt) | 本目录教程示例文件的 SHA-256 清单 |

## 复现方法

### 在 GGtool 里运行

`hello.cpp` 可以单独作为一个源码模块。`ui_memory_demo.cpp` 需要按教程 4.1 在样式编辑器创建下列控件；它们有固定的事件名和键，改了源码中的对应字符串，或改了键但没改源码，都不会命中：

| 控件类型 | 显示标签 | C++ 键 | 事件名 | 设置 |
| --- | --- | --- | --- | --- |
| `toggle` | 允许写入 | `arm` | `change` | 默认 false |
| `slider` | 写入值 | `speed` | `change` | 0–100，步长 5，默认 75 |
| `input` | 备注 | `note` | `change` | text，默认空 |
| `button` | 应用一次 | `apply` | `click` | 主按钮 |

保留 `modules` 列表控件；保存方案，把模块设为每 1000 ms 重复（或单次；按钮事件同样能触发），重新注入并安装。**只对自有 `libvmpfixture.so` 靶场使用此示例**：它解析导出数组 `ggs_vmp_target`，把 `[1]` 从默认 555 写成滑杆当前值（默认 75），要求 `arm` 为真且点击 `apply`，写入后读回相等才返回 `0`。

预期行为（不是本轮真机日志，见下文“验证范围”）：

```text
ui-demo: idle arm=0 speed=75 note=...        # 周期 tick 或控件 change
ui-demo: applied T1 555 => 75 @0x... note=... # arm=true 后点击 apply，随后包装层追加 rc=0
ui-demo: refused, arm is OFF                 # arm=false 时点击，rc=3，不写内存
ui-demo: speed out of range (expected 0..100) # 把滑杆范围放开后仍由源码拒绝，rc=2
```

### 在电脑上编译和运行测试

严格编译（本次实际使用了 NDK r27.3.13390308 的 `aarch64-linux-android29-clang++`）：

```powershell
$ndk = 'C:\Users\21851\AppData\Local\Android\Sdk\ndk\27.3.13390308'
$cxx = "$ndk\toolchains\llvm\prebuilt\windows-x86_64\bin\aarch64-linux-android29-clang++.cmd"
$inc = 'C:\ggtool\app\src\main\assets\cpp_sdk'
$out = Join-Path $env:TEMP 'ggtool-tutorial-objects'
New-Item -ItemType Directory -Force -Path $out | Out-Null
foreach ($src in 'hello.cpp', 'ui_memory_demo.cpp', 'tests\ui_flow_test.cpp') {
    & $cxx -std=c++17 -O2 -Wall -Wextra -Werror -fPIC -I $inc `
        -c "C:\ggtool\samples\cpp-script-tutorial\$src" `
        -o (Join-Path $out ((Split-Path $src -Leaf) + '.o'))
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}
```

主机协议测试（MinGW g++ 16.2.0；路径来自本次仓库）：

```powershell
$env:PATH = 'C:\msys64\mingw64\bin;' + $env:PATH
g++ -std=c++17 -O2 -Wall -Wextra -Werror `
    -IC:\ggtool\app\src\main\assets\cpp_sdk `
    C:\ggtool\samples\cpp-script-tutorial\tests\ui_flow_test.cpp `
    -o (Join-Path $env:TEMP 'ggtool-ui-flow-test.exe')
if ($LASTEXITCODE -eq 0) { & (Join-Path $env:TEMP 'ggtool-ui-flow-test.exe') }
```

输出应为：

```text
ui-flow-test: PASS (click, tick, legacy, other button, malformed input)
```

## 本轮验证范围

- **已实际执行**：三个文件在 `aarch64-linux-android29-clang++` 下以 `-std=c++17 -O2 -Wall -Wextra -Werror -fPIC -c` 零警告编译成功，见 [`logs/strict-compile.txt`](logs/strict-compile.txt)。
- **已实际执行**：主机侧协议测试编译并运行通过，见 [`logs/ui-flow-test.txt`](logs/ui-flow-test.txt)。测试使用与 `ggui.h` 配套的 `ggui=2` 报文，包括 `arm/speed/note/apply`、`ok "A"\B` 转义、纯 tick、按钮 id 过滤、旧格式 `overlay-on` 和非法版本。
- **没有执行**：本轮没有用 GGTool Clang 在手机内把 `ui_memory_demo.cpp` 编译成新的 `.so`，没有生成新的注入包，也没有在真机上重新运行这个新示例。因此教程中的输出是流程示例，不是新的真机验收日志。
- 新示例只组合已真机验证过的两个头文件和运行器约定。之前两个内置模板的真机数据见 [`samples/cpp-studio-verification/templates/README.md`](../cpp-studio-verification/templates/README.md)；悬浮窗 v2 的控件、事件和值快照真机记录见 [`samples/cpp-studio-verification/overlay-v2/README.md`](../cpp-studio-verification/overlay-v2/README.md)。
- 本轮是文档和独立示例，不修改 App 源码、assets 内置头文件、编译插件或注入运行器，也没有重新构建 APK。

## 使用边界

`ui_memory_demo.cpp` 只写入自有 `libvmpfixture.so` 的 `ggs_vmp_target[1]`，不会自动恢复，也不适用于任意目标。先读教程第 2 节和第 5 节，理解进程内权限、符号/偏移版本依赖、唯一命中和写后读回。不要将示例中的库名、符号或数值直接用于其他应用。

## Round 5：教程搜索段同步到 `gg::memory`

主教程第 2.5 节不再把旧的浅层扫描当作推荐的搜索写法，而是先给出两个可直接放进工作台的完整模块，并说明 `gg::memory` 与底层 `gg::search::Session` 的分工：

- [`quick_memory.cpp`](quick_memory.cpp)：`gg::memory::replaceUnique<std::uint32_t>` 在可写映射里找唯一的 1121，成功才按实际旧值复核、写入 12648430 并读回；重复运行因无候选返回 `rc=21`。
- [`quick_group_memory.cpp`](quick_group_memory.cpp)：`findGroup<uint32_t>` 同时检查 `+0` 的 U32 1121、`+4` 的 U16 555 和 `+8` 的 U32 79；命中组首 T0 后，用 `Found::read<uint32_t>(8)` / `patch<uint32_t>(8, old, 777)` 只改 T2。
- 两者都只针对 GGTool 自有 `libvmpfixture.so`，并假定靶场处于初始值；它们是两条独立路线，不能在同一初值状态下先后都期待成功。`ggsearch.h` 由保存搜索类配方自动补入项目；教程也列出了 `SearchOptions`、错误、偏移边界与回滚边界。

两个新示例已用 NDK r27.3.13390308 的 `aarch64-linux-android29-clang++` 按 `-std=c++17 -O2 -Wall -Wextra -Werror -fPIC -c` 严格编译通过，原始输出在 [`logs/quick-memory-strict-compile.txt`](logs/quick-memory-strict-compile.txt)；`samples/cpp-authoring/check.ps1` 已把两者纳入 Android29 strict 编译清单。教程源文、两个示例文件与 App 内置手册由 `python tools/sync_cpp_tutorial.py --check` 交叉校验。

运行时语义的既有真机依据是 `samples/cpp-authoring/device/AuthoringCheck.java` 的 `verifyQuickFacade`：同版 `ggsearch.h` 在 MI8 / Android10 上真实编译并运行，`findUnique`、`findGroup` 和 `Found::read/patch(8)` 输出 `quick group updated 79 -> 777 rc=0`，仅 T2 改变，重复运行 `rc=21`，最终 `SDK CHECK PASS`（见[内存搜索验收记录第 6 节](../cpp-studio-verification/memory-search/README.md)）。本次教程同步未改 SDK、运行器或插件，也没有为两个新示例另做一轮真机 instrumentation；不把严格编译当成新的真机日志。

## Round 6：统一 SDK 后的教程

公共头由五个收敛为 `ggtool.h`、`ggsearch.h`、`gghost.h`。`ggui.h` 的 `Input` 合入 `ggtool.h` 的 `gg::Input`；`ggmemory.h` 原始读写收进 `ggtool.h` 内部的类型化 `Library` / `Address<T>` 后端；旧 `findUniqueU32*`、`scanValue32` 与 `value_search` 生成器删除。`gg::SearchOptions` 同时供 `gg::memory` 和 `gg::search::Session` 使用，公开别名统一为 `gg::search` / `gg::host`。

主教程 §2 改为受检的 `ggtool.h` 读写与 `gg::memory` 搜索，§3–4 改用 `gg::Input`，内嵌的 [`ui_memory_demo.cpp`](ui_memory_demo.cpp) 已改成 `gg::Library::symbol` + `Address::writeVerified`。教程的完整示例、内置模板和主机协议测试均通过 NDK Android29 严格编译，见 [`logs/round6-sdk-strict-compile.txt`](logs/round6-sdk-strict-compile.txt)；`SHA256SUMS.txt` 同步重算。

提交后复查正文，又删除了残留的旧 `gs` 别名、`lastError/readU32/writeU32` 排错说明，以及“`findUniqueU32*` 仍兼容”“旧 `value_search` 仍可打开保存”的错误口径，统一改到 `gg::Library` / `Address::read/patch/writeVerified`、`gg::Error` 与当前只保留 `value_search_v2` 的说明。已用 `python tools/sync_cpp_tutorial.py` 重新生成内置手册并重跑 382 项 JVM 测试；公共头未改，不需要重新编译 C++ 或追加真机验证。最终包与校验值见[内存搜索验收记录第 7 节](../cpp-studio-verification/memory-search/README.md)。
