# 显式更新项目 SDK 副本：差异、备份与原子替换

日期：2026-12-24。审计发现已有实现只保证自动流程不覆盖用户 `ggtool.h`，编译环境又没有明确的更新副本入口和更新前备份/差异提示。

## 实现

- [`CppMemorySdk`](../../../app/src/main/java/mituran/gglua/tool/cppstudio/CppMemorySdk.java) 新增只读 `planScriptHeaderUpdate` 与显式 `updateScriptHeader`。
  - 差异计划显示项目副本 API 版本 → 内置版本、按行集合计算的新增/移除行数、将写入的备份文件名 `ggtool.h.v<旧版本>.bak`（无法识别版本为 `vunknown`）。
  - 计划阶段不写任何文件；副本与内置完全相同则拒绝并提示“已是最新内置版本”。
  - 执行时先原子写备份，再原子替换且只替换 `include/ggtool.h`；不碰 `ggui.h`、`ggmemory.h` 或源码。
  - 若拟用备份名已被占用，拒绝更新且原头、已有备份不变，避免覆盖用户自己的备份。
- [`CppProjectActivity`](../../../app/src/main/java/mituran/gglua/tool/cppstudio/CppProjectActivity.java) 的“编译环境”在已有 `ggtool.h` 时出现“更新 SDK 副本”明确操作。先显示差异/备份计划，确认按钮为“备份并更新”；提示仅替换该头、受影响模块需重编、不自动编译注入运行。更新成功提示备份文件名；取消不写。
- [`CppRecipeActivity`](../../../app/src/main/java/mituran/gglua/tool/cppstudio/CppRecipeActivity.java) 在保存配方因旧 SDK 版本不足失败时，保留输入并在“保存失败，已保留输入”对话框提供“更新 SDK 副本”按钮。点击后同样先展示差异/备份计划并二次确认；更新完成只提示再次保存，不自动保存半成品或改源码。真机 `RecipeSdkActionCheck`：旧 v0 配方保存失败→明确按钮→确认更新后 21,944 字节内置头与 `ggtool.h.v0.bak` 正确，模块数仍为 1（未自动保存），输出 `RECIPE SDK ACTION PASS`，见 [`mi30-recipe-action.txt`](logs/mi30-recipe-action.txt)。
- 原自动安装/创建配方路径仍不覆盖已有 `ggtool.h`，用户手改副本继续保留。

## 验证

[`CppSdkUpdateTest`](../../../app/src/test/java/mituran/gglua/tool/cppstudio/CppSdkUpdateTest.java) 两项通过：

1. 自定义旧 v1 副本：计划给出 v1→v2、新增/移除行数、备份名，计划后旧文件未变且无备份；确认后旧字节完整进入 `ggtool.h.v1.bak`，目标变为新内容，`ggui.h` 与 `ggmemory.h` 内容不变，版本门槛 v2 通过。
2. 没有 `ggtool.h`、已是最新、未知版本标记、备份名被占用：分别拒绝或给出 `vunknown` 计划；备份名被占用时目标旧内容和已有备份均未改变。

- 全量 JVM：**48 suites / 310 tests，0 失败、0 错误、0 跳过**。
- 主机/NDK 严格编译及既有设备证据不受影响；加入配方失败入口后的新调试包 **41,358,681 bytes**，SHA-256 `f6eecbc9970ff985b15483cde58391c08fd7e4105ecc7a7a44d5b5e0a9d0eaff`。
- 真机 UI 点验已补齐：小米 M2012K10C（Android 11 / API 30，arm64-v8a）解锁后运行隔离测试包 `SdkUpdateUiCheck`。先在工作台项目写入用户旧 v0 修改副本，真实点击编译环境→“更新 SDK 副本”；确认计划对话框显示 `API v0 → 内置 API v2`、`新增 410 行，移除 3 行`、备份名 `ggtool.h.v0.bak` 及“仅替换…不自动编译注入运行”的范围。确认前备份不存在；点“备份并更新”后 81 字节旧副本逐字节进入 `ggtool.h.v0.bak`，目标更新为内置 21,944 字节 v2，`ggui.h`/`ggmemory.h` 字节未变。原始输出 `SDK UPDATE UI PASS` / `INSTRUMENTATION_CODE: -1`，见 [`mi30-device-ui.txt`](logs/mi30-device-ui.txt) 与[实际差异/确认对话框](screenshots/sdk-update-dialog.png)。

日志：[全量 JVM](logs/gradle-jvm.txt) · [新增两项](logs/sdk-update-tests.txt) · [摘要](logs/jvm-summary.txt) · [构建](logs/gradle-assemble-debug.txt) · [哈希](logs/sha256.txt) · [真机 UI](logs/mi30-device-ui.txt)。
