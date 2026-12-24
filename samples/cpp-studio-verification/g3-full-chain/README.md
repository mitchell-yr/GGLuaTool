# G3 全链路验收：生成 → 编译 → 注入 → 安装 → 执行 → 导出

2026-12-23 在 MI 8（`e848a359`，Android 10 / API 29，arm64-v8a，
1080×2248 @ 440dpi）上，用已安装的 GGtool 调试版和 GGTool Clang 0.5.0
完成一次从新建项目到目标进程实际写入、再导出源码和 SO 的完整流程。
本轮没有修改产品代码、运行器、插件或注入器。

被验收的 App 是 `app/build/outputs/apk/debug/app-debug.apk`，41,206,556 bytes，
SHA-256 `0C98F6B13A51606ED51716770BAE6A013B52B4D7F08E7446557F70E615866950`。
设备 `pm path mituran.gglua.tool` 指向的已安装 `base.apk` 哈希与之相同；
它也是 [M3 验证记录的最终构建](../m3-bindings/README.md)。

## 逐步观测

| 步骤 | 实际观测 | 证据 |
| --- | --- | --- |
| 安装后打开旧项目 | 重启 `mituran.gglua.tool` 进程并从项目列表打开上一轮的 `M3iBndQA`。工作台仍显示两个模块、四个头文件和原来的编译状态，配置与产物没有丢失。 | [18](screenshots/18-old-project-reopened.png) |
| 新建普通项目 | 在项目列表新建 C++ 项目 `chainqa`，打开后自动成为 schema 1 工作台，入口为 `src/main.cpp`。 | [01](screenshots/01-workbench-new-project.png)、[project/cpp_project.json](project/cpp_project.json) |
| 简易模式生成 | “新建模块 → 简易模式 → 基址 + 偏移”。保留默认库名 `libvmpfixture.so`、模块偏移 `0x3B0C`、附加偏移 `0`、Dword；固定新值改为十进制 `195948557`（`0x0BADF00D`）。旧值保护勾选、期望旧值 `888`，单次执行、不使用控件。预览摘要和完整源码一致显示 `kNewValue = 0xBADF00Du`、`kExpectedOldValue = 0x378u`，写后读回始终开启。 | [02](screenshots/02-recipe-safety-defaults.png)、[03](screenshots/03-recipe-filled.png)、[04](screenshots/04-preview-source.png)、[05](screenshots/05-preview-footer.png)、[源码](project/src/m_12a32103.cpp) |
| 保存为普通源码 | 保存后只新增 `src/m_12a32103.cpp`（935 bytes）并补齐 `include/ggtool.h`（与内置资产同为 SHA-256 `D44472D9…003247`）。保存时读取的设备项目配置显示新模块 `origin=none`、`builtAt=0`；打开的是源码编辑器且状态“已保存”，没有自动编译、注入或执行。 | [06](screenshots/06-editor-generated.png) |
| 手机内编译 | 在编辑器点“编译”，最终包日志显示 **编译成功 · 6380 ms**。产物 `libggm_m_12a32103.so` 为 682,968 bytes，SHA-256 `787BC5D7…0ED9224`；项目配置记录 `origin=built`、同一产物哈希和 `sourceSha256=inputs-v1:7e9c5f88…e8e333`。 | [07](screenshots/07-workbench-compiled.png)、[项目配置](project/cpp_project.json) |
| 选择目标并注入 | 工具页“选择目标 APK 并自动注入”，在系统 DocumentsUI 搜索并选择原始 `vmp-fixture-original.apk`（仓库副本 SHA-256 `7BB8DBB0…C6CD1`）。模块选择框列出“基址偏移修改 · 已编译 · libggm_m_12a32103.so”且已勾选。生成 `/sdcard/GGtool/export/chainqa_injected_20261223-222346.apk`，回拉为 [chainqa-injected.apk](artifacts/chainqa-injected.apk)，258,829 bytes，SHA-256 `66F1F624…7E3A0B`。包内 `assets/ggtool_inject.json` 只有一个模块 `m_12a32103`、`enabled=true`、`intervalMs=0`，悬浮窗标题为 `chainqa`、无额外交互控件。 | [08](screenshots/08-tools-injection.png)、[09](screenshots/09-target-apk-picker.png)、[10](screenshots/10-inject-module-selection.png)、[11](screenshots/11-injected-apk-generated.png)、[注入配置](logs/injected-config.json)、[包内容](logs/injected-apk-contents.txt) |
| 安装注入包 | 用 `adb install --no-incremental -r -t -g` 安装生成包返回 `Success`；`pm path com.ggtool.vmpfixture` 的已安装 `base.apk` SHA-256 与生成包一致。清空 logcat 后冷启动目标，目标数组初值为 `1121,555,79,888,2468,1357`，悬浮窗显示左上角 `G` 图标。 | [12](screenshots/12-target-before.png)、[安装记录](logs/install-verification.txt) |
| 展开并开启注入 | 点悬浮窗图标展开，面板先显示“启用注入”总开关 OFF、模块“待运行 · 单次”（[13](screenshots/13-overlay-expanded-before.png)）。点总开关后日志 `STATE enabled=true pid=28046`，随后 `EXEC module=m_12a32103 n=1 result=updated 888 -> 195948557 rc=0`，面板显示“运行中 · 第 1 次”和本次输出。 | [14](screenshots/14-overlay-after-exec.png)、[运行日志](logs/runtime-chainqa.log) |
| 独立通道读回 | 用显式广播 `com.ggtool.vmpfixture.DUMP` 让靶场自己读取原生数组：`target=1121,555,79,195948557,2468,1357 shadow=1100,600,100,900,2500,1400`。收起悬浮窗后的目标界面显示 T3 `195948557 / 0x0BADF00D`，其余 T 值和全部 shadow 未变。 | [15](screenshots/15-target-after-write.png)、[运行日志](logs/runtime-chainqa.log) |
| 源码与 SO 导出 | 工作台右上“导出”先导出全部源码和头文件：`chainqa_cpp_20261223-223151.zip`（14,206 bytes）含 `sources/main.cpp`、`sources/m_12a32103.cpp`、`ggmemory.h`、`ggtool.h`、`ggui.h` 和 `cpp_export.json`，`missingSource=[]`。再次导出全部 SO：`chainqa_so_20261223-223210.zip`（205,020 bytes）含 `libraries/libggm_m_12a32103.so`（682,968 bytes）和 `cpp_libraries.json`。回拉为 [chainqa-cpp.zip](artifacts/chainqa-cpp.zip) 与 [chainqa-so.zip](artifacts/chainqa-so.zip)。 | [16](screenshots/16-export-dialog.png)、[17](screenshots/17-export-result.png)、[导出清单](logs/export-contents.txt) |
| 收尾 | 用显式 `RESET` 广播恢复靶场数组并再次 `DUMP`，结果为原始 `1121,555,79,888,2468,1357`；随后停止靶场进程。日志末尾保留了两条恢复记录。 | [运行日志](logs/runtime-chainqa.log) |

