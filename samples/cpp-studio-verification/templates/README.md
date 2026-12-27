# C++ 内存修改模板 — 载入、编译与真机验收

> 历史记录：当前“载入模板”已改为先选脚本/专业模式、每次只载入一个“内存操作总览”模块；
> 其操作目录和用法见 [`docs/cpp-project-studio.md`](../../../docs/cpp-project-studio.md)。
> 下文是旧版一次载入两个单次修改模板的验收原文，不代表当前界面和模板内容。

工具页原“内存修改示例 / 载入示例”已改为 **“内存修改模板 / 载入模板”**，一次载入两个可编辑的 C++17 模板。下面“基质”按常见说法理解为**基址（模块加载基址 module base）**。

## 模板

### 模板1 · 搜索改善修改 — `src/search_refine_write.cpp`

1. **普通搜索**：`scanValue32(module, kInitialValue, plain, 256)` 按目标当前值初筛可写段中所有 u32 候选。
2. **改善搜索**：`improveSearch()` 对每个候选读 `address+4`、`address+8`，要求它们等于 `kNeighbor1`、`kNeighbor2`，只保留满足相邻值结构的地址。结果必须恰好一个；0 个或多个都返回诊断、**不写任何地址**。
3. **修改**：核对旧值，`writeU32(target, kNewValue)` 后 `readU32` 读回，相同时才输出 `(verified)`。

默认参数区：`libvmpfixture.so`，普通搜索值 `1121`，改善相邻值 `555 / 79`，写入 `0x00C0FFEE`。靶场里 1121 在可写段仅 T0 一个匹配，所以实机诊断是 `plain=1 improved=1`；代码仍完成了相邻值约束。真实目标若有大量同值候选，改善阶段才会减少数量；若改善后不唯一，模板会停止而不是贸然写。换目标时改源码顶部参数区。

### 模板2 · 基址偏移修改 — `src/base_offset_write.cpp`

`findModule(kModuleName, module)` 返回加载基址 `module.base`；目标地址为 `module.base + kOffset`，不依赖目标当前值或搜索。先读旧 u32，再写入、读回。默认：

* 模块：`libvmpfixture.so`
* ELF 符号：`ggs_vmp_target`，`llvm-readelf -Ws` 得到 `st_value=0x3B00`
* 字段：`ggs_vmp_target[3]`，偏移 `0x3B00 + 3*4 = 0x3B0C`，初值 888
* 写入：`0x12345678`（305,419,896）

这两个参数默认值只用于本机自有靶场；其他目标需要自行确认实际库名、版本、字段偏移与宽度，偏移不对时模板会在读阶段返回错误而不会继续写。两个模板都是普通源码，载入不自动执行，编译时才由 GGTool Clang 0.5.0 构建；默认均为单次模块。

## 最终构建与证据

| 项目 | 值 |
| --- | --- |
| 最终 App | 40,878,199 bytes，SHA-256 `2e074825ee216c138cf303e546c6e5f7cdc4bb6011c688e819b82344031dd374` |
| 模板1 源码 | 3,974 bytes，SHA-256 `f96f5c0bcadc6e2defa6b5b567ad215d3a930b67262dc489ab4f0884f590059a` |
| 模板2 源码 | 2,186 bytes，SHA-256 `b978abd9f350c5f03f5907bfbb38ee0bedd1b29ca266a34343a5fe5c7220e9c5` |
| 模板1 SO | 646,760 bytes，SHA-256 `f6af8d965fe6c8faee44d34864239b8f29ca06b3d3aa80980e39d40c4b97e7b3` |
| 模板2 SO | 643,944 bytes，SHA-256 `d0edc370aced9d4f627d6a6d247dc382841b0c68142ca73467d86ed0ca6768b5` |
| 最终示例注入包 | 435,037 bytes，SHA-256 `93a989348dd18140c66b42f84b207879a3e33563fef6cb2f76e34191b4f73cf4` |
| 原始目标 APK | SHA-256 `7bb8dbb0917bd3c9c25e34035db690f280db7f70261a8a76df3ceae86c3c6cd1` |

`TemplateLab-project/` 是从最终设备拉回的完整项目：两个模板源码分别写到 `m_eb589c60.cpp` / `m_379afd0c.cpp`，与 `app/src/main/assets/cpp_sdk/examples/` 及本目录 `src/` 的命名源码逐字一致；配置的 `origin=built`、SHA 与实际 SO 文件一致，并含 `ggmemory.h`、`ggui.h`。`TemplateLab-injected-example.apk` 由最终 App 的“选择目标 APK 并自动注入”在设备内用两个最终 SO 生成。`injected-config.json` 从该 APK 的 `assets/ggtool_inject.json` 提取，两个模块 `enabled=true, intervalMs=0`。

## 界面和逐步验证

