# M4A 可选模拟测试 —— 不接触真实进程的分支预览

> 已移除（2026-12-26）：M4A 模拟测试的入口、页面、模拟核心、JNI 库、打包资源、构建脚本
> 和专用测试已按用户要求删除。本目录只保留当时的静态验收资料；文中链接的源码、二进制和
> 构建脚本不再存在于当前仓库，不能按本文重新运行或重建。

2026-12-23 在 MI 8（`e848a359`，Android 10 / API 29，arm64-v8a，1080×2248 @ 440dpi）
上完成。最终 App 为 `app/build/outputs/apk/debug/app-debug.apk`，42,019,652 bytes，
SHA-256 `267D3A58E19D443E97174779CCB182096DD5C7483A96024F62AF0C83F1CE56AD`；
`adb shell pm path` 回读的已安装 `base.apk` 哈希相同。本轮不改运行器、编译插件、
注入器、SDK ABI 或项目 schema，M4A 是独立的可选页面和独立原生库。

## 交付内容

| 文件 | 作用 |
| --- | --- |
| [CppSimulation.java](../../../app/src/main/java/mituran/gglua/tool/cppstudio/CppSimulation.java) | 场景/故障目录、UI 报文构造、JNI 惰性加载、结果 JSON 解析和中英文阶段标签；不引用项目/编译/注入/导出类 |
| [CppSimulationActivity.java](../../../app/src/main/java/mituran/gglua/tool/cppstudio/CppSimulationActivity.java) | 独立模拟页面：醒目“模拟测试 · 不是真机执行结果”横幅、报文构造、故障 Spinner、结果卡 |
| [ggtool_sim_jni.cpp](../../../app/src/main/cpp/ggtool_sim_jni.cpp) · [sim_engine.h](../../../samples/cpp-authoring/simulation/sim_engine.h) | 原生模拟核心；链接 M1 的 `golden/ui.cpp`、`golden/base_offset.cpp`、`golden/unique.cpp` 和 `review::Library` 测试替身，经 JNI 返回 `rc`、输出、阶段、调用次数和测试数组 |
| [build_cpp_simulation.ps1](../../../tools/build_cpp_simulation.ps1) | 用 NDK 27.3 重建 `app/src/main/jniLibs/arm64-v8a/libggtool_sim.so`；golden 的 `evaluate/run/gg_user_entry` 编译时重命名 |
| [CppSimulationTest.java](../../../app/src/test/java/mituran/gglua/tool/cppstudio/CppSimulationTest.java) | 6 项 JVM 测试：报文构造、转义、故障目录、结果解析、缺库降级、源码/打包隔离 |
| [CppSimulationDeviceTest.java](../../../app/src/androidTest/java/mituran/gglua/tool/cppstudio/CppSimulationDeviceTest.java) | MI 8 设备 JNI 用例：加载打包的 arm64 库，核对三种示例和故障场景 |
| [simulation.cpp](../../../samples/cpp-authoring/tests/simulation.cpp) | 新增 46 个主机模拟用例；直接用 M1 refusal 的原始报文和计数断言 |
| [fixture.h](../../../samples/cpp-authoring/tests/fixture.h) · [check.ps1](../../../samples/cpp-authoring/check.ps1) | 测试替身新增 `Fault::Scan`（只在显式选择时触发）；`check.ps1` 串入模拟主机用例，并让预期的编译失败通过 `Start-Process` 干净捕获 stderr |

工具页新增“模拟测试”卡片（徽标“不接触真实进程”）和“打开模拟页面（非真机结果）”按钮。
页面不读取项目路径，不使用项目文件；页面上的任何操作都不会调用 `CppProject`、`CppBuilder`、
`CppBuildInputs`、`CppInjector`、`CppExporter` 或 `CppMemorySdk`。`CppSimulationTest`
的隔离测试同时检查了这两个模拟类的源码不含上述引用、不含 `gg_user_entry`/`/proc/`，
模拟库不在 `assets/cpp_sdk`。

## 页面能做什么

1. **测试对象**：`悬浮窗受保护写入`（UI 报文 + arm/speed + 写测试数组）、
   `基址 + 偏移写入`、`搜索 + 唯一写入`。三者是 M1 的评审示例逻辑，不是用户刚编辑的源码。
2. **构造 UI 报文与快照**：按钮事件、`tick`（无事件快照）、旧式 `overlay-on`、损坏 JSON；
   可编辑 `id`、`event`、`speed`，可选 `arm` 开（`true`）/关（`false`）/缺失/无效（`1`），
   可取消“快照包含 speed 字段”来模拟缺参；“模拟报文”实时显示构造出的 `ggui=2` JSON。
