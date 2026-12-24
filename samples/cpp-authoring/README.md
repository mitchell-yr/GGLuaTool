# 简易脚本 SDK 契约与验证记录

> **当前 SDK（Round 6）**：公共头只有 `ggtool.h`、`ggsearch.h`、`gghost.h`；`ggui.h` 已并入 `ggtool.h` 的 `gg::Input`，`ggmemory.h`、旧 `findUniqueU32*`、`scanValue32` 与 `value_search` 生成器已删除。下文 M1–M5、Round 1–5 是当时的实现与验收记录，保留原样供追溯，其中旧头文件/API 名称不代表现在可用的公共接口；当前构建与回归以 `check.ps1` 及内存搜索验收记录的 Round 6 为准。

在仓库根目录运行 `./samples/cpp-authoring/check.ps1`。默认使用 MinGW g++ 与 Android NDK r27.3，可传 `-Ndk <目录>`，仅需主机测试时传 `-HostOnly`。输出放在 `build/cpp-authoring/`。

## M2b UI 模块真机消息级回归

2026-12-23 在 MI 8、Android 10、GGTool Clang 0.5.0 上扩展
[设备用例](device/AuthoringCheck.java)，继续使用原有 `libggtool_runtime.so` 和仓库自有
`libvmpfixture.so`，不修改运行器或 ABI。测试包
`build/cpp-authoring/device/authoring-check.apk` 为 485,351 bytes，SHA-256
`405E0E2BB1A909DD8392BF45976527DA07D9E20ABFF6630545DAD4E0C0EE59D5`；安装后回读的设备
摘要一致，结束后已卸载。

- 原生生产示例 [native/ui.cpp](native/ui.cpp) 经插件编译、运行器执行：15 条报文覆盖损坏
  JSON、`overlay-on`、纯 tick、同 ID 不同事件、不同 ID、`arm` 缺失/关闭/`1`/`TRUE`、缺参、
  空值、非数字、尾随、越界及有效写入。有效输入得到 `applied 75 rc=0`，JNI 独立读回仅 T1
  从 555 变为 75；所有拒绝和参数错误均保持完整快照不变，随后复位。
- 用正式 `CppControlRecipe` 生成的独立事件型与周期型源码均与
  [事件基准](recipe/control_event.cpp) / [周期基准](recipe/control_periodic.cpp)逐字一致，
  再由插件编译并执行 10 + 5 条报文。事件型验证自定义事件名精确匹配、安全开关和参数范围，
  周期型验证 `isTick()` 消息分支；两者是只读回显骨架，fixture 未被改写。
- 本轮还修正了设备用例仍期待旧版 `updated ...` 搜索输出的陈旧断言（当前正确输出含
  `candidates 1 -> 1, ...`），并把两份控件基准与当前生成器同步；
  `CppControlRecipeTest.standaloneControlGoldensStayInSyncWithGenerator` 现由 JVM 单测锁定
  生成器与基准逐字一致。
- 最终完整设备套件 20 次插件编译、ELF 校验与运行全部通过（原有 17 + 新增 3），输出
  `SDK CHECK PASS` / `INSTRUMENTATION_CODE: -1`。主机/NDK 脚本退出码 0，原有拒绝用例、
  `M4A simulation cases: PASS (46)` 和 30 个严格编译单元通过；JVM 为 45 suites / 283 tests，
  0 失败 0 错误 0 跳过。完整原始日志、摘要和哈希见
  [M2b UI 真机记录](../cpp-studio-verification/m2b-ui-device/README.md)。

该轮本身是消息级真机回归：未操作真实悬浮窗发送事件，也未覆盖编辑器持久化、首次打开的
历史开关恢复、周期真实节拍、总开关 OFF、重新注入与重启目标、或同项目旧式+高级模块的完整
UI 流程；2026-12-24 用户已将首次使用者实测移出本期验收范围，因此不再以 G2a/G2b 真人样本作发布门槛。开关历史、OFF 和单模块
真实周期已由后续[真实悬浮窗回归](../cpp-studio-verification/overlay-history/README.md)补充证据。

## 真实悬浮窗历史恢复与调度回归

2026-12-23 在 MI 8、Android 10、GGTool Clang 0.5.0 上重新执行完整设备套件，20 个模块通过
插件编译、ELF 校验和运行，输出 `SDK CHECK PASS`。从该次运行拉取的
`native/ui.cpp` 产物为 [native_ui.so](../cpp-studio-verification/overlay-history/artifacts/native_ui.so)
（689,712 bytes，SHA-256 `95ef01818c09c6e0f1a6cb6ad19fc522d2b21c62fcfc2b8a357fe9b4c61eb925`）。
以相同运行器资产组成专用靶场注入包，经真实悬浮窗触摸与两次强停冷启动验证：

- 清数据后无历史值，首次点 `arm` 从 `false` 变 `true`；OFF 时先排队，打开总开关后先投递该
  `change` 事件再进入周期，结果 `idle`、不写 T1。
- 保存 `arm=true,speed=80` 并强停重启：首个请求 `seq=0,event=""` 的纯 tick，连续四次
  `idle`，0 条 `UI_EVENT`，JNI DUMP T1 仍为 555；真实点按钮才得到
  `applied 80 rc=0`，JNI 读回仅 T1 从 555 变为 80。
- 总开关 OFF 后等待 3.75 秒 / 3.63 秒到 JNI DUMP，没有新的 `UI_REQUEST`/`EXEC`；已写入的
  T1=80 保持，OFF 不撤销历史写入。
- 保存 `arm=false` 后再次冷启动，周期快照为 `arm=false,speed=80`；真实点击返回
  `refused: arm is OFF rc=50`，完整数组保持基线。
- 单模块 1000 ms 周期在计数期间测得 17 条纯 tick，间隔 1.055～1.064 秒，同一后台线程逐条
  执行。多模块串行、全部间隔组合和执行中总开关边界未在本轮覆盖。

本轮没有修改生产源码。原始 logcat、偏好 XML、9 张设备截图、测试包哈希及设备恢复记录见
[悬浮窗历史恢复与调度验收](../cpp-studio-verification/overlay-history/README.md)。

