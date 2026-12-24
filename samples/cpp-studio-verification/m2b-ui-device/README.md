# M2b：UI 原生示例与控件配方的真机消息级回归

> 后续补证：[真实悬浮窗历史恢复与调度回归](../overlay-history/README.md)使用相同运行器资产和
> 重新编译的 `native/ui.cpp`，以真实触摸、OFF 排队/停止及两次冷启动覆盖了本记录末尾列出的
> 部分缺口。本目录仍是当轮消息级回归的冻结记录，不把旧结果改写成 UI 操作结果。

2026-12-23 在 MI 8（`e848a359`，Android 10 / API 29，arm64-v8a）上，用
GGTool Clang 0.5.0 和原有的 `libggtool_runtime.so` 执行了本轮设备回归。测试包为
`com.ggtool.authoring.check`，最终 APK 为 `build/cpp-authoring/device/authoring-check.apk`，
485,351 bytes，SHA-256
`405E0E2BB1A909DD8392BF45976527DA07D9E20ABFF6630545DAD4E0C0EE59D5`。安装后回读的
`base.apk` 摘要一致；测试结束后已卸载临时包。未修改运行器、编译插件、注入器、SDK ABI
或项目 schema，主 App 仍为 M4A 验收包（42,019,652 bytes，SHA-256
`267D3A58E19D443E97174779CCB182096DD5C7483A96024F62AF0C83F1CE56AD`）。

## 本轮新增或修正

| 文件 | 变化 |
| --- | --- |
| [AuthoringCheck.java](../../cpp-authoring/device/AuthoringCheck.java) | 新增 `verifyUiRuntime`：用正式项目/打包路径经插件编译 3 个模块，并在未修改的运行器里逐条核验 UI 报文、返回码和输出；扩充旧设备用例的覆盖率 |
| [build.ps1](../../cpp-authoring/device/build.ps1) | 将原生 UI 示例和两份控件配方基准一起打入临时测试 APK |
| [control_event.cpp](../../cpp-authoring/recipe/control_event.cpp) · [control_periodic.cpp](../../cpp-authoring/recipe/control_periodic.cpp) | 与当前生成器同步，补上生成器输出的提示注释；事件配方同时确认包含 `kDone` 常量 |
| [CppControlRecipeTest.java](../../../app/src/test/java/mituran/gglua/tool/cppstudio/CppControlRecipeTest.java) | 新增 `standaloneControlGoldensStayInSyncWithGenerator`，让 JVM 单测逐字比较生成器与这两份基准，防止再次漂移 |

设备用例此前已落后两次变化：值搜索配方的成功输出已包含候选计数，但旧设备断言仍只接受
`updated ...`；两份控件配方基准缺少当前生成器输出的提示注释。本轮将设备断言改为
`candidates 1 -> 1, updated 1121 -> 12648430 rc=0`，并让新生成的独立控件源码与基准逐字
一致。它们属于验收代码/基准同步问题，不是运行器或用户生成源码的缺陷。

## 真机实际执行

[设备原始输出](logs/mi8-device.txt) 最终满足 `SDK CHECK PASS` 和
`INSTRUMENTATION_CODE: -1`；[运行摘要](logs/mi8-run-summary.txt)记录退出码 0、总耗时
138,002 ms 和 20 个编译模块。测试在同一测试进程里加载仓库
自有的 `libvmpfixture.so`，通过 `ModuleRuntime.invoke` 真正调用插件产物；结果不只依赖
模块输出，还经 `NativeFixture.read` / `snapshot()` 独立读取原生数组。

### 1. 原生生产 UI 示例：15 个报文

源码是 [native/ui.cpp](../../cpp-authoring/native/ui.cpp)，经正式插件编译后执行；写入目标是
`libvmpfixture.so` 的 `ggs_vmp_target[1]`（T1）。

| 输入或分支 | 实际结果及原生数组检查 |
| --- | --- |
| 损坏 JSON `{` | `input: invalid UI rc=10` |
| 旧式 `overlay-on` | `ready rc=0` |
| 纯 tick；`id=apply,event=change`；`id=other,event=click` | 均 `idle rc=0`，不写入 |
| `id=apply,event=click`，`arm` 缺失、`false`、`1` 或 `TRUE`，`speed=75` | 均 `refused: arm is OFF rc=50`；完整快照未变 |
| `arm=true`；`speed=101 / 7a / abc / ""` 或缺失 | 依次 `parameter: speed out of range rc=15`、`speed trailing rc=14`、`speed invalid rc=13`、`speed empty rc=12`、`speed missing rc=11`；完整快照未变 |
| `arm=true,speed=75` | `applied 75 rc=0`；JNI 独立读回 `target=1121,75,79,888,2468,1357 shadow=1100,600,100,900,2500,1400`，仅 T1 从 555 变为 75；`NativeFixture.reset()` 后恢复初始快照 |

