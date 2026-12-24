# 典型配方的 `/proc/self/maps` 读取次数

日期：2026-12-24。审计目标是记录生产高级 SDK 单次执行的映射读取成本，不改变现有算法或宣称性能提升。以下为对当前 `app/src/main/assets/cpp_sdk/ggtool.h` 与 `ggmemory.h` 调用链的**逐路径静态计数**，不是 wall-clock 基准；一次读取指 `detail::readMappings` 打开并解析 `/proc/self/maps` 一次。

## 成本来源

- `gg::Library::find(name)` → `ProcessBackend::findModule` → `ggmemory::findModule` → `readMappings`：**1 次**，并把该模块的各映射区域缓存在 `Library` 中；后续 `address`/`offset` 只做整数运算不读 maps。
- `Address::update/patch/writeVerified` 成功路径：写前 `read()` → `readMemory` → `mappingAt` **1 次**；`write` → `writeMemory` → `mappingAt` **1 次**；写后读回再 **1 次**，合计 **3 次**。写前旧值不符会在此提前拒绝，只计写前那 1 次。
- `Address::read` / `readPointer`：每次 **1 次**。
- `Library::symbol` → `ggmemory::resolveExport` 为取得加载路径会重新 `findModule`：额外 **1 次**；不含库定位本身。这是可优化的重复定位，本轮只计量，未改行为。
- `scanValue32` 直接遍历 `findModule` 已缓存的区域，不再读 maps；搜索后的 `patch` 才是 3 次。
- 控件配方只解析 `Context`/values，不触碰内存 SDK：**0 次**。

## 每次正常执行的计数

| 生产配方/路径 | maps 读取次数 | 说明 |
| --- | ---: | --- |
| 基址+偏移固定值单次，成功 | **4** | find 1 + patch 3 |
| 周期固定值首次 updated / 复位后再次 updated | **4** | 同单次 |
| 周期固定值再次 `already` 提前返回 | **2** | find 1 + 当前值 read 1，不写不读回 |
| 值搜索唯一命中并写入 | **4** | find 1 + 缓存区域扫描 0 + patch 3 |
| 值搜索零命中/多命中/截断拒绝 | **1** | find 1，扫描未再读 maps，不 patch |
| 导出符号读取（只读） | **3** | find 1 + resolveExport 1 + read 1 |
| 导出符号写入成功 | **5** | find 1 + resolveExport 1 + patch 3 |
| 导出符号不存在 | **2** | find 1 + resolveExport 内部 findModule 1 |
| 两级指针链只读 | **4** | find 1 + resolve 1 + 两次指针 read 2 |
| 两级指针链写入成功 | **7** | find 1 + resolve 1 + 两次指针 read 2 + patch 3 |
| 控件事件/周期回显，无内存操作 | **0** | 只解析 Context |

## 与设计约束的对应

- `Context` 在 `gg::detail::dispatch` 中构造一次，后续高级 API 通过同一 `Context::input_` 读取 values；不重复解析 JSON。
- 同一配方只调用一次 `Library::find`，地址偏移与字段偏移复用其缓存的模块区域；搜索算法仍在原候选列表上操作，复杂度未由高级封装改变。
- 缓存最长只在本次入口调用的局部 `Library` 内，不写静态地址、不跨模块调用或进程生命周期缓存。
- 旧底层的 `readMemory`/`writeMemory` 每次自行校验映射是有意保护边界；若未来要减少读取，应在单独立项中设计作用域内的映射快照与失效策略，并确保仍拒绝跨映射访问。
- 文档不把这些计数宣传为延迟或吞吐指标；它们只说明典型一次执行会打开 maps 多少次、哪些路径存在重复定位。

代码位置：[ggtool.h](../../../app/src/main/assets/cpp_sdk/ggtool.h) 的 `ProcessBackend`、`Library`、`Address`；[ggmemory.h](../../../app/src/main/assets/cpp_sdk/ggmemory.h) 的 `readMappings`、`mappingAt`、`findModule`、`resolveExport`、`readMemory`、`writeMemory`、`scanValue32`；配方基准在 [recipe/](../../cpp-authoring/recipe/)。