## M4B 持久化配方回归

2026-12-24 设计将 M4B 重新立项。新增 `CppAuthoringTest` 12 项与
`CppAuthoringShareTest` 2 项，锁住 schema 2 仅显式升级、原 schema 1 备份、边界与未知
版本保留、失败回滚、源码摘要与头文件构建摘要分离、脱离、导入源不伪装配方，以及复制、
分享、备份、源码/库导出、删除和回收恢复。JVM 最终 **46 suites / 297 tests** 全通过。

`samples/cpp-authoring/ui` 新增可重复运行的自测入口 `M4bUiCheck` / `M4bResumeCheck`。
MI 8 上真实点击完成：勾选持久化保存、首次 `.so` 编译、重开恢复表单、将参数
`0x12345678→0x12345679` 确认覆盖；停止进程后新 PID 读取同一工程，再改为 `0x1234567A`，
手改 `.cpp` 后项目/表单/预览告警、放弃保留手改、确认脱离并保留源码、头文件、`.so` 与
schema 2。期间发现并修复“配方选项”同时设置说明与列表导致选项不可见的真实 UI 缺陷。
最终调试包 41,342,297 bytes，SHA-256
`1ea41e893c755cb009c01248d41e9dd278d677fbf2e01f7e013d568e98d42223`。完整记录见
[M4B 持久化配方验收](../cpp-studio-verification/m4b-recipes/README.md)。

## M4A 模拟核心的主机回归

[simulation.cpp](tests/simulation.cpp) 与 Android 的 M4A 模拟库共用
[sim_engine.h](simulation/sim_engine.h) 和同一批 `golden/*.cpp`、`review::Library` 测试替身。
`check.ps1` 将三个 golden 的入口符号重命名后编译进同一可执行文件，逐项核对 46 个场景的
返回码、输出、错误阶段、业务调用/读取/写入/校验次数和模拟数组变化。主机场输出
`M4A simulation cases: PASS (46)`；本轮重新执行完整脚本退出码 0，包含原有 refusal
8/17/12 个场景、严格编译与 NDK `aarch64-linux-android29` 的 30 个单元。

测试替身 [fixture.h](tests/fixture.h) 新增只在显式选择时触发的 `Fault::Scan`，原有默认
路径与断言不变。`check.ps1` 对三个**预期失败**的语法拒绝用例改用 `Start-Process`
捕获编译器 stderr，避免 Windows PowerShell 把预期的 `NativeCommandError` 当成脚本终止。
设备侧截图与结果见 [M4A 验收记录](../cpp-studio-verification/m4a-simulation/README.md)。

## 导出符号与固定指针链

2026-12-23 在 MI 8、Android 10、GGTool Clang 0.5.0 上验证了四类配方。开发版新增两种只读起步的表单，均可切换为单次固定值修改。界面与生成结果见下表。

| 表单 | 默认只读源码 | 勾选修改后 | 设备独立复核 |
| --- | --- | --- | --- |
| [导出符号](ui/symbol.png) | [symbol.cpp](recipe/symbol.cpp) | [symbol_write.cpp](recipe/symbol_write.cpp) | 自有 VMP 数组第 4 项为 888。下标 2 加 4 字节和下标 3 的结果一致，缺失符号返回定位错误 20 |
| [指针链](ui/chain.png) | [pointer_chain.cpp](recipe/pointer_chain.cpp) | [pointer_chain_write.cpp](recipe/pointer_chain_write.cpp) | 测试包内两层指针指向数组末项 777。分别置空第一、第二层，错误信息均含正确层号 |

[自动化运行日志](device/m2b-address-check.txt)记录了编译结果、SO 摘要和界面测试结果。[设备用例](device/AuthoringCheck.java)在同一测试进程内复核数组，写入 305419896 后再次调用返回 31，其他值不变，最终恢复初始快照。测试包自带的指针样例仅用于该测试进程。

- 全量 252 项 JVM 测试通过。四种配方的六份基准源码均通过源码导出、项目分享和快照复制验证。主机用例及 27 个 Android NDK 编译单元通过。
- [界面用例](ui/src/RecipeUiCheck.java)覆盖下标越界、无效链长、缺少起点、草稿切换、页面重建和保存。逐字比对修改版符号源码及只读指针链源码，再由实际插件编译。
- 独立 SDK 验证 APK 的 SHA-256 为 `b9cbe21211961c1832c30d6310662f2f9d637a130799c1ebe313a782f4e83972`。界面验证 APK 为 `ba14d9442a2997d9b4a4d1f15de6f8beb587ea20bb117bc08f3c30ce78e7d26e`。验证后已移除临时包，保留原参与者体验版。这轮自动化结果不计入首次使用者实测。

## 值搜索与类型显示

简易模式顶部可切换「基址 + 偏移」和「值搜索」。前者展示 Dword（4 字节整数）和 Qword（8 字节整数）。新版「值搜索」默认生成 `value_search_v2`，使用 `ggsearch.h` 的搜索 API v1，支持 10 种数值类型、比较/闭区间、自然/逐字节/步长对齐和带完整性的候选结果；默认只写可读写映射中完整且唯一的整数 Eq 命中。Round 6 起只保留类型化的 `value_search_v2`，旧 `value_search` 生成器、邻值筛选基准和兼容 API 已删除。表单保留各自输入、类型和草稿；保存只生成普通源码。完整语义见 [C++ 内存搜索 API](../../docs/cpp-memory-search-api.md)。[早期值搜索表单截图](ui/search.png) · [新版已知值搜索基准](recipe/memory_search.cpp)

以下为旧版值搜索在 2026-12-23 的回归记录，保留作历史；新版 `value_search_v2` 的验收见后续「内存搜索」记录。

- 全量 JVM 246 项通过，23 个 Android NDK 单元严格编译通过。覆盖数值边界、相邻值解析、候选上限、生成结果和标签映射。
- [页面测试](ui/src/RecipeUiCheck.java)用 Qword 预览超过 Dword 上限的数值。切换到值搜索后，相同输入触发越界提示。改回 1121 并填入相邻值后，两次切换和重建预览页均保留输入，保存的源码由插件编译通过。
- [靶场测试](device/AuthoringCheck.java)分别运行只搜 1121 和附加连续邻值 555、79 的生成结果。JNI 逐项检查自有靶场的两个数组，只有 T0 改为 12648430。重复调用时未命中，所有值均保持不变，最后恢复初始快照。SDK 主机用例另测了多命中和达到上限时的拒绝路径。