3. **故障或前置条件**：无故障、旧值不符、读取失败、写入被拒、恢复失败、写后读回失败、
   写后读回不一致、邻值读取失败、扫描失败、无候选、多候选、候选截断。每个示例只显示其
   M1 测试覆盖的选项，故障只改本次调用新建的内存测试数据。
4. **结果**：模拟返回值 `rc`（成功绿色/失败红色）、输出文本、错误阶段中文+英文标识、
   本次模拟报文、业务函数调用/读取/写入/校验次数、本次调用内模拟数组变化。顶部横幅始终
   显示“模拟测试 · 不是真机执行结果”，结果卡带“仅模拟 · 非真机”徽标，底部再次说明
   “没有编译、注入、加载 SO，也没有访问真实进程内存”。

页面截图（均为最终安装包的 MI 8 手工操作）：

- [01-top.png](screenshots/01-top.png)：独立页进入时的醒目横幅、三种示例、报文类型
- [05-controls.png](screenshots/05-controls.png)：id/event、`arm` 四态、speed、包含字段复选框、
  报文实时预览与故障下拉
- [02-success.png](screenshots/02-success.png)：默认 `apply/click/arm=true/speed=75` →
  `rc=0 · 成功`、`applied 75`、错误阶段“无（成功）”、调用/读取/写入/校验均 1 次、
  `word[1]: 555 → 75`
- [03-refused.png](screenshots/03-refused.png)：把 `arm` 选为关（`false`）重跑 →
  `rc=50 · 失败`、`refused: arm is OFF`、阶段“用户动作拒绝（refused）”，业务函数调用 1 次，
  读取/写入/校验均 0 次，模拟数组无变化
- [04-restore-failure.png](screenshots/04-restore-failure.png)：选择“恢复失败 · 值可能已变” →
  `rc=32 · 失败`、`write: restore failed; value may have changed`、阶段“写入（write）”、
  调用 1/读取 1/写入 1/校验 0 次，`word[1]: 555 → 75`。界面明确展示模拟写入已经发生，
  不把它说成自动回滚。

对应的 uiautomator 文本摘要在 [logs/ui-refused.txt](logs/ui-refused.txt) 与
[logs/ui-restore-failure.txt](logs/ui-restore-failure.txt)。

## 自动化与真机结果

### 主机 + NDK 回归

最终运行 `samples/cpp-authoring/check.ps1`（Windows PowerShell，g++ 主机 + NDK
`27.3.13390308` aarch64-linux-android29 严格编译）退出码 0。完整输出见
[logs/host-check.txt](logs/host-check.txt)。关键输出：

```text
ui-flow-test: PASS (click, tick, legacy, other button, malformed input)
M4A simulation cases: PASS (46)
base_offset scenario checks: PASS (8)
ui scenario checks: PASS (17)
unique scenario checks: PASS (12)
expected compiler rejection: PASS reject_type
expected compiler rejection: PASS reject_entry
expected compiler rejection: PASS reject_memory_type
（30 个 android29 strict: PASS）
```

`simulation.cpp` 的 46 个用例逐项断言 `rc`、输出文本、阶段、业务调用次数、读取/写入/校验
次数和模拟数组变化：三个 golden 的正常/拒绝/失败路径、控件报文参数错误、以及故障枚举
（含 `Scan`）与场景的允许矩阵。它使用与 M1 refusal 完全相同的 `golden/*.cpp` 和原始报文。

### JVM 单测

`gradlew.bat :app:testDebugUnitTest --offline` 结果：**45 suites / 282 tests，
0 failures，0 errors，0 skipped**（本轮新增 6 项 `CppSimulationTest`，旧 276 项保持通过）。
见 [logs/jvm-summary.txt](logs/jvm-summary.txt) 与 [logs/gradle-final.txt](logs/gradle-final.txt)。

```text
CppSimulationTest: tests=6 failures=0 errors=0
  messageBuilderMatchesM1UiRefusalMessages
  messageBuilderEscapesUserTextAsJson
  faultCatalogCoversM1RefusalScenarios
  resultParsingKeepsReturnCodeOutputStageAndData
  missingNativeLibraryDegradesWithoutThrowing
  simulationScreenIsIsolatedFromProjectBuildInjectionAndExport
```

### MI 8 设备 JNI 用例