关键日志（原始 logcat，`GGToolOverlay:I VmpFixture:I`）：

```text
12-23 22:30:29.549 28046 28046 I GGToolOverlay: CONFIG modules=1 ... title=chainqa pages=1 controls=0
12-23 22:30:29.696 28046 28046 I VmpFixture: ACTIVITY target=1121,555,79,888,2468,1357 shadow=1100,600,100,900,2500,1400
12-23 22:31:03.975 28046 28046 I GGToolOverlay: STATE enabled=true pid=28046
12-23 22:31:04.038 28046 29127 I GGToolOverlay: EXEC module=m_12a32103 n=1 result=updated 888 -> 195948557 rc=0
12-23 22:31:14.730 28046 28046 I VmpFixture: DUMP target=1121,555,79,195948557,2468,1357 shadow=1100,600,100,900,2500,1400
12-23 22:33:01.216 28046 28046 I VmpFixture: RESET target=1121,555,79,888,2468,1357 shadow=1100,600,100,900,2500,1400
12-23 22:33:02.078 28046 28046 I VmpFixture: DUMP target=1121,555,79,888,2468,1357 shadow=1100,600,100,900,2500,1400
```

完整日志见 [logs/runtime-chainqa.log](logs/runtime-chainqa.log)。日志中的写入由 GGTool Clang 0.5.0
编译出的真实模块经注入运行器调度完成；目标界面和 `DUMP` 通道都来自靶场自己的原生数组，
不是读取模块自报的文本。源码导出的 ZIP 与 SO 导出的 ZIP 都是从设备 `/sdcard/GGtool/export/`
回拉的文件。