```text
value_search T0 1121 -> 12648430, other fields unchanged, repeat rc=21, reset PASS
value_neighbors T0 1121 -> 12648430, other fields unchanged, repeat rc=21, reset PASS
SDK CHECK PASS
Dword, Qword, search validation, switch drafts, recreate and compile PASS
RECIPE UI PASS
```

### M2b 完成记录

2026-12-23，本机完成 M2b 开发阶段的收尾验证。五类配方都能输出普通 C++ 源码，并支持适用的控件事件和安全开关。基址、导出符号和指针链支持固定或悬浮窗数值来源与单次/周期执行；值搜索支持固定或控件 Dword 新值、单次或控件事件。搜索 SDK v2 可按正负 Dword 项偏移筛选候选，最大 16 条、偏移绝对值不超过 4096，并在结果中区分初筛和过滤后的候选数量。旧 `findUniqueU32` 连续邻值接口保留。

- 搜索边界测试覆盖零偏移、重复位置、位置溢出、候选越界、相邻读取错误、唯一过滤、多个结果与初搜截断。值搜索配方逐字比对固定值与控件事件两个 golden 源码。
- `CppAuthoringEntryTest` 验证五类配方源码和控件事件源码进入导出 ZIP。`CppAuthoringShareTest` 将五类及只读/写入、事件/周期变体打包、解包和快照复制，逐项核对源码和头文件摘要。
- 值搜索所需 API v2 对旧版项目明确拒绝保存，保留现有 `ggtool.h` 和模块文件不变；普通 API v1 配方继续兼容。
- 本轮共 264 项 JVM 测试通过。`samples/cpp-authoring/check.ps1` 的主机故障用例和 NDK r27.3 android29 严格编译通过，Debug APK 构建成功。没有在 MI 8 安装或执行新版本，也没有进行首次使用者实测。