`adb shell am instrument -w -r -e class mituran.gglua.tool.cppstudio.CppSimulationDeviceTest
mituran.gglua.tool.test/androidx.test.runner.AndroidJUnitRunner` 在最终安装包上通过：
`OK (1 test)`，`Time: 0.02`。原始输出见 [logs/device-test.txt](logs/device-test.txt)。
该用例在设备上实际加载 `libggtool_sim.so` 并通过 JNI 核对：

- 三个示例正常路径的 `rc/output/stage/calls/reads/writes/verifications/数组变化`；
- 坏 JSON（`rc=10` 且 calls=0）、合法旧输入 `overlay-on`（idle），tick 与 `change` 快照不写入，
  `arm=false` 返回 50 且 writes=0，`speed=101` 返回 15 且无读写；
- 读取失败/写入被拒/恢复失败/写后读回失败/读回不一致、旧值不符、邻值读取失败、扫描失败、
  无候选、多候选、候选截断的返回码、阶段、输出和数组副作用；
- 未覆盖的故障组合（如 UI + 旧值不符）返回带原因的请求错误。

### 隔离与打包证据

- [logs/apk-contents.txt](logs/apk-contents.txt)：APK 在 `lib/arm64-v8a/libggtool_sim.so`
  打包 612,424 bytes 的模拟库；`assets/cpp_sdk` 仍只有原有 `ggmemory.h/ggui.h/ggtool.h`、
  `api_manifest.json` 和示例，无测试替身头或 `.so`。
- [logs/isolation-check.txt](logs/isolation-check.txt)：模拟页操作后 `pidof com.ggtool.vmpfixture`
  为空（未启动真实目标）；项目的 `cpp_project.json` 修改时间仍是 22:06，导出的最新文件仍是
  22:32 G3 的 ZIP，模拟页没有改项目或导出包。
- [logs/sha256.txt](logs/sha256.txt)：最终 APK、androidTest APK、模拟库、核心源码和测试源码哈希。
- 模拟页与正式路径的隔离还由编译包/导出原测试（`CppBuildInputsTest`、`CppAuthoringEntryTest`、
  `CppAuthoringShareTest` 等）继续通过来保证；它们没有引用模拟库。

关键哈希：

| 对象 | 大小 | SHA-256 |
| --- | ---: | --- |
| 最终 App 调试包 | 42,019,652 bytes | `267D3A58E19D443E97174779CCB182096DD5C7483A96024F62AF0C83F1CE56AD` |
| `libggtool_sim.so`（jniLibs） | 612,424 bytes | `8D08E49BE76027081387468CA575BAC844E365870BBB67507AD6FFDECAAB7622` |
| androidTest APK | 1,170,372 bytes | `C92FF4B5D2B961420495DADE5885A3048833FFB52CB2B88F8B27D63E4D0E3BDD` |

## 边界与未自动化部分

- 模拟只运行内置的三个 M1 评审示例和隔离 `review::Library` 测试替身。它不会运行或分析
  用户源码/配方生成结果，不是解释器、编译器模拟器或真机结果；真机行为请走编译→注入→
  运行/读回流程。
- 原生库仅打包 `arm64-v8a`。其他 ABI 或库缺失时 `CppSimulation.available()` 返回 false，
  页面在横幅下显示“当前设备或安装未提供模拟引擎…仍可正常编译、注入和导出”，JVM 测试
  `missingNativeLibraryDegradesWithoutThrowing` 覆盖降级；其余编辑、编译、注入、导出
  不受影响。
- **Activity 自动化启动未在 MIUI 12 上执行成功**：`ActivityScenario` 从 instrumentation
  后台进程发出的 `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_CLEAR_TASK` 请求被系统挂起，
  `startActivitySync` 也在 45 s 后超时（MI 8/Android 10 的 MIUI 后台启动限制）；同一页面
  从工作台按钮打开正常。因此设备自动化只保留已通过的 JNI 用例，UI 的报文构造、选项、
  结果展示由本页截图对应的真机手工点击 + uiautomator dump 验证，不声称有通过 Activity
  自动化。该限制不影响生产路径（用户从工作台进入）。
- 本轮只验证 MI 8 / Android 10 / API 29 / arm64-v8a；未声称其他系统、其他 ABI 的设备实测。
  `M4B`（持久化配方）仍暂缓。M4A 不替代 G2a 首次使用者实测，也不改变 G2b 未通过状态。
- 页面运行产生的全部数组变化只发生在 C++ 栈上的一次性测试替身中；关闭页面或下次运行
  都会从默认 8 个测试值重新开始，不保存任何模拟结果，也不访问 `/proc` 或真实内存。