### 2. 独立控件配方的生成源码

设备侧按正式 `CppControlRecipe.resolve` / `generate` 的独立控件模式（`standalone=true`）
分别生成事件型和 1000 ms 周期型源码，两者均与仓库基准逐字一致，日志输出
`generator matches golden PASS`；随后经插件编译并运行。控件配方是只做事件/参数校验和回显
的骨架，不包含内存写入。

| 生成源码 | 真机执行结果 |
| --- | --- |
| [control_event.cpp](../../cpp-authoring/recipe/control_event.cpp) | `overlay-on`、纯 tick、`id=apply,event=click`、`id=other,event=customRun` 均 `等待触发 rc=0`；`id=apply,event=customRun` 且 `arm` 缺失/`false`/`1` 均 `refused: 请先打开安全开关 rc=50`；`arm=true` 时 `speed=101` → `parameter: 数值无效 · speed out of range rc=15`，`speed=7a` → `parameter: 数值无效 · speed trailing rc=14`，`speed=75` → `已接收 · 75 rc=0`。共 10 个报文 |
| [control_periodic.cpp](../../cpp-authoring/recipe/control_periodic.cpp) | `overlay-on` 和带 `click` 事件的报文均为 `等待周期调用 rc=0`；tick 快照里 `arm` 为 `false` 或缺失 → `refused: 请先打开安全开关 rc=50`；tick 且 `arm=true` → `周期调用已接收 rc=0`。共 5 个报文 |

两类控件配方的全部调用期间，原生 fixture 快照均未变化。原生 UI 示例总计执行 15 条报文
断言（正常、拒绝、参数错误和状态读取均计入）；三种新增模块覆盖 30 条 UI 报文断言。
本次完整设备套件原有 17 个编译模块仍全部通过，加上 3 个新模块共 20 个模块通过真实插件
编译、ELF 校验及运行。

## 回归与证据

- MI 8 完整设备输出：[logs/mi8-device.txt](logs/mi8-device.txt)（由本次最终测试 APK 产生）。
- 主机与 NDK：[logs/host-check.txt](logs/host-check.txt) 退出码 0；[摘要](logs/host-summary.txt)
  显示 30 个 `android29 strict: PASS`、原有 refusal 场景 8/17/12、`ui-flow-test`、
  `M4A simulation cases: PASS (46)` 和 3 个预期编译拒绝均通过。
- JVM：`gradlew.bat :app:testDebugUnitTest --offline` **45 suites / 283 tests，0 failures，
  0 errors，0 skipped**；其中 `CppControlRecipeTest` 为 7 项。[摘要](logs/jvm-summary.txt) ·
  [完整日志](logs/gradle-jvm.txt) · [最终源码和产物 SHA-256](logs/sha256.txt)。
- 临时测试包卸载后 `pm path com.ggtool.authoring.check` 为空，`pidof com.ggtool.vmpfixture`
  为空；原主 App、练习包、Clang 插件和靶场包均保留。见
  [logs/device-after-test.txt](logs/device-after-test.txt)。

## 范围与仍未覆盖的部分

本轮是**消息级**真机回归：插件真实编译、原运行器真实执行、原生 fixture 独立读回。它没有
通过实际悬浮窗点击来发送这些事件，也没有运行注入后的 `com.ggtool.vmpfixture` Activity。
因此不覆盖悬浮窗编辑器的磁盘持久化、首次打开的历史值恢复、总开关 OFF 后的调度停止、
500/1000/2000 ms 周期节拍、重新注入后重启目标、或同项目旧式+高级模块共同运行的完整 UI
流程；这些项目仍保留在设计与里程碑的未完成核对中。`CppControlRecipe` 的周期型只验证了
`isTick()` 的消息分支，并不声称已测真实定时器。当前首次使用者测试仍为 0 人，G2a 仍未通过，
G2b 仍因依赖 G2a 未通过。
