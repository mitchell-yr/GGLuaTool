# C++ 进程内内存修改示例

> **历史存档，不适用于 Round 6 SDK**：本目录保存早期 `ggmemory.h` + `ggui.h` 的源码与头文件副本，只用于追溯。公共 `ggmemory.h` 已删除，当前请使用 `ggtool.h` 的 `gg::Library` / `gg::Address<T>`、`gg::Input` 与 `ggsearch.h` 的 `gg::memory`。

本目录是早期的符号改写/扫描冻结样例存档，可手动复制到设备的 `GGtool/project/` 后打开。
当前工作台的“载入模板”不再载入这两个旧示例，而是先选脚本或专业模式，再载入一个内存操作总览模块；
用法见 [`../../docs/cpp-project-studio.md`](../../docs/cpp-project-studio.md)。旧的搜索改善/基址偏移模板验收
保留在 [`../cpp-studio-verification/templates/README.md`](../cpp-studio-verification/templates/README.md) 作为历史记录。

## 文件

- `include/ggmemory.h`：header-only 进程内内存 API（应用内置副本相同）。
- `src/gold_symbol.cpp`（模块 A，单次）：用 `resolveExport` 找到 `libvmpfixture.so` 的
  `ggs_vmp_target` 数组，`writeU32` 把 `target[0]` 从 `1121` 改为 `0x00C0FFEE`。
  VMP 靶场每秒刷新界面，会把 T0 显示为 `12648430` 并变为“命中成功”。
- `src/armor_scan.cpp`（模块 B，500 ms 周期）：`findModule` 后扫描可写数据中的
  `555`，唯一命中 `target[1]` 时写入 `777777`；之后 555 不存在，就使用 `ggs_vmp_target+4`
  持续重写，模拟冻结。首次返回带 `(scan)`，后续返回 `(symbol+4)`。

## 构建与运行

1. 安装同调试签名的新版 GGtool 和 GGTool Clang 0.5.0+，安装插件后至少打开一次。
2. 在 `MemoryLab` 项目中分别点击两个模块的“编译”。它们会依赖项目的
   `include/ggmemory.h`，各生成独立 `.so` 到 `artifacts/`。
3. 使用“自动注入”选择这两个模块。把注入后的 APK 安装到已有 VMP 靶场
   `com.ggtool.vmpfixture` 的测试机（重签名不同则需先卸载原靶场），给靶场开悬浮窗权限。
4. 启动靶场，打开悬浮窗总开关：
   * A 的返回应包含 `real write ggs_vmp_target[0]=0x00C0FFEE`，靶场 T0 变为 12648430，
     状态条绿色；
   * B 首次返回包含 `scan`，之后周期返回包含 `symbol+4` 和 `real freeze
     ggs_vmp_target[1]=777777`，靶场 T1 保持 777777。
5. 发送 `am broadcast -a com.ggtool.vmpfixture.DUMP -p com.ggtool.vmpfixture` 可从目标
   原生读取函数取得 `target=12648430,777777,...`，这是独立于模块输出的验证通道。

## 自己写真实修改模块

```cpp
#include <cstdint>
#include <string>
#include "ggmemory.h"

int gg_user_entry(const std::string &input, std::string &output) {
    (void)input;
    using namespace ggtool::memory;
    const auto base = resolveExport("libtarget.so", "g_player");
    if (!base) { output = lastError(); return 1; }
    // 假设 g_player 为结构体，gold 位于偏移 0x18；请用真实目标的结构/偏移替换。
    if (!writeU32(base + 0x18, 999999u)) { output = lastError(); return 2; }
    output = "written at " + hexString(base + 0x18);
    return 0;
}
```

`ggmemory.h` 提供 `findModule`（解析 `/proc/self/maps`，取已加载库 load bias 和区域）、
`resolveExport`（`dlsym` 导出符号）、`readMemory`/`writeMemory`、类型化
`readValue`/`writeValue`、`scanValue32` 与 `lastError`。写只读映射时会临时
`mprotect` 后恢复；这受目标进程的 Android UID/SELinux 策略限制。它不附加其他进程，
不需要 root，也不提供 GameGuardian 专用接口。

扫描值可能有多个命中，符号地址/结构偏移也只对对应版本库有效：务必在写入前用
`readU32`/`readU64` 校验候选并做读回确认。只在自有测试目标上调试注入与内存修改。
