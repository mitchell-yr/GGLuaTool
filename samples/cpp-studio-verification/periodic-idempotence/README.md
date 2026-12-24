# 周期写入幂等语义修复与回归

2026-12-24，针对审计发现的产品缺口修复。旧生成器在启用“旧值保护”时无条件调用
`target.patch(kExpectedOldValue, kNewValue)`：第一轮成功把 888 写成 305419896，第二轮读
到的当前值已经是 305419896，却被当作“旧值不符”返回 rc=31。这样一来周期写入只能成功
一次，与设计第 472 行“周期模块重复执行相同写入时保持幂等语义，不自动扩展为冻结器”不符。

## 语义与实现

- 普通单次、事件触发且值来源固定的写入仍使用严格 `patch`；旧值不符 rc=31，既有拒绝测试
  不掉。第一次写入后重复执行仍返回 rc=31（例如原 symbol_write 回归），没有把一次性动作
  悄悄改成冻结器。
- **周期 + 固定新值 + 旧值保护**：先读当前值；若 `current == kNewValue`，返回
  `already <值> rc=0`，不写内存；否则仍使用 `patch(kExpectedOldValue, kNewValue)`，当前值为
  其他值时仍判旧值不符，不覆盖外部变化。复位到旧值后再次执行会正常写入，证明它不是跨调用
  缓存一次成功后永远成功。
- **悬浮窗数值来源**：值是本次控件快照给出的动态目标，不再套用固定旧值常量。去掉不适用
  的 `kExpectedOldValue`，生成 `writeVerified(static_cast<...>(selected))`，每次读回选定值。
  若选择周期+控件值来源，就是作者显式选择的持续按当前控件值刷新；不选周期时仍是按事件
  写入。预览在 UI 数值来源时明确显示“旧值保护不适用于悬浮窗数值来源（按本次控件值写入
  并读回）”。
- 生成器没有改 C ABI、运行器、插件或 SDK 头；`ggtool.h` 的 `patch` 本身保持严格语义。

相关文件：[CppBaseOffsetRecipe.java](../../../app/src/main/java/mituran/gglua/tool/cppstudio/CppBaseOffsetRecipe.java)、
[CppAddressRecipe.java](../../../app/src/main/java/mituran/gglua/tool/cppstudio/CppAddressRecipe.java)、
[CppRecipeActivity.java](../../../app/src/main/java/mituran/gglua/tool/cppstudio/CppRecipeActivity.java)、
新增确定性基准 [base_offset_periodic.cpp](../../cpp-authoring/recipe/base_offset_periodic.cpp)。

## 验证结果

- **JVM**：46 suites / 299 tests，0 失败、0 错误、0 跳过。新增 2 项测试覆盖基址与两类地址
  配方的周期固定写入生成、非周期不含跳过分支、复位后可写、控件动态值不生成固定旧值
  `patch`；`CppControlRecipeTest` 逐字比对新增周期基准，生成器改坏即失败。
- **主机/NDK 严格编译**：`samples/cpp-authoring/check.ps1` 退出码 0；所有原有 host、M4A 46
  场景、拒绝用例继续通过，并显示 `android29 strict: PASS base_offset_periodic.cpp`。
- **MI 8 设备**（Android 10 / API 29，GGTool Clang 0.5.0）：重新构建的
  [AuthoringCheck](../../cpp-authoring/device/AuthoringCheck.java) 新增 `periodic_write`，经正式
  插件编译为 685,600 bytes 的 SO 并由原运行器执行。实际断言：
  1. 初始靶场下带 `arm=true` 的 tick → `updated 888 -> 305419896 rc=0`，JNI 读回 T3 变更，
     其余 target/shadow 不变；
  2. 同一模块第二次 tick → `already 305419896 rc=0`，没有再写；JNI 完整快照保持；
  3. `NativeFixture.reset()` 恢复 888 后再次 tick → 再次 `updated 888 -> 305419896 rc=0`，
     说明跳过分支没有跨调用状态缓存；
  4. 靶场复位、`arm=false` tick → `refused: 请先打开安全开关 rc=50`，快照未变；
  5. 结束复位至初始快照。
  完整设备套件 **21** 个编译模块全部通过，最终 `SDK CHECK PASS` / `INSTRUMENTATION_CODE: -1`。
  新增测试 APK 489,518 bytes，SHA-256 `9255a4088a523b738078b7b6061204bc0c25f68627d97f22a2a4000b93877852`，
  验收后已卸载。
- **最终 App**：重新构建 41,974,856 bytes，SHA-256
  `f94ed397b22d34248ad4c9a41f8fe9295917ec602b1fd19a3ec07ae7dae3389c`；安装后设备回读
  哈希一致，测试包和靶场进程均已清理。

## 证据

- [JVM 摘要](logs/jvm-summary.txt) · [完整 Gradle 回归输出](logs/gradle-jvm.txt)
- [主机/NDK 严格编译原始输出](logs/host-and-ndk-strict.txt)
- [MI 8 设备完整输出](logs/mi8-device.txt)
- [源码/产物 SHA-256](logs/sha256.txt)

## 范围

已真机执行固定值、基址偏移的 1000 ms 生成结果；导出符号/指针链的对应生成分支由 JVM
逐字/结构断言覆盖，未分别再上设备运行。动态控件值只验证了生成代码使用写后读回、不含固定
旧值 `patch`，尚未用真实悬浮窗交互跑“周期 + 滑杆”场景。多模块同项目调度和总开关执行
边界仍属于后续 11.5 项。