| 步骤 | 截图 / 观测 |
| --- | --- |
| 工具页文案 | 卡片标题“内存修改模板”，徽标“2 个模板”，按钮“载入模板”；说明分别覆盖搜索链和基址+偏移。见 [01](screenshots/01-tools-card.png) |
| 确认内容 | 点“载入模板”弹窗说明：普通搜索→改善搜索→修改（初筛/相邻值过滤/唯一命中再写）；基址+偏移（findModule + ELF 偏移）。见 [02](screenshots/02-load-confirm.png) |
| 实际载入 | 点击确认后从空项目生成两个有新随机 id 的源码模块“模板1 · 搜索改善修改”“模板2 · 基址偏移修改”，状态“等待编译”；自动安装 `include/ggmemory.h` 和 `include/ggui.h`。见 [03](screenshots/03-loaded-modules.png)。配置回读两个模块 `intervalMs=0`，源文件与内置资产哈希一致。 |
| 静态检查 | 两个源码在 NDK `aarch64-linux-android29-clang++ -std=c++17 -O2 -Wall -Wextra -Werror` 零警告通过，见 [logs/strict-compile.txt](logs/strict-compile.txt)。 |
| 设备编译 | 分别点两个模板的“编译”，最终截图两项“已编译”。SO 字节 646,760 / 643,944，项目 JSON 中 `origin=built`、`sha256`、`sourceSha256` 与实际文件一致。见 [04](screenshots/04-compiled.png) 和 `TemplateLab-project/cpp_project.json`。 |
| 注入前靶场 | 清空 fixture 数据并重新安装注入包后，目标显示原始 `target=1121,555,79,888,2468,1357`，悬浮窗在左上 `G`。见 [05](screenshots/05-target-before.png)。 |
| ON 后首次执行 | 点图标展开、ON 后两个单次模块串行各执行一次。悬浮窗显示两条原始结果（见 [06](screenshots/06-runtime-results.png)）。 |
| 独立读回 | 隐藏/移开悬浮窗并广播 `DUMP`：`target=12648430,555,79,305419896,2468,1357 shadow=1100,600,100,900,2500,1400`。T0 从1121→12648430（`0x00C0FFEE`），T3从888→305419896（`0x12345678`），其余与 shadow 未变。见 [07](screenshots/07-target-values.png)、[logs/fixture-dump.txt](logs/fixture-dump.txt)。 |

最终原始 logcat（`logs/runtime-templates.log`）关键两行：

```text
12-23 00:09:50.592  5574  5879 I GGToolOverlay: EXEC module=m_eb589c60 n=1 result=template-search: plain=1 improved=1 -> 0x76b3ae6b00 1121 => 12648430 (verified) rc=0
12-23 00:09:50.721  5574  5879 I GGToolOverlay: EXEC module=m_379afd0c n=1 result=template-base: base=0x76b3ae3000 + offset=0x3b0c -> 0x76b3ae6b0c 888 => 305419896 (verified) rc=0
12-23 00:09:59.892  5574  5574 I VmpFixture: DUMP target=12648430,555,79,305419896,2468,1357 shadow=1100,600,100,900,2500,1400
```

模板2地址可手算核对：`base 0x76b3ae3000 + 0x3b0c = 0x76b3ae6b0c`；模板1搜索得到的 T0 是 `0x76b3ae6b00`，二者相差 `0x0c = 12` 字节，正对应 T0→T3 的数组索引 3。模块自身读回验证与靶场独立 DUMP 一致，不是只打印日志。最终 App 单元测试仍为 **31 suites / 209 tests，0 失败 0 错误 0 跳过**；本次不修改 bridge、native 或插件。

## 使用边界

- 模板是**可编辑模板**，默认常量和偏移只对本机自有 `libvmpfixture.so` 靶场验证，不应原样用于其他目标。普通搜索对唯一候选以外的情况会拒绝写入；基址方式要求模块已加载，且偏移对应正确 ELF 版本，没有范围启发式。没有自动枚举进程、跨进程访问、root 或通用结构识别。
- 模板1的相邻值过滤只在普通搜索有多个候选时缩小范围；此靶场初筛即唯一，所以日志是 `plain=1 improved=1`，并不表示改善步骤被跳过。若结果0/非1，返回码非0且不写入。未在设备上人为构造多候选目标来验收其缩小数量，仅验证了单候选路径和“仅结果唯一才写”的代码路径结构。
- 两个模板会真实修改当前进程内存；加载/运行任何目标前应确认合法授权和地址。写入只影响该自有靶场的两个 `uint32_t`，没有声称适用于其他应用、Android版本或保护环境。
- 工具页“载入模板”会新增两个新模块；在已有同名模块的项目里重复载入会生成另一组独立源文件。旧 `samples/cpp-memory-modules/` 保留为前期符号改写/扫描冻结历史资料，当前按钮不再载入旧示例。