## 产物与校验

- [project/](project/) 是从设备回拉的 `chainqa` 项目快照：schema 1 配置、生成源码、
  `ggtool.h` 及旧 SDK 头、编译产物。`code.cpp` 是新建旧式 C++ 项目时留下的 0 字节原文件。
- [artifacts/chainqa-injected.apk](artifacts/chainqa-injected.apk) 是 App 在设备内生成的注入包。
- [artifacts/chainqa-cpp.zip](artifacts/chainqa-cpp.zip) 与 [artifacts/chainqa-so.zip](artifacts/chainqa-so.zip)
  是两次导出的回拉副本。
- [logs/sha256.txt](logs/sha256.txt) 列出 App、原始目标、生成源码、头文件、SO、注入包和两个导出的完整哈希。

主要哈希：

| 对象 | SHA-256 |
| --- | --- |
| App 调试包 | `0C98F6B13A51606ED51716770BAE6A013B52B4D7F08E7446557F70E615866950` |
| 生成源码 `m_12a32103.cpp` | `0D7712BB290D8BD7F03FEFA174A73730C90CF997E648FF178168D5041C0A9D74` |
| 编译产物 `libggm_m_12a32103.so` | `787BC5D772667C53CAB83FF89262C64DAD27C17D60E963F44475FA8790ED9224` |
| 注入包 `chainqa-injected.apk` | `66F1F624439173A6ED966AE14004D18C2BD34C71113204CDBA1BA8B8A67E3A0B` |
| 源码导出 `chainqa-cpp.zip` | `6FBE8EB7ACF8E77234AA74CCC640C85F1705692E840A7FF52DDA65C03450DFA8` |
| SO 导出 `chainqa-so.zip` | `69352F11243B37D228D2593023004F63484DAC853BBB0917F2D85937462648E5` |

## 说明与边界

- 本轮只跑了 `chainqa` 这一个“基址 + 偏移 · 固定新值 · 旧值保护 · 单次”的生成源码在
  真实注入链路上的端到端验证。五类配方的确定性、严格编译、UI 覆盖和单元测试仍以
  [简易脚本 SDK 验证记录](../../cpp-authoring/README.md) 与 M3 记录为准；本记录不替代
  第五类 UI 配方或绑定示例的真实注入验收，也不把自动化结果冒充首次使用者实测。
- 点击 App 注入完成弹窗里的“安装”后，系统进入了 MIUI 安装器并要求安全确认；在
  “仍然安装”之后 MIUI 要求验证小米帐号密码。没有输入帐号密码，而是取消该路径，
  退出安装器后用 `adb install` 安装同一个由 App 生成的 APK 并得到 `Success`。
  因此“生成注入包 → 系统安装成功”已通过，但 **App 内“安装”按钮未走完 MIUI 的
  帐号验证分支**；该分支属于设备系统安全提示，不是 App 自己跳过的步骤。
- 运行日志还记录了切换回工作台时 `STATE enabled=false` / `OVERLAY_DETACHED`；
  随后用 `RESET` 将数组恢复为初值并停止靶场进程。注入包留作测试证据，没有改回
  原始目标 APK。本轮只在 MI 8 / Android 10 / API 29 / arm64 的自有 VMP 靶场上实测，
  不声称适用于任意应用、其他 Android 版本或受保护进程。
- 回归检查：`python tools/sync_cpp_tutorial.py --check` 通过；重新执行
  `.\gradlew.bat :app:testDebugUnitTest --offline` 返回 `BUILD SUCCESSFUL` 且任务为
  `UP-TO-DATE`，现有测试 XML 为 44 suites / 276 tests、0 failures、0 errors、0 skipped
  （最近一次实际执行时间为 22:04:24）。本轮没有修改产品代码，因此没有强制重跑单测。