M2b 开发版已完成。首次使用者独立任务后来按用户 2026-12-24 指示移出本期范围，不再作为未通过项；当时未执行 M2b UI 操作的新增设备回归，后续已补齐[消息级真机回归](#m2b-ui-模块真机消息级回归)及后续调度、搜索、重注入设备证据。

## M2a

2026-12-23，MI 8，Android 10 / API 29，arm64，工作台调试版 1.0（1），GGTool Clang 0.5.0（5）。所有真机项目都位于独立测试包 `com.ggtool.authoring.check` 的私有目录。页面回归和运行器回归分别构建测试 APK，按顺序覆盖同一个测试包。没有更新用户的 GGtool，也没有访问用户项目。

### 首个配方与工程回归

- [生成器](../../app/src/main/java/mituran/gglua/tool/cppstudio/CppBaseOffsetRecipe.java)与[基准源码](recipe/base_offset.cpp)逐字一致。JVM 全量 242 项通过，失败、错误、跳过均为 0。覆盖无符号边界、进制、偏移相加溢出、转义、旧值保护、SDK 版本检查、草稿、覆盖冲突及保存失败回滚。
- [源码导出测试](../../app/src/test/java/mituran/gglua/tool/cppstudio/CppAuthoringEntryTest.java)检查三种入口、共享头、清单和重复关联的源码去重。[分享和复制测试](../../app/src/test/java/mituran/gglua/tool/CppAuthoringShareTest.java)用正式打包和解包逻辑重开 schema 1 项目，核对源码和头文件摘要，确认暂存文件没有进入分享包。测试只在本地读写 ZIP。
- [主机及严格编译](check.ps1)通过。Android NDK r27.3 使用 C++17、`-Wall -Wextra -Werror` 编译了 22 个单元，包含配方基准、最小脚本和现有模板。脚本模式的[示例](script_minimal.cpp)与 App 资产由教程同步工具和 JVM 测试共同校验。

### 页面自动化

[测试代码](ui/src/RecipeUiCheck.java)通过 Android Instrumentation 操作实际工作台、配方表单、确认弹窗和 Sora 编辑器。测试先从「新建模块」进入简易模式，修改后预览并放弃，核对项目配置、源码数量和 SDK 文件。再次新建时把 `u32` 新值设为 `4294967296`，修正为 `0x12345678`，检查名称和高级选项。重建预览页后返回修改，检查输入保留。占用测试项目的配置暂存路径，确认保存失败后没有空模块或新增 SDK，恢复路径后用原输入重试。

保存后先断言没有自动编译，再通过编辑器编译。重新打开普通源码，把 `kNewValue` 从 `0x12345678u` 改为 `0x12345679u` 后再次编译。随后在同一个项目创建脚本模式、专业模式模块，核对源码。最后验证覆盖确认前文件不变，确认后保留旧 SO 并提示源码已变更。

[字段报错截图](ui/range.png) · [完整预览截图](ui/preview.png)。两张图取自测试进程内的滚动内容，未包含系统栏及键盘。

```text
cancel PASS
failed save, header rollback and retry PASS
field correction, recreate, save without build PASS
build PASS 8c6c41f47f15e3768e0268f42d024a24e056927f9e2fe9359277b04f9b4d4711
build PASS a4583349adcda3787e5c5452ac5fccdc3e30c11d3eeec0eb20a205c9d3349e83
kNewValue 0x12345678u -> 0x12345679u PASS
three entries, confirmed overwrite, stale SO PASS
RECIPE UI PASS
INSTRUMENTATION_CODE: -1
```

另一次测试仅在隔离包内把编译插件查询指向不存在的包名，手机原插件保持安装。项目页显示「未安装 Clang」。保存编辑后的源码并尝试编译，编辑器保留，产物不存在，构建时间仍为零。输出 `missing compiler PASS: edited, saved, no build`。

### 独立靶场检查

[设备测试](device/AuthoringCheck.java)在测试包内调用 Java 生成器，核对基准文件，再经工作台打包和插件编译。未加载靶场库时返回 20。加载从仓库 [VMP 靶场 APK](../vmp-real-check/out/vmp-fixture.apk) 提取的原始 arm64 库后，现有运行器执行模块。靶场自身的 [NativeFixture](../vmp-real-check/app/src/main/java/com/ggtool/vmpfixture/NativeFixture.java) 独立检查 12 个字段，只有 T3 从 888 改为 `0x12345678`。再次执行返回 31，数组不变。最后复位并比对完整快照。未修改运行器或 ABI。

```text
process backend PASS (25)
script_minimal runtime PASS
recipe golden PASS, lookup rc=20, JNI T3 888 -> 305419896, repeat rc=31, reset PASS
recipe runtime PASS
recipe ELF PASS 682968 bytes 6397 ms SHA256 7f89b834b8d17b95426428b1f56f5b42aee02ae68a21ec0217e1685e3e8ee7da
process_module independent read-back and restore PASS
SDK CHECK PASS
INSTRUMENTATION_CODE: -1
```

页面测试 APK 的 SHA-256 为 `F724D3D4B4DB39A96220D27ED9DBBC32A3B2DB88CA633F9DE007826A907A4945`，靶场测试 APK 为 `E2838067FBCEC7A4319E60A6CB31C6A9C2F77A3E94008387E6A7F0A77BF3806F`。各次 SO 的散列仅标识当次产物。确定性检查针对生成源码。

收尾时核对了设备上的缺插件模拟包摘要 `24C0D355C7FE08CAB20E6B2D2829F384989B6F67E87A37EDE3B922D16BA6E401`，已卸载测试包并清理安装提示的临时 XML。原 GGtool、Clang 插件和 VMP 靶场均保留。重新构建的主应用调试包 SHA-256 为 `1F7D937B65F2148B8C341285E35851241A7C0BD97D2C9E4900322A5FB503C13B`。已检查主包包含配方页面、脚本示例与离线教程，不含页面自动化入口或模拟包名。

### 复测

在仓库根目录用 PowerShell 运行。设备须支持 API 29 或更高版本，已经允许调试并安装同签名插件。页面测试会在前台打开临时项目。运行器检查和两个页面测试请串行运行。

```powershell
python tools/sync_cpp_tutorial.py --check
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
.\samples\cpp-authoring\check.ps1
.\samples\cpp-authoring\device\build.ps1
.\samples\cpp-authoring\device\install.ps1
adb shell am instrument -w -r com.ggtool.authoring.check/mituran.gglua.tool.cppstudio.AuthoringCheck
.\samples\cpp-authoring\ui\check.ps1
.\samples\cpp-authoring\ui\check.ps1 -MissingCompiler
```

首次使用者实测已按用户 2026-12-24 指示移出本期验收范围；[历史任务卡与记录表](ui/novice-check.md)不再要求收集真人样本，也不是未完成项。M2a 以自动化、严格编译、插件编译与自有靶场记录验收。

### 独立实测包

2026-12-23，MI 8 的 [C++ 上手体验](../../dist/cpp-practice/GGtool-CPP-Practice.apk)包名为 `com.ggtool.authoring.practice`。值搜索版 SHA-256 为 `27E957289F14CECA56D3BAF64E09B72A73C7EB752BA1184F3BE01730F8139F68`。原三项任务仍使用「基址 + 偏移」以保持验收目标一致。[观察者说明](../../dist/cpp-practice/README.md) · [首屏](../../dist/cpp-practice/welcome.png) · [任务卡](../../dist/cpp-practice/task.png)

在仓库根目录运行 `./samples/cpp-authoring/practice/build.ps1` 可重新构建交付 APK。加 `-Check` 时另建、安装并运行 `com.ggtool.authoring.practice.check`，仅用于自动化回归。两者使用不同的私有目录。首次安装测试包可能需要在手机上确认。常规构建不加载 [practice.gradle](practice/practice.gradle)，实测包不含自动化入口。

[真机回归](practice/test/PracticeCheck.java)通过真实插件编译两次，验证三张任务卡、三种人工评定选项、指定输入框截图、修正后预览、源码差异和 ZIP 内容。测试直接调用与导出按钮相同的 ZIP 写入方法，未替使用者在系统文件选择器选取位置。输出 `PRACTICE PASS` 和 `INSTRUMENTATION_CODE: -1`。已核对并卸载自动化专用包。[自动化样例报告](practice/automation-sample.zip)包含模拟评定，仅用于核对格式，不计入新手样本。

## M0 评审范围

沿用[设计稿](../../docs/cpp-simplified-authoring-design.md) D-01～D-15。首批入口是 C++17 全局 `gg_user_entry`，不改 ABI。模式 A 保持 schema 1。SDK 由作者主动启用，构建状态使用实际送编的入口和全部头文件。旧的纯入口摘要只能验证入口，导入 SO 的关联摘要仍只跟踪源码。

三个评审文件使用 [fixture.h](tests/fixture.h) 的 8 个本地整数，每次调用重新构造。它们验证 API 形态与错误传播，不能用于证明设备或实际进程的结果。测试目录不进入 App 资产。可直接用于工作台的控件回显示例见 [ui_preview.cpp](ui_preview.cpp)，只依赖项目的 `ggtool.h` 和 `ggui.h`。

| 评审源码 | 正常结果 | 拒绝或失败 |
| --- | --- | --- |
| [base_offset.cpp](golden/base_offset.cpp) | 旧输入调用一次，输出 `updated 888 -> 900` | 越界或未对齐 24，旧值不符 31，不改测试数据 |
| [unique.cpp](golden/unique.cpp) | 旧输入调用一次，输出 `verified 1200` | 零个 21，多个 22，初选达到上限 23，邻值读取失败 30。后两种不能降级成唯一命中 |
| [ui.cpp](golden/ui.cpp) | 事件匹配且参数有效时输出 `applied 75` | 旧输入、tick、无关事件均调用一次并返回 `idle`。开关关闭、无效或缺失返回 50，必填值错误返回 11～15 |
| 三例共用入口 | 一条合法报文只进入业务函数一次 | 坏 JSON 或错误版本返回 10，业务函数调用零次 |

## 最小契约

- `Result` 是 `ResultValue<std::string>`。结果只能由值或 `Error{code,stage,message}` 构造。先判真再读 `value()`，失败时读 `error()`。移动值不需要复制。成功码为 0，输入 10，参数 11～15，定位 20～24，读取 30～31，写入 32，验证 33～34，内部 40，拒绝 50。输出限制为 200 个 UTF-8 字节并折成单行。
- `GG_MODULE(函数)` 在全局使用一次，可引用命名空间内的函数。无效报文直接报错。可选字段用 `text`、`boolean`，必填整数字段用 `requireInt`，严格十进制，拒绝加号、空白、尾随字符和溢出。初始开关须配置为关闭，已有历史值由运行器恢复。入口只判断当前快照。
- `GG_TRY(变量, 表达式)` 在花括号内作为声明使用，只求值一次，成功时绑定解包后的值，失败时原样返回错误。等价手写形式见下方。源表达式中的逗号合法。不要将宏直接放在无花括号的条件或循环下。
- 评审类型 `review::Library` 拥有测试数据，`Address<T>` 只在其生命周期内有效。偏移以字节计，评审仅支持对齐的 `u32`。有符号参数先验证范围再显式转换。`Change<T>` 记录 before、after 和测试区内的 offset。读回失败时数据可能已经改变。实际后端的适配及其验证另行记录。

```cpp
auto result = ctx.requireInt("speed", 0, 100);
if (!result) return result.error();
int speed = result.value();
```

## M1 验证记录

在 [check.ps1](check.ps1) 中使用 MinGW g++ 16.2.0 执行主机测试，使用 NDK 27.3.13390308 对 `aarch64-linux-android29` 以 `-std=c++17 -O2 -Wall -Wextra -Werror -fPIC -c` 编译 19 个单元。`mixed.cpp` 同时包含新旧头文件并关闭异常支持。脚本通过 `llvm-nm` 核对 5 个模块各有且只有一个全局入口，另有 3 个预期失败的语法测试，分别拒绝评审非法类型、重复入口和正式地址的非法类型。

[refusal.cpp](tests/refusal.cpp) 用与正式入口相同的输入分发和错误格式化代码，调用三个评审示例各自的 `evaluate`。每个场景都有独立数据，断言业务函数调用次数、读取次数、写入次数、验证次数、输出与所有数据项。共计 37 个场景，包括保护条件不满足时没有副作用、读取失败，以及测试替身模拟的恢复或验证失败。实际进程的权限与持久化行为尚未验证。

```text
entry, input, result and macro contracts: PASS
fixture boundaries, refusal and verification: PASS
production memory API with isolated fake backend: PASS
macro names and same-line declarations: PASS
ui-flow-test: PASS (click, tick, legacy, other button, malformed input)
base_offset review example: PASS
base_offset scenario checks: PASS (8)
ui review example: PASS
ui scenario checks: PASS (17)
unique review example: PASS
unique scenario checks: PASS (12)
ui_preview review example: PASS
hello review example: PASS
expected compiler rejection: PASS reject_type
expected compiler rejection: PASS reject_entry
android29 strict: PASS base_offset.cpp
global entry: PASS base_offset.cpp
android29 strict: PASS ui.cpp
global entry: PASS ui.cpp
android29 strict: PASS unique.cpp
global entry: PASS unique.cpp
android29 strict: PASS ui_preview.cpp
global entry: PASS ui_preview.cpp
android29 strict: PASS contract.cpp
android29 strict: PASS fixture.cpp
android29 strict: PASS names.cpp
android29 strict: PASS ui_flow_test.cpp
android29 strict: PASS mixed.cpp
global entry: PASS mixed.cpp
android29 strict: PASS refusal.cpp
android29 strict: PASS hello.cpp
android29 strict: PASS ui_memory_demo.cpp
android29 strict: PASS base_offset_write.cpp
android29 strict: PASS search_refine_write.cpp
android29 strict: PASS ui_control.cpp
```

### 工作台与离线教程

`./gradlew.bat :app:assembleDebug :app:testDebugUnitTest` 完成。统计来自 `app/build/test-results/testDebugUnitTest/TEST-*.xml`。[CppBuildInputsTest](../../app/src/test/java/mituran/gglua/tool/cppstudio/CppBuildInputsTest.java) 覆盖构建摘要、修改与重命名、跨目录复制、编译中途修改、旧记录、导入关联、失败保留产物、非覆盖安装、128 项限制、示例模块创建及保存失败恢复。

在工作台顶部“编译环境”添加 `ggtool.h`，再选“创建回显示例”。[SDK 速查与排错](../../docs/cpp-scripting-tutorial.md) 位于离线教程的“快速上手”章。运行 `python tools/sync_cpp_tutorial.py --check` 检查源教程、[编译样本](ui_preview.cpp)、打包模板和离线教程是否一致。检查 Debug APK 中三个资产与源码的摘要一致，未包含测试替身。旧项目沿用自己的 `ggui.h`，历史副本的输入校验可能不同。

```text
BUILD SUCCESSFUL in 1s
42 actionable tasks: 3 executed, 39 up-to-date
tests=223
failures=0
skipped=0
errors=0

checked app\src\main\assets\GGtutorial\cpp\manual.md
checked app\src\main\assets\cpp_sdk\examples\ui_preview.cpp
CppBuildInputsTest: 9 tests, 0 failures, 0 errors
app/build/outputs/apk/debug/app-debug.apk 110E8703DF0B1F2BCAEC4B0FB993AF72EA55AC3D44544BD2E3FC66F51B222DF3
dist/cpp-studio/ggtool-clang-plugin-0.5.0-debug.apk 446ACA5ABF0DC03F50C846C1F09476853A8BA5FC68C60F0E624C33051E247AA3
build/cpp-authoring/device/authoring-check.apk FCE5F69FFB8227A01944A355E45FE6FFB926BBE94D669ECD27A727639D7C5E4F
Signing identity: MATCH
assets/GGtutorial/cpp/manual.md matches=True
assets/cpp_sdk/examples/ui_preview.cpp matches=True
assets/cpp_sdk/ggtool.h matches=True
```

### 正式内存接口与隔离 Fake

`ggtool.h` 现在提供正式 `Library`、`Address<T>`、`Change<T>`、`read`、`patch`、`writeVerified`、`symbol`、`findUniqueU32`，以及固定指针链使用的 `readPointer`/`as<T>`。Android 构建通过 `ProcessBackend` 复用 `ggmemory.h`；[memory.cpp](tests/memory.cpp) 将隔离的 `Backend` Fake 显式传给 `Library::find`，正式 API 与故障测试因此使用同一套类型和控制流。没有注册全局可变后端，测试实现仍只位于 `samples/`。

本轮主机测试覆盖模块/符号定位、地址溢出、读写、旧值拒绝、写失败、权限恢复失败、读回失败、读回不一致，以及搜索零命中、多命中、候选截断、邻值失败和扫描失败。写失败与验证失败文本保留 `value may have changed`，不暗示自动回滚。`reject_memory_type.cpp` 验证非平凡复制类型不能实例化正式 `Address<T>`。

已实际执行 `./samples/cpp-authoring/check.ps1`：全部主机测试通过，新增正式内存接口测试输出 `production memory API with isolated fake backend: PASS`；NDK 27.3.13390308 对 19 个单元完成 `aarch64-linux-android29` 严格编译，包括 `memory.cpp` 与 Android `ProcessBackend`，零警告。这里只证明接口、Fake 故障路径和目标平台编译，**尚未重新执行 Clang 插件编译，尚未在真实进程或旧运行器中加载新 SO**。

可直接注入自有靶场的三份短源码位于 [native/](native/)：`base_offset.cpp`、`unique.cpp` 和 `ui.cpp`。它们已包含在上述 19 个 NDK 编译单元中，教程中的基址示例由 `sync_cpp_tutorial.py` 与该文件逐字同步。指针链测试覆盖两层解引用、空指针、分层读取错误、最终字段类型和指针变化后重新读取。

教程同步已执行 `python tools/sync_cpp_tutorial.py --check`。受影响的 `CppTutorialManualTest` 与 `cppstudio.*` 共 49 项 Android/JVM 测试通过，0 失败、0 错误、0 跳过。

设备侧最新 `device/build.ps1` 构建和签名校验成功，测试 APK SHA-256 为 `4AA1B8C2B3223862071236F10087F40DC1F20F887C2FA6F2DF7966D3D4EE85E9`。MI 8 在线，但 `adb install -r` 返回 `INSTALL_FAILED_USER_RESTRICTED: Install canceled by user`；随后 `pm path com.ggtool.authoring.check` 无输出，确认测试包未安装。因此本轮没有新的插件或真机执行结果，M1-11 的正式后端复测和 M1-12/M1-13 保持待办。
### 编译包路径回归

[CppBuildInputs](../../app/src/main/java/mituran/gglua/tool/cppstudio/CppBuildInputs.java) 在打包和刷新状态时复查入口和头文件路径。若入口越出 `src/`，或头文件快照含 `include/` 以外的路径，已编译模块显示“编译输入不可用”。即使越界文件与原文件内容一致，也不能通过检查。

[新增 4 项测试](../../app/src/test/java/mituran/gglua/tool/cppstudio/CppBuildInputsTest.java)检查入口越界、异常头文件快照、入口与展开大小超限，以及 ZIP 内的文件名和实际字节。双模块项目只打包所选模块的 `src/plugin.cpp` 和共享头文件，测试覆盖 `include/ggui.h`、`include/ggtool.h` 及 `include/ggui_bindings.h`。本轮只在本机运行，下面的 MI 8 记录对应上一次设备测试。

```text
BUILD SUCCESSFUL in 10s
42 actionable tasks: 8 executed, 34 up-to-date
tests=227
failures=0
skipped=0
errors=0
CppBuildInputsTest: 13 tests, 0 failures, 0 errors
app/build/outputs/apk/debug/app-debug.apk 7831A45B00427F7B4B38820A86626BAC2243365A8A298E547939DF5AE196D6E4
```

### MI 8 插件编译与示例回归

2026-12-23 在 MI 8（Android 10，API 29，arm64-v8a）验证了独立测试包 `com.ggtool.authoring.check`。手机原有 GGtool 1.0（1）和 GGTool Clang 0.5.0（5）。设备插件的 APK 摘要与上方仓库版本一致。测试只申请编译插件权限，项目均在测试包自己的缓存目录中创建。结束后已卸载临时包并确认包名消失，原有两包的路径、版本及更新时间均未变化。

1. [内置示例](device/ExampleChecks.cpp)由 NDK 从测试 APK 使用的五份固定源码编译，在测试进程内运行。主机与手机共用[返回码与输出断言](tests/example_cases.h)，共 25 项通过。三个评审示例只操作本地数组。
2. [设备测试](device/AuthoringCheck.java)复用工作台的 `CppBuildInputs`、`CppBuilder`、`CppElfVerifier` 和项目保存逻辑。插件完成六次编译，逐次核对返回长度、SHA-256、arm64 ELF 结构、两个 ABI 导出和构建状态。没有加载插件产物，旧运行器兼容性及正式后端等价性仍待验证。
3. [旧教程示例](../cpp-script-tutorial/hello.cpp)作为旧版 `code.cpp` 打开，迁移后源码摘要不变。首次编译后用入口摘要模拟旧记录，补齐到 127 个头文件（含两个旧 SDK 头），重新打开仍为 128 项。尝试加入 `ggtool.h` 时提示 129 项超限，输入摘要和上次成功的 SO 均不变。原项目可重新编译，重新读取配置确认新摘要已保存。

复测前先构建主项目，再运行 `./samples/cpp-authoring/device/build.ps1`。脚本使用 NDK r27.3，在本机签名测试 APK，并校验归档中的资源路径使用正斜杠。测试机需已有同签名的兼容插件。若首次连接遇到 `bindService=false`，先打开 GGTool Clang 一次。安装独立测试包后运行 `adb shell am instrument -w -r com.ggtool.authoring.check/mituran.gglua.tool.cppstudio.AuthoringCheck`。同时检查 `SDK CHECK PASS` 与 `INSTRUMENTATION_CODE: -1`，失败时 ADB 也可能返回退出码 0。

```text
INSTRUMENTATION_RESULT: stream=
MI 8 API 29
hello bundled NDK PASS (1)
ui_preview bundled NDK PASS (10)
base_offset bundled NDK PASS (2)
ui bundled NDK PASS (10)
unique bundled NDK PASS (2)
GGTool Clang 0.5.0
hello ELF PASS 308624 bytes 3171 ms SHA256 b70a8a30ddf73c51ac84a585c27b138bb1bbb9871a83fd72629fd7ecfb55aa3f
hello_128 ELF PASS 308624 bytes 3141 ms SHA256 de2710a455d3d48aaa9b0a24282a82a299f84d4cc1d52c1b57d4cad5530c3d45
legacy PASS (code.cpp migrated, 129 rejected, 128 rebuilt, digest upgraded)
ui_preview ELF PASS 342384 bytes 4774 ms SHA256 090649077616b84e84bb846e64897c692c6cb395a781ff57b20e30ad056f1a78
base_offset ELF PASS 341368 bytes 4726 ms SHA256 6710a518af0b1289389bf5c6933f6dabda2e957fae947e61f81c41e85ec9fd21
ui ELF PASS 347392 bytes 4981 ms SHA256 f16d070bb6ebdd0299036797a670968209f8be3bc1a693d5e2c5026f4cf465df
unique ELF PASS 341304 bytes 4646 ms SHA256 f72c53dc607577fa6a156b8149d18f45d2c18ff886ffb0b08c9068df0945fcf1
SDK CHECK PASS

INSTRUMENTATION_CODE: -1
```

同一份 `ui_preview.cpp` 在前一次测试中也生成了 342384 字节的 SO，SHA-256 为 `66a16814d4a384fd94b9a5c8f76a2af89e390e5c45b19ea4e3582580290ec1ad`，与上面这次不同。此处记录各次产物的完整性，跨次差异的原因仍待确认。

## MI 8 正式后端与旧运行器闭环（最新）

2026-12-23 在 MI 8（Android 10、MIUI 12.5.2、API 29、arm64）完成正式后端闭环。远程安装使用 [install.ps1](device/install.ps1)：脚本先核对前台为 `com.miui.securitycenter` 的“USB安装提示”、应用名为 `GGtool SDK Check`，再只点击“继续安装”；不选择“拒绝后下次安装不再提示”，不修改系统安全设置。没有弹窗但覆盖安装已成功时，脚本检查安装输出与包路径后直接返回。

[ExampleChecks.cpp](device/ExampleChecks.cpp) 的 `process backend PASS (25)` 使用正式 `ProcessBackend` 操作 `libauthoring_examples.so` 自己的导出数组，覆盖模块与符号定位、基址换算、唯一搜索、UI 参数写入、读回和指针链，并由独立全局值复核。

随后 [self_process.cpp](device/self_process.cpp) 由 GGTool Clang 0.5.0 编译为正式模块，经未修改的 `libggtool_runtime.so` 加载执行。它把自身测试库的基址、搜索和 UI 目标分别改为 900、1200、75；另一条 JNI 通道确认后，再通过同一模块恢复为 888、1121、555。`process_module` 产物为 691256 字节，SHA-256 `16ab88c598df999486756dafa5667392cd06f1f0b83f30766bfd528080283740`。这同时验证正式后端、插件产物和现有运行器 ABI。

测试期间曾出现一次测试脚本崩溃：首个 `hello` 已成功执行，但第二次编译覆盖同一路径、且已被运行器映射的 `compiled.so`。将每个样本改为独立的 `compiled-<sample>.so` 后复测通过；不是正式运行器缺陷，也没有修改运行器。

```text
MI 8 API 29
hello bundled NDK PASS (1)
ui_preview bundled NDK PASS (10)
base_offset bundled NDK PASS (2)
ui bundled NDK PASS (10)
unique bundled NDK PASS (2)
process backend PASS (25)
GGTool Clang 0.5.0
hello runtime PASS
hello_128 runtime PASS
legacy PASS (code.cpp migrated, 129 rejected, 128 rebuilt, digest upgraded)
ui_preview runtime PASS
base_offset runtime PASS
ui runtime PASS
unique runtime PASS
process_module independent read-back and restore PASS
process_module runtime PASS
process_module ELF PASS 691256 bytes SHA256 16ab88c598df999486756dafa5667392cd06f1f0b83f30766bfd528080283740
SDK CHECK PASS
INSTRUMENTATION_CODE: -1
```

最终测试 APK SHA-256 为 `B5A71404DA71F6886324AA3777634BB9B39847F8217E90E31F9FFE475EFB7BD9`。验收结束后已卸载 `com.ggtool.authoring.check` 并删除推送的临时文件；`pm path` 确认测试包不存在，原有 GGTool Clang 插件仍保留。本节替代前文“正式后端接入后尚未复测”的阻塞状态。

## 内存搜索 M5：类型化值组可视作者层（Round 3）

2026-12-24，在无手机控制阶段补齐原“手工 typed Pattern 组仅 SDK”的作者层。`CppPatternGroupRecipe` 解析 `偏移:类型 比较 值 [第二值]`（例如 `0:U32 = 1121`、`8:U32 in 79 79`），支持十种 I/U/F 类型、Eq/Ne/顺序/闭区间/位比较、十进制或十六进制整数、十进制或十六进制浮点、inf/nan、注释；校验首项偏移0、严格递增不重叠、最多64 token、span≤65536及所有值类型范围。它生成强类型 `std::variant::emplace<T>` 的 `gs::Pattern`，工作台“值组模式”只读表单提供库/条件文本/只读范围/Natural·Byte·Stride/步长/候选与读取预算，预览显示条件数、span 与首 token 类型。

生成代码只调用一次 `Session::beginPattern`，不解析 UI 文本、不发异步模式请求、不写内存；Partial 只报告候选数。默认参数基准在 [pattern_group.cpp](recipe/pattern_group.cpp)。`CppPatternGroupRecipeTest` 7 项通过，`CppAuthoringShareTest` 把该 golden 纳入分享/复制重开；最终 JVM 共 **390 tests / 53 classes，0 failures/errors/skipped**。全量 [check.ps1](check.ps1) 主机和 Android29 strict C++ 回归 exit0，新增 `pattern_group.cpp` NDK strict PASS。最新正常 debug APK 为 42,909,445 bytes，SHA-256 `4B17D7F8433556E44B26BD84D876E104C433DA9F2033374186D2978CA3ED3A0C`。

[AuthoringCheck.java](device/AuthoringCheck.java) 新增 `verifyPatternGroup`（真实插件编译后在 `libvmpfixture.so` 调用 `beginPattern`，期望 5 token 唯一命中且只读），[RecipeUiCheck.java](ui/src/RecipeUiCheck.java) 新增 `checkPatternGroupRecipe`（草稿→预览/重建→保存→生成器逐字比对→编译）。2026-12-24 16:06 后用户重新连接 M2012K10C / Android 11，启动插件编译服务后两条新流程均通过：作者工具输出 `pattern_group COMPILE OK 732304 bytes 6576 ms`、`pattern group complete: candidates 1; report only, not written rc=0`、`pattern_group real beginPattern matched five typed tokens; read-only PASS`，最终 `SDK CHECK PASS`；工作台输出 `pattern_group typed draft, summary, recreate, save and compile PASS`、`RECIPE UI PASS`，并产生 [pattern-group-android11.png](../cpp-studio-verification/memory-search/screens/pattern-group.png) 与 [pattern-group-preview-android11.png](../cpp-studio-verification/memory-search/screens/pattern-group-preview.png) 真机截图。2026-12-24 16:18 后 MI 8 / Android 10 / API 29 接入，同一作者检查 APK 在 MI8 运行 220 s 最终 `SDK CHECK PASS`，其中 `pattern_group COMPILE OK 732304 bytes 8918 ms`、唯一命中只读及 `verifyPatternGroup` PASS；UI 自动化在 MI8 运行 89 s 输出 `RECIPE UI PASS`，含新类型化值组的草稿/重建/保存/编译，截图 [pattern-group-android10.png](../cpp-studio-verification/memory-search/screens/pattern-group-android10.png) 与 [pattern-group-preview-android10.png](../cpp-studio-verification/memory-search/screens/pattern-group-preview-android10.png)。MI8 首次 UI 运行暴露测试 harness 在较早套件未滚到列表顶部，只在 `RecipeUiCheck` 的 `checkUnknownSearchRecipe`/`checkAddressRecipes` 前补 `scrollToPosition(0)`；最终 UI 测试 APK SHA-256 `298D38666A0EEFFBAAB1C4E7FEA620F2F7D9F640E8490B452C48CCE425FDB919`，没有改生产代码或正常 APK。两台手机的 authoring/UI instrumentation 日志、Android10/11 的 core/reader/host-manager/64 MiB benchmark 与模拟器补充证据见 [内存搜索验收记录](../cpp-studio-verification/memory-search/README.md)。

## Round 5：便捷内存搜索 API `gg::memory`

为降低手写样板，[ggsearch.h](../../app/src/main/assets/cpp_sdk/ggsearch.h) 在 search API v1 内新增增量命名空间 `gg::memory`（`gg` 是 `ggtool::script`）：`Options` 管对齐/步长/限额；`findUnique<T>` 搜索结果完整唯一才返回类型化 `Found<T>`，保证只搜可写映射、否则 `PartialSession/NoCandidate/Multiple`；`Found::read<U>(offset)` / `patch<U>(offset, expected, next)` 按非负字节偏移读写，偏移及宽度须在同一可写 region；`replaceUnique<T>` 只允许8种整数类型，一行内完成旧值复核、写入与读回；`findGroup<T>` 用 `eq/lt/inRange/...<T>(offset,...)` 构造多类型 token，自动按 byteOffset 排序，完整唯一时返回组首 Found。底层 `gs::Session` 仍可用于只读枚举、模糊/未知条件、异步句柄等全部能力，`api_manifest.json`/补全已加入新符号及 `gg::memory::` 别名。

工作台默认整数 Eq 写入配方也已改用该便捷层：[memory_search.cpp](recipe/memory_search.cpp) 从58行缩到 **32行 / 1262 bytes**，SHA-256 `60A726D6E849B188DB7AEEF8F16C662B849B5A42836B480A9DFB6ABE7F31F576`，仍只对可写映射的完整唯一整数 Eq 做旧值复核和写后读回；只读/范围/浮点报告继续使用底层 API。2026-12-24 最终 JVM **390 tests / 53 classes 全通过**，主机 `search.cpp` 新增 `easy memory facade: PASS` 且全量 `check.ps1` host+Android29 strict exit0（见 [check.ps1](check.ps1)）。MI8 / Android10 上重建并运行 [AuthoringCheck.java](device/AuthoringCheck.java)：compact `memory_search` 写入/重复零命中/reset PASS；新增 `verifyQuickFacade` 真实编译758496 bytes，调用公共 `findUnique`、`findGroup`、`Found::read<uint32_t>(8)`/`patch<uint32_t>(8,79,777)`，输出 `quick group updated 79 -> 777 rc=0`，只改 T2、重复rc21、读回/reset PASS，最终 `SDK CHECK PASS`。重建 UI 测试 APK 后 `RecipeUiCheck` 仍 `RECIPE UI PASS`，compact 预览/保存/生成器逐字/插件编译通过。该轮正常 debug APK 42,957,905 bytes，SHA-256 `BDACCC676D3800F5775D7B6BACEAA352D267740696AF95A53DD30F4BB19B9E38`。教程同步后又强制重跑 390 项 JVM 测试并重建，最终正常 debug APK **42,925,829 bytes，SHA-256 `7CB427561455472B29DFDF16C4B0669F6CF6A27C87114A9971DDB596FDA578E9`**；代码未变，更新的是教程、示例与 App 内置手册。Round5 只在持续在线的 MI8/Android10 补跑，Android11 前轮证据不冒充本轮便捷层复测；详细日志/哈希见 [内存搜索验收记录](../cpp-studio-verification/memory-search/README.md) 第6节。
