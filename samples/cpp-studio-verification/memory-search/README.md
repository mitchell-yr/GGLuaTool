# C++ 内存搜索实现与验收记录

日期：2026-12-24。目标契约是 [C++ 内存搜索完善方案](../../../docs/cpp-memory-search-design.md)；用户手册是 [C++ 内存搜索 API](../../../docs/cpp-memory-search-api.md)。

## 1. 设备与结论

最终验收覆盖两台真实设备：**M2012K10C / Android 11 / API 30 / arm64-v8a，serial `oftw7tjrjfmnbm4x`**，以及用户于 2026-12-24 16:18 重新接入的 **MI 8 / Android 10 / API 29 / arm64-v8a，serial `e848a359`，MIUI 12.5.2 / V12.5.2.0.QEACNXM，内核 4.9.186 aarch64，4096-byte page**。Android 10 接入后已在 MI8 上重新完成本轮的 native core、真实 reader、64 MiB benchmark、host manager、全量作者工具 instrumentation 和工作台 UI 自动化，均为本轮新引擎结果，不引用旧日 Android 10 历史记录充当验证。用户还允许使用本机已有 **Pixel_10 AVD（sdk_gphone16k_x86_64 / Android 17 / API 37 / x86_64 / 16 KiB page）**，作为 §3.4 的额外补充；它不替代两名真机。

- **Android 10 与 Android 11 都有本轮真机证据**：安全 reader 探针、同源内核 15 组、记忆搜索作者编译/运行（含未知值异步 refine、字节模式、类型化值组）、工作台 UI 自动化、host manager standalone probe 在两台设备全部 PASS，详见 §3.1、§3.5、§4。
- 两台设备分别完成自进程 64 MiB 的吞吐/内存记录（见 §3.3、§3.6），范围、类型、读取量、完整性、命中密度、耗时、吞吐和 VmHWM 都留档；这是各一次工程记录，不包装成统计置信区间或所有设备的性能承诺。
- M6 指针扫描、地址掩码、XOR 加密值等按设计文档是独立后续课题，不纳入基础搜索完成声明。M5 的 Pattern/BytePattern、AOB/HEX/UTF-8/UTF-16LE 作者解析器、可视 `byte_pattern` 配方以及 Round 3 的强类型 `pattern_group`“值组模式”均已实现；`verifyPatternGroup` 与 `checkPatternGroupRecipe` 已在 Android 11 和 Android 10 两台真机运行通过。

## 2. 实际交付

| 层 | 落点 |
| --- | --- |
| 旧 API 加固 | `ggtool.h`、`ggmemory.h`：多取一个候选、约束前置校验、邻值不可读仅淘汰、Region fileOffset/inode |
| 同步内核 | `app/src/main/assets/cpp_sdk/ggsearch.h`，`ggtool::search`，`kSearchApiVersion=1` |
| 跨事件宿主 | `app/src/main/assets/cpp_sdk/gghost.h`、`app/src/main/cpp/host_search*`、`inject_runtime.c`、重建的 `libggtool_runtime.so` 与 bridge dex |
| 生成器/工作台 | `CppMemorySearchRecipe.java`、`CppUnknownSearchRecipe.java`、`CppRecipeActivity.java`、`CppAuthoring.java`、SDK 多 header 安装/更新/回滚、补全清单 |
| 模式作者工具类 | `CppBytePatternParser.java`：AOB/HEX 通配/文本编码转 `BytePattern` 的 bytes/mask 与 C++ 初始化 |
| 字节模式配方 | `CppBytePatternRecipe.java`、`CppRecipeActivity`“字节模式”只读表单、四个 `byte_pattern*.cpp` golden |
| 类型化值组配方（Round 3） | `CppPatternGroupRecipe.java`、`CppRecipeActivity`“值组模式”只读表单、`CppAuthoring.PATTERN_GROUP`、`pattern_group.cpp` golden；10 种类型/比较解析为强类型 variant initializer，工作台生成 `Session::beginPattern` |
| 兼容 | 旧 `value_search` / `findUniqueU32*` 继续存在并按旧格式打开；新生成 ID `value_search_v2` / `unknown_search` |
| 手册 | `docs/cpp-memory-search-api.md`、教程/内置手册同步、`api_manifest.json` 与完成状态 |

## 3. 主机与静态验证

### 3.1 搜索内核

- 命令：`g++ -std=c++17 -O2 -Wall -Wextra -Werror -I app/src/main/assets/cpp_sdk -I samples/cpp-authoring/tests samples/cpp-authoring/tests/search.cpp -o build/search-dev/search.exe && build/search-dev/search.exe`
- 结果：`SEARCH CORE TESTS PASS`。覆盖 10 类型、比较/范围/位型、NaN/±0、对齐/stride、跨块及窗口、零/恰好/超过 maxHits、maxBytes/deadline/取消、部分短读、多 region、refine generation/旧快照不可变、映射丢失、未知变化六类、模式跨块/通配、旧 API 回归。
- 同源测试用 NDK `aarch64-linux-android29-clang++ -std=c++17 -O2 -Wall -Wextra -Werror -static-libstdc++` 交叉编译后在 Android 11 真机执行，同样全 PASS；说明 32 位变体/ARM 解码/比较路径与主机一致，详见 `logs/core-android11.txt`。
- **Android 10 MI8 同源内核复验**：用同一命令重新编译 `search.cpp`（含 `-Wl,-z,max-page-size=16384 -static-libstdc++`）并推送到 MI8 `e848a359` 的 `/data/local/tmp/ggtool-search-check-mi8` 原生执行，15 组全 PASS，末行 `SEARCH CORE TESTS PASS`，exit0；含 numeric boundaries、patterns/bytes 的 stride 修复。原始记录 `logs/core-android10.txt`。镜像/二进制运行完删除，不改变内核或权限。
- 安全 reader 探针源码 `samples/cpp-authoring/device/reader_probe.cpp`；真机结果 `READER anon=PASS`、`read_only=PASS`、`stale_pre_munmap=PASS`、`stale_post_munmap=PASS`（bytes=0 errno=5 EIO）、maps 计数 PASS。原始输出来自 `adb shell /data/local/tmp/ggtool_reader_probe`，详见 `logs/reader-android11.txt`。探针只读 `/proc/self/mem`，只对自身进程可读映射。
- **Android 10 MI8 reader 复验**：同一 `reader_probe.cpp` 用 NDK API29 aarch64 编译并在 MI8 自进程执行，4096-byte 页面；输出 `READER anon=PASS count=1 bytes=4096 regions=1/1`、`READER read_only=PASS count=1`、`READER stale_pre_munmap=PASS stale_post_munmap=PASS bytes=0 errno=5`、`READER maps=PASS total=77 readable=65 writable=31 executable=8 anonymous=38 stack=1`、`READER RESULT=PASS`，exit0。原始记录 `logs/reader-android10.txt`。这是本轮真实 `/proc/self/mem` + `pread` 的 Android10 结果，不是旧历史记录。
- `samples/cpp-authoring/check.ps1` 全量主机与 Android29 strict C++ 回归 exit 0；包括 `memory_search*.cpp`、`unknown_search*.cpp`、`byte_pattern*.cpp` 及 Round 3 的 `pattern_group.cpp` NDK strict 编译，日志为 `logs/cpp-regression-host-android29.txt`。

### 3.3 Android 11 自进程吞吐与内存记录

`samples/cpp-authoring/device/search_benchmark.cpp` 是独立 NDK 可执行文件，只对自己的 64 MiB 匿名可读映射通过真实 `pread` 搜索；可执行文件不进 App。`logs/benchmark-android11.txt` 原始结果（每项 complete、1 候选、读取 67,111,933 bytes 含块重叠、0 read error）：

| 模式 | wall | 按逻辑读取量计的吞吐 |
| --- | ---: | ---: |
| Natural U32 | 299.739 ms | 213.53 MiB/s |
| Byte U32 | 397.840 ms | 160.88 MiB/s |
| 掩码字节窗口 `67 E6 09/0F 6A`（Byte） | 127.590 ms | 501.63 MiB/s |

进程 VmHWM 前后约 68.5/69.0 MiB（包含测试自身已经填充的 64 MiB 映射）。这是 Android 11 单机单次工程检查，不是统计置信区间。

### 3.6 Android 10 MI8 自进程吞吐与内存记录（Round 4）

同一 `device/search_benchmark.cpp` 用 NDK `aarch64-linux-android29-clang++ -std=c++17 -O2 -Wall -Wextra -Werror -static-libstdc++ -Wl,-z,max-page-size=16384` 编译，在 MI8 Android10 原生执行；设备 ABI 标签 `arm64-v8a`，映射 64 MiB（67,108,864 bytes），每项读 67,111,933 bytes（含块重叠）、`complete=yes stop=0 candidates=1 read_errors=0`、命中密度 1/64 MiB，`BENCH RESULT=PASS` exit0。原始记录 `logs/benchmark-android10.txt`：

| 模式 | wall | session | 按逻辑读取量计的吞吐 | VmHWM 前/后 |
| --- | ---: | ---: | ---: | ---: |
| Natural U32 | 226.447 ms | 226.119 ms | 282.64 MiB/s | 68,168 / 68,716 KiB |
| Byte U32 | 805.489 ms | 805.166 ms | 79.46 MiB/s | 68,168 / 68,716 KiB |
| 掩码字节窗口（Byte） | 194.078 ms | 193.749 ms | 329.78 MiB/s | 68,168 / 68,716 KiB |

**双机数据并列**（Android10 MI8 / Android11 M2012K10C）：Natural U32 282.64 / 213.53 MiB/s，Byte U32 79.46 / 160.88 MiB/s，掩码字节 329.78 / 501.63 MiB/s；两台都三项完整、唯一命中、0 读错。两表范围、类型、命中密度、耗时和峰值内存均已记录，可据此比较 CPU/内存带宽差异；没有预先约定的硬性能门槛，不把较快机器数字外推到所有设备，也不把一次测量当统计显著结论。新增 benchmark 源码只把 ABI 标签改为编译期选择，三种查询/读取路径与 Round2 Android11 实测相同。

### 3.4 Pixel_10 API 37 x86_64 模拟器补充回归（Round 3，无手机阶段）

本机已有 AVD 通过 `emulator -avd Pixel_10 -no-window -no-audio -no-boot-anim -no-snapshot-load -gpu swiftshader_indirect` 启动；授权仅在该 AVD 的 USB 调试对话框确认。设备属性原始记录 `logs/emulator-api37-properties.txt`：`sdk_gphone16k_x86_64`、Android 17 / API 37、`ro.product.cpu.abilist=x86_64,arm64-v8a`、PAGE_SIZE 16384、内核 `Linux 6.12.58-android16-6 x86_64`。最终正常 debug APK 安装为 `Success`，冷启动 `mituran.gglua.tool/.MainActivity` 返回 `Status: ok / Complete`（记录 `logs/emulator-api37-app-smoke.txt`），截屏见 `screens/emulator-api37-home.png`，logcat 未出现该包 FATAL/UnsatisfiedLink。

- **同源同步内核**：用 NDK x86_64 clang++ `-std=c++17 -O2 -Wall -Wextra -Werror -static-libstdc++ -Wl,-z,max-page-size=16384` 从 `samples/cpp-authoring/tests/search.cpp` 交叉编译，经 `adb push` 到 `/data/local/tmp/ggtool-search-check16` 后原生执行；`logs/emulator-api37-core.txt` 全部 15 行 PASS，末行 `SEARCH CORE TESTS PASS`，exit 0（覆盖 numeric boundaries、patterns/bytes 的最近 stride 修复）。这是 Android API37 x86_64 的补充，不是 Android 10/11 手机数据。
- **安全只读 reader**：同一 NDK x86_64 编译 `device/reader_probe.cpp`，在模拟器自身进程运行：`READER anon=PASS count=1 bytes=16384 regions=1/1`、`READER read_only=PASS count=1`、`stale_pre_munmap=PASS stale_post_munmap=PASS bytes=0 errno=5`、`READER maps=PASS total=120 readable=90 writable=45 executable=9 anonymous=78 stack=1`、`READER RESULT=PASS`，exit 0。日志 `logs/emulator-api37-reader.txt`。只读 `/proc/self/mem`，不修改其他进程，不绕过权限。
- **64 MiB 自进程 benchmark**：`device/search_benchmark.cpp` 改为编译期按 ABI 输出标签后同法交叉编译运行；`logs/emulator-api37-benchmark.txt` 显示三项均 `complete=yes stop=0 candidates=1 bytes=67111933 read_errors=0`；Natural U32 65.164 ms / 982.18 MiB/s、Byte U32 197.878 ms / 323.45 MiB/s、掩码字节 58.900 ms / 1086.64 MiB/s；VmHWM 从 69344 KiB 到 69716 KiB，`BENCH RESULT=PASS`，exit 0。这是主机虚拟化 AVD 单次工程记录，不能与手机性能数字合并，也不据此修改跨机型性能承诺。
- **App/作者检查的模拟器限制**：最终正常 APK 冷启动通过；重建后的 `authoring-check.apk`（928,556 bytes，SHA-256 `39F14B653A00897FAF6DC811DD2BC6035A0F76F022AB38606BEC419FA2740C07`）安装成功，instrumentation 中 5 个 bundled NDK example（27 case）和 `process backend PASS (25)` 通过，随后 GGTool Clang 插件 0.5.0 在 ARM native-bridge 下执行 `libclang_driver.so` 时报 `CANNOT LINK EXECUTABLE ... library "libclang-cpp.so" not found: needed by main executable`，`compile[0] exit=1`。虽然宿主侧 APK 中存在并解压了该 arm64 库且插件在手机可用，模拟器的 bridge 不能完成插件编译，因此本轮未在模拟器跑通插件生成模块、作者新 `verifyPatternGroup` smoke、`RecipeUiCheck` 或新值组 UI 表单。原始结果 `logs/emulator-api37-authoring-partial.txt` 明示 `COMPILE_FAILED`，仅作为限制证据，不作为 SDK CHECK PASS。

### 3.2 宿主管理器

- `tests/host_search/run.ps1`：真实 manager/synthetic backend，worker/sweeper 线程、TLS 所有权、ABI、TTL、数量/内存上限、取消 running/queued、release、revoke/clear、ChangeCondition、未知基线、生命周期 hook、错误输入共 **11 组 PASS**。日志见 `logs/host-manager-host.txt`。
- `tests/host_search/run_android.ps1 -Serial oftw7tjrjfmnbm4x`：把真实 runtime `.so` 和用 `gghost.h` 编译的探针模块推入 `/data/local/tmp`，由与 loader 相同 scope hooks 的 driver 执行。真机输出：`begin_ok gen=1 count=1 found=1`、`refine_ok gen=2 count=1`、`release_ok state=released`、`unknown_ok gen=2 count=1`，exit 0。原始 log 见 `logs/host-manager-android11.txt`，摘要在 `logs/host-manager-android11-summary.txt`。
- **Android 10 MI8 host manager 复验**：`tests/host_search/run_android.ps1 -NdkVersion 27.3.13390308 -Serial e848a359` exit0，用同一 runtime 1,411,416 bytes 和编译的 probe/driver 推入 MI8 临时目录后执行。输出 `[begin] rc=0 ... gen=1 count=1 page_total=1 page_hits=1 found=1 observed=1516993677 expected=1516993677 rc=0 user_rc=0`、`[refine] rc=0 ... gen=2 count=1 ... observed=324508639 expected=324508639 rc=0 user_rc=0`、`[release] rc=0 ... state=released rc=0 user_rc=0`、`[unknown] rc=0 ... gen=2 count=1 rc=0 user_rc=0`。日志 `logs/host-manager-android10.txt`；完成后移除 `/data/local/tmp/ggtool_host_search`。这验证了 Android10 上真实 runtime 的独立 worker、generation、页、释放、owner/unknown 路径。
- Runtime 链接为 API29，16 KiB max-page-size，静态 libc++；`llvm-readelf -d` 仅 `libdl/liblog/libm/libc`，没有 `libc++_shared.so`；版本脚本导出 3 个 JNI 与 6 个 host C hooks。
- `libggtool_runtime.so` 1,411,416 bytes，SHA-256 `5FAD27B163FC3774B0C4993F37B5E7B4C966F93AFB36C5B96A2876E52B1ABE5C`；`bridge.dex` SHA-256 `E323698B26F4FB2FD73337083CA78A0CADD1DE04E541B8357173F502273D31F3`。

## 4. JVM 与工作台

- `gradlew.bat :app:testDebugUnitTest :app:assembleDebug`（Round 3 最终）：**BUILD SUCCESSFUL**，**53 个测试类/XML、390 tests, 0 failures, 0 errors, 0 skipped**。在 Round 2 的 383 项上新增 `CppPatternGroupRecipeTest` 7 项：默认 golden、10 类型边界与 typed initializer、10 比较符/浮点位值、显式 stride/只读、注释/别名/十六进制/最小整数、畸形/不安全输入拒绝、周期/数值源拒绝。`CppAuthoringShareTest` 的多配方分享/复制重开清单包含 `pattern_group`；SDK 多 header 安装/备份/回滚/补全测试仍在总数内。最终原生日志 `logs/jvm-and-assemble-debug.txt`。
- 正常 debug APK：`app/build/outputs/apk/debug/app-debug.apk`，**42,909,445 bytes**，SHA-256 **`4B17D7F8433556E44B26BD84D876E104C433DA9F2033374186D2978CA3ED3A0C`**。由最终 390 项 JVM 的同一正常 Gradle 构建产出（非 UI/authoring 测试包）。
- 教程/内置手册同步 `python tools/sync_cpp_tutorial.py --check` 通过；本地文档链接检查 0 缺失。
- 新 `pattern_group.cpp` 3326 bytes，SHA-256 `60F7E252210E4D2E9856A57084393612227C91413F4574469D907C64DFBE55C4`，已通过 NDK Android29 strict 编译并纳入全量 host/Android check exit0。

### 4.1 作者工具/真实运行（Android 11 instrumentation）

Round 3 的 `samples/cpp-authoring/device/build.ps1` 生成自签名 test APK（928,556 bytes，SHA-256 `39F14B653A00897FAF6DC811DD2BC6035A0F76F022AB38606BEC419FA2740C07`），与同签名 GGTool Clang 0.5.0 插件一起安装到 M2012K10C / Android 11 手机。首次直接运行提示 `bindService=false`，启动新安装的插件（`ToolchainActivity` 显示编译服务已就绪）后运行 `am instrument -w com.ggtool.authoring.check/...AuthoringCheck` 成功，耗时 172 s。当前完整输出 `logs/authoring-android11.txt`，最终 `SDK CHECK PASS` / `INSTRUMENTATION_CODE: -1`，包括：

- 既有 hello/UI/base/unique/目录/指针链/控件/调度等回归通过；真机确认已安装的插件版本 0.5.0（UI 日志显示设备原装 GGTool 主应用还是 0.4.0，未替换主应用）。
- 新 `value_search_v2`（生成默认位）编译、运行：`memory_search complete unique U32 updates T0, repeat rc=21, reset PASS`；T0 1121 -> 12648430，只有 T0 改变，再搜零候选，JNI reset 恢复。
- `unknown_search` 实际**异步 worker**：`unknown baseline complete: candidates 1024; refineChange queued rc=0`；独立已编译的 memory_search 模块只写 T0 1121 -> 12648430 后，下一次触发把 `Changed` 入队；`unknown search complete: generation 2, candidates 1; report only, not written rc=0`；NativeFixture 快照确认除 T0 外全不变，脚本不写目标（写来自独立 module）。
- `byte_pattern` 真机：Java 把 16 字节精确模式 `61 04 00 00 2B 02 00 00 4F 00 00 00 78 03 00 00` 编成 bytes/mask，插件编译实际生成模块；调用公共 `beginBytes` 输出 `byte pattern complete: candidates 1; report only, not written rc=0`，再次调用结果相同且 NativeFixture 快照不变；覆盖了类型组 stride 修复后的 `beginBytes` 真机路径。
- 最终 `SDK CHECK PASS`。

- **Round 3 类型化值组真机通过**：`CppPatternGroupRecipe` 加入 javac 源列表，`AuthoringCheck.verifyPatternGroup` 生成 `pattern_group_probe`（5 个 U32/U16 token，含 U32 等值、U16 等值、闭区间及 U32 尾字段），经 `CppBuildInputs.pack`→插件真实编译→`RuntimeCheck.invoke`→公共 `beginPattern`。日志给出 `pattern_group COMPILE OK 732304 bytes 6576 ms`、`pattern group complete: candidates 1; report only, not written rc=0`、`pattern_group real beginPattern matched five typed tokens; read-only PASS`；重复调用结果相同且 NativeFixture 快照不变。该新 APK 曾在 API37 模拟器上到插件 native-bridge 链接失败之前（§3.4 的边界记录），但上述 PASS 是后续 Android 11 真机日志，不混用模拟器结果。

### 4.2 工作台 UI 自动化（Android 11）

使用 `samples/cpp-authoring/ui/check.gradle` 注入 `RecipeUiCheck` 真机自动化（实际表单控件/重建/转屏状态/预览/保存/编译），Round 3 在 M2012K10C / Android 11 重新运行 73 s，最终输出 `RECIPE UI PASS`、`INSTRUMENTATION_CODE: -1`，见 `logs/recipe-ui-android11.txt`。覆盖：

- 旧 Qword/值搜索草稿、切回、错误校验；新 `value_search_v2` 的类型/比较/只读/步长/限额切换、草稿保持、重建恢复、预览/保存、源码与生成器逐字一致、ggsearch.h 安装、插件编译；
- 新增“未知值搜索”入口、I32 有符号/DeltaInRange −10..10/只读/Byte/限额表单、草稿/重建、预览/保存、gghost.h 安装、插件编译；
- 新增“字节模式”入口：多行 `DE A? ??\nEF`、只读、Stride2/maxHits256，预览显示字节数4/通配字节2/步长2/include ggsearch.h 且不要求 gghost.h；重建恢复计数、保存源码逐字等于生成器、插件编译；真实真机输出 `byte_pattern draft, wildcard counts, recreate, save and compile PASS`。
- 原有地址/控件/取消/回滚路径回归通过。
- 真机自动化发现并修复了一个真实 UI 问题：新单选组初始 checked=true 在 addView 前设置导致 RadioGroup 不跟踪初始选中，切换后可以同时亮起两个选项并使写入开关状态错误。修复为添加后再 `group.check`；随后 UI 自动化通过。测试辅助修改也包含在 `samples/cpp-authoring/ui`。
- 屏幕捕获（由测试自身的 body.draw 生成，不含其他应用）保存在 `screens/search.png`、`search-preview.png`、`unknown-search.png`、`unknown-search-preview.png`、`byte-pattern.png`、`byte-pattern-preview.png`。
- **Round 3 类型化值组 UI 真机通过（Android 11）**：新 `checkPatternGroupRecipe` 进入“值组模式”，填写 `0:i8 < 127 / 1:u8 <= 255 / 2:f32 = -0.0 / 6:f64 in -inf inf`，开启只读、展开高级后选 Stride4、maxHits128；断言预览/重建后的“条件数 4 · span 14 字节 · 首条件类型 i8”、步长及 `include/ggsearch.h`，保存后源码逐字等于新生成器并由插件编译。日志输出 `build PASS 2edccbc2a642c37dafac2de6c7a98a0a50aa5e41aa8c587faa709399524ae4a5`、`pattern_group typed draft, summary, recreate, save and compile PASS`、`RECIPE UI PASS`。该次 M2012K10C 运行使用的 UI 测试 APK 为 42,989,269 bytes，SHA-256 `E246B71097E17E691566CC7E7BA092323F036570AB6F8099EA08927DB1172804`。从测试应用私有 files 拉取的 `screens/pattern-group.png`（初始强类型条件表单）与 `screens/pattern-group-preview.png`（重建后只读预览、Stride4、span14 和生成源码）已人工查看。该通过是 Android 11 手机结果，模拟器插件限制仍是 §3.4 的独立边界。

### 4.3 Android 10 MI8 作者工具与 UI 复验（Round 4）

- **作者工具**：MI8 上保留预先安装的 GGTool Clang `0.5.0`（`versionCode=5`，安装 APK SHA-256 与本机 `plugin-debug.apk` `446aca5a...247aa3` 一致）；安装本轮 `authoring-check.apk`（928,556 bytes，SHA-256 `39F14B653A00897FAF6DC811DD2BC6035A0F76F022AB38606BEC419FA2740C07`）后首次运行同样先得到 `bindService=false`，启动插件服务后复跑 `am instrument -w -r com.ggtool.authoring.check/mituran.gglua.tool.cppstudio.AuthoringCheck` 耗时 220 s，最终 `SDK CHECK PASS` / `INSTRUMENTATION_CODE: -1`。完整输出 `logs/authoring-android10.txt`。
- **MI8 关键新流程结果**：`memory_search complete unique U32 updates T0, repeat rc=21, reset PASS`；`unknown baseline complete: candidates 1024; refineChange queued rc=0`、独立模块写入后 `unknown search complete: generation 2, candidates 1; report only, not written rc=0` 并确认只读；`byte_pattern COMPILE OK 725752 bytes 8513 ms`、`byte pattern complete: candidates 1; report only, not written rc=0`、只读 PASS；`pattern_group COMPILE OK 732304 bytes 8918 ms`、`pattern group complete: candidates 1; report only, not written rc=0`、`pattern_group real beginPattern matched five typed tokens; read-only PASS`。全部 bundled examples、legacy、value_search、address、control/scheduler、search probe 也 PASS。
- **工作台 UI**：首次在 MI8 运行时旧测试代码在较早的 `checkUnknownSearchRecipe` 点击“新建模块”发生测试等待超时（前一轮构建后 RecyclerView 滚到列表底部，只测 UI 测试辅助层定位失败，不是生产表单异常）。修复测试 harness：在 `checkUnknownSearchRecipe` 与 `checkAddressRecipes` 前也显式 `scrollToPosition(0)` 并等待 idle。重新构建 UI 测试 APK 为 42,989,269 bytes，SHA-256 **`298D38666A0EEFFBAAB1C4E7FEA620F2F7D9F640E8490B452C48CCE425FDB919`**；此修改只在 `samples/cpp-authoring/ui/src/RecipeUiCheck.java`，未修改生产代码/正常 APK。重新安装后 MI8 复跑 89 s，最终 `RECIPE UI PASS` / `INSTRUMENTATION_CODE: -1`，日志 `logs/recipe-ui-android10.txt`；其中 `build PASS c953c0efb03d9c8c2f1a3297fdb739b0355fe091cb97cb13da375e095c196d6f`、`pattern_group typed draft, summary, recreate, save and compile PASS`。MI8 私有 files 拉取的截图存档为 `screens/pattern-group-android10.png`、`screens/pattern-group-preview-android10.png`，已查看确认强类型输入表单与 Stride4/span14/生成源码预览正确。
- Android 11 的 `logs/recipe-ui-android11.txt` 是修复 harness 前的已通过记录；Android 10 的 `logs/recipe-ui-android10.txt` 是最终 harness 的全量通过记录。两者都包含 `value_search_v2`、`unknown_search`、`byte_pattern`、`pattern_group`、地址/控件/取消/回滚等完整流程。

## 5. 证据文件与限制

`logs/` 中 `core-android11.txt`、`reader-android11.txt`、`host-manager-android11.txt`、`benchmark-android11.txt`、`authoring-android11.txt`、`recipe-ui-android11.txt` 是 Android 11 真机已通过记录；`core-android10.txt`、`reader-android10.txt`、`benchmark-android10.txt`、`host-manager-android10.txt`、`authoring-android10.txt`、`recipe-ui-android10.txt` 是 Android 10 MI8 已通过记录，`android10-device.txt` 是设备属性。`host-manager-host.txt`、`jvm-and-assemble-debug.txt`、`cpp-regression-host-android29.txt` 是最终主机结果。`emulator-api37-properties.txt`、`emulator-api37-app-smoke.txt`、`emulator-api37-core.txt`、`emulator-api37-reader.txt`、`emulator-api37-benchmark.txt` 是模拟器 PASS 补充；`emulator-api37-authoring-partial.txt` 只是该 AVD 插件链接失败的边界记录，不能当 PASS。开发过程中修复 harness 的尝试及 MI8 首次 UI 超时测试记录不留作通过证据。最终正常 debug APK 由最后 390 项 JVM 的构建产生。

**最终结论**：设计 §14 的主机/真机验收矩阵和 §17 完成定义中纳入基础搜索及 M5 的要求，已在主机、M2012K10C / Android11、MI8 / Android10 两台真机取得通过证据；两台设备的跨版本 reader/core/benchmark 对比数据也已补齐。原“仅 SDK”的 typed Pattern 值组已有可视表单、7 项 JVM 测试、NDK strict golden、两台真机作者编译/运行和 UI 全流程通过。P0、M1–M5 的交付与独立读写证据如上。M6 指针扫描/地址掩码/XOR 等仍按设计 §3.2/§15 明确列为独立后续课题，不属于本轮基础完成范围；模拟器插件 native-bridge 限制仍是补充环境的边界，不影响两台真机已通过结果。至此没有未补的 Android10/Android11 验收阻塞。

验收后已卸载两台设备上的测试包 `com.ggtool.authoring.check`；M2012K10C 上本轮临时安装的 `com.ggtool.clang.plugin` 已移除，MI8 上预先存在的同版本插件保留、未卸载。探针/driver/benchmark 的 `/data/local/tmp` 临时文件已清理，原设备上的 `mituran.gglua.tool` 未替换；模拟器测试包也已卸载并关闭 AVD。可重复脚本在 `tests/host_search/`、`samples/cpp-authoring/device/`、`samples/cpp-authoring/ui/`；生成的 APK/日志在构建目录，不随源码提交。

## 6. Round 5：易用性便捷层 `gg::memory`（MI8 真机补验）

反馈“封装程度不够、没有 GG 脚本方便”后新增的增量接口，不改变底层 `gs::Session` 和原安全规则，`kSearchApiVersion` 仍为 1。实现全部在 `app/src/main/assets/cpp_sdk/ggsearch.h`（SHA-256 `EBB06C911A732634C8976D378CD4D389A9EE9C8D5C389881E3417A641C81C44D`），并更新 `api_manifest.json` 与 `gg::memory::` 补全别名。

- `gg::memory::Options { alignment, stride, limits }`；`findUnique<T>(library,value[,options])` 只在库可写映射中搜索十种受支持数值类型，完整唯一才返回类型化 `Found<T>`，否则明确返回 `PartialSession`/`NoCandidate`/`Multiple`。本身不写入。
- `Found<T>::address()/value()`；`read<U>([byteOffset])` 与 `patch<U>(byteOffset,expected,next)` 用非负字节偏移，目标必须完整落在命中的同一可写 region，地址溢出/跨区在访问前返回 `InvalidOffset`。`patch(expected,next)` 改命中字段自身，仍调用 `Address::patch` 复核旧值并读回。
- `replaceUnique<T>` 一行完成唯一搜索、整数类型约束（编译期拒绝 float/double 自动写）、旧值复核和读回；`findGroup<T>` 接 `eq/ne/lt/le/gt/ge/inRange/outOfRange/bitEq/bitNotEq/token<T>` 构造的 typed tokens，按 byteOffset 自动排序、首 token 类型为 T，只接受完整唯一的组窗口并返回首地址 Found。
- 工作台默认整数 Eq 写入配方改为生成 `Options` + `replaceUnique`：`memory_search.cpp` 从58行/约3.3KiB缩到 **32行，1262 bytes，SHA-256 `60A726D6E849B188DB7AEEF8F16C662B849B5A42836B480A9DFB6ABE7F31F576`**；读取/浮点/范围/位比较报告仍保留底层完整接口。生成代码仍只读可写映射、完整唯一和写入复核读回，任何一项都不依赖用户手写样板。

**验证**：

- 主机 `samples/cpp-authoring/tests/search.cpp` 新增 `testEasyMemoryFacade`，输出 `easy memory facade: PASS` 后整体 `SEARCH CORE TESTS PASS`。覆盖全部10种 T 的映射与类型化值、只读映射排除、NoCandidate/Multiple/PartialSession、偏移读/写、越界/溢出拒绝、旧值变化拒绝且不写、`replaceUnique` 成功、group 自动排序/主类型检查/token helpers。全量 `samples/cpp-authoring/check.ps1` host + Android29 strict exit0，日志 `logs/cpp-regression-host-android29.txt` 含 `easy memory facade: PASS` 与 compact `memory_search.cpp` NDK strict PASS。
- JVM 最终 **390 tests / 53 classes，0 failures/errors/skipped**；`CppMemorySearchRecipeTest` 已预改断言到 compact 模板，其余生成器/兼容/共享回归不变。日志 `logs/jvm-and-assemble-debug.txt`。
- MI8 / Android10（用户仍保持该机在线，M2012K10C 此时未在线）重装最终 `authoring-check.apk`（932,652 bytes，SHA-256 `8BA593FC07959D0C3A88B5A139FF4B6FC443C797C6FDAF9DEFA4017D7F51CA78`）后运行完整 instrumentation 248s，最终 `SDK CHECK PASS`：compact `memory_search` 仍输出 `memory_search complete unique U32 updates T0, repeat rc=21, reset PASS`；新增 `quick_facade COMPILE OK 758496 bytes 11118 ms` 的真实模块调用公共 `findUnique` 检查快照、`findGroup` 用三个 typed token 联合匹配，然后 `Found::read<uint32_t>(8)` 读79、`Found::patch<uint32_t>(8,79,777)` 写回；输出 `quick group updated 79 -> 777 rc=0`、`quick_facade findGroup + read/patch(8) updated only T2, repeat rc=21, read-back PASS`。日志 `logs/facade-authoring-android10.txt`（亦更新 `logs/authoring-android10.txt`）。
- 工作台最终 UI 测试 APK 42989269 bytes / SHA-256 `67DB47E733668C2654707C68E74C65714FB67FD9A40619C54548F3DB8BFE2A7A`，MI8 完整自动化 89s 最终 `RECIPE UI PASS`；新 compact 写入配方预览、保存、生成器逐字一致和插件编译均通过，其他值/未知/字节/值组流程通过。日志 `logs/facade-recipe-ui-android10.txt`（亦更新 `logs/recipe-ui-android10.txt`）。
- Round5 功能验收后正常 APK 为 42,957,905 bytes，SHA-256 `BDACCC676D3800F5775D7B6BACEAA352D267740696AF95A53DD30F4BB19B9E38`。教程同步后又强制重跑 **390 tests / 53 classes**（含 `CppTutorialManualTest` 3 项）并重建最终正常 APK：**42,925,829 bytes，SHA-256 `7CB427561455472B29DFDF16C4B0669F6CF6A27C87114A9971DDB596FDA578E9`**；已验证包内 `assets/GGtutorial/cpp/manual.md` 与更新后的内置手册逐字一致。本轮只在 MI8/Android10 重跑了新增便捷层；Android11 的底层/M5验收证据属于 Round4，未把本轮新便捷层写成已在 Android11 复跑。MI8 测试包与临时审批文件已清理，原应用和预存插件保留；功能实现已提交为 `f4adfb9`，教程同步单独提交。

## 7. Round 6：合并层级、删除旧入口

这一轮主动放弃旧项目源码的兼容性，目标是减少用户需要认识的概念和维护的第二套实现，而不是把全部代码塞进一个头。最终公共 SDK 只有三个 header-only C++17 文件：

| 头文件 | 当前职责 |
| --- | --- |
| `ggtool.h` | 唯一脚本入口：`Result/Error/Code`、`Context`、`Input`、`Library`、`Address<T>`、`Change<T>`，并定义共享的 `gg::Alignment`、`gg::Limits`、`gg::SearchOptions` |
| `ggsearch.h` | 同步搜索 `gg::search::Session`、值组、字节、未知值/变化条件，以及 `gg::memory::findUnique / replaceUnique / findGroup / Found` 便捷层 |
| `gghost.h` | `gg::host` 异步宿主客户端；保留纯 C ABI 边界和运行期 `libggtool_runtime.so` 依赖 |

具体收敛：

- `ggui.h` 的 `Input` 合入 `ggtool.h`，公开名为 `gg::Input`；`ggtool.h` 不再包含其他 SDK 头。
- `ggmemory.h` 不再作为公共头存在。模块所需映射解析、导出解析、带边界/权限检查的读写在 `ggtool.h` 内部的 `ProcessBackend` 中；公共访问统一走 `gg::Library` / `gg::Address<T>` 和 `gg::Result/Error`，不再暴露 `bool + lastError()` 的原始入口。
- 删除 `ggtool.h` 的 `U32Neighbor`、`U32SearchResult`、`findUniqueU32`、`findUniqueU32AtOffsets`、后端 `scanU32`，以及 `ggmemory.h::scanValue32`、旧 `CppValueSearchRecipe` 生成器、旧 `value_search` golden 和手工模板代码。只保留类型化的 `value_search_v2`、`gg::memory` 和底层 `gg::search`。
- `gg::SearchOptions { alignment, stride, limits }` 是 `gg::memory` 与 `gg::search::SearchSpec` 共用的唯一配置基类型（`SearchSpec : SearchOptions` 再加类型/条件）；`Alignment`/`Limits` 也只在 `ggtool.h` 定义。删除了重复的 `gg::memory::Options`。
- 公开别名统一为 `namespace gg = ggtool::script;`：引擎是 `gg::search`，异步是 `gg::host`，便捷层是 `gg::memory`。API manifest、补全和生成源码使用同一组名字，不再要求第二个 `gs`/`gh` 别名。
- `tools/sync_cpp_tutorial.py` 同时核对新增 `ui_memory_demo.cpp`、`quick_memory.cpp`、`quick_group_memory.cpp` 与正文代码块逐字一致；`check.ps1` 的 Android29 strict 清单加入 `quick_*.cpp`，旧 `value_search*.cpp` 不再参与生成或编译。

**验证结果**：

- `samples/cpp-authoring/check.ps1` 全量主机 + Android29 strict **exit 0**（88 条 PASS 输出），日志 [`logs/round6-cpp-host-android29.txt`](logs/round6-cpp-host-android29.txt)。包含 `easy memory facade: PASS` / `SEARCH CORE TESTS PASS`，并使用新 API 严格编译 `ui_memory_demo.cpp`、`quick_memory.cpp`、`quick_group_memory.cpp`、`base_offset_write.cpp`、`search_refine_write.cpp`、`ui_control.cpp`、`native/unique.cpp` 等。
- `tests/host_search/run.ps1` 用重构后的 `ggsearch.h` 编译真实 `host_search.cpp` 并运行宿主管理器：全部测试 `OK 0 failure(s)`，日志 [`logs/round6-host-manager.txt`](logs/round6-host-manager.txt)。
- 强制重跑 `:app:testDebugUnitTest :app:assembleDebug --rerun-tasks` **BUILD SUCCESSFUL**：**382 tests / 52 classes，0 failures / 0 errors / 0 skipped**，其中 `CppTutorialManualTest` 3 项通过；减少的 8 项是随 `CppValueSearchRecipeTest` 一起删除的旧 `value_search` 生成器测试，其余生成器断言/golden 全部同步到 `gg::search`、`gg::host` 与 `gg::SearchOptions`。首次重构构建输出见 [`logs/round6-jvm-and-assemble-debug.txt`](logs/round6-jvm-and-assemble-debug.txt)；教程复查修正后再次强制重跑同样两条任务，结果仍为 382 / 52 全通过，见 [`logs/round6-tutorial-resync.txt`](logs/round6-tutorial-resync.txt)。
- 三个公共头最终摘要：`ggtool.h` 36,181 bytes / `1C77E0AB969CD6F6F1933077426E83AD2B8157EEAEB69C81445573473FE99EAF`；`ggsearch.h` 94,763 bytes / `0DEDF88698AB436B4FA06656FA85FEA5EB89AC3E61C2C83E647C92A5F720FD2E`；`gghost.h` 26,149 bytes / `2B0E18513846105AA2F9428C73B15B6165AB9C07FE635934B74ED0B3A6707FC1`。`cpp_sdk` 下 `ggui.h`、`ggmemory.h` 已不存在。
- 教程复查修正后的最终正常 debug APK **42,909,307 bytes，SHA-256 `5612E26E52EA4C95D1F85D5EE821F68D23CEEBF9D0E3956C3FFC3485EC542EC2`**。APK 内只有 `assets/cpp_sdk/ggtool.h`、`ggsearch.h`、`gghost.h` 三个头与 API manifest；已确认不含旧 `ggui.h`、`ggmemory.h`，内嵌 `assets/GGtutorial/cpp/manual.md` 与修正后的 39,825 字符内置手册逐字一致。首次提交 `a3a1135` 的 APK 为 42,909,307 bytes / `5C6F46D30AC2B10E356589D97F54CE42C39FBA646A2AFCEBE43DE4E63D56BD9D`；其教程仍含旧口径，该包不再作为最终交付。
- `samples/cpp-authoring/device/build.ps1` 用新 SDK 编译更新后的设备测试源码与原生 `ExampleChecks` 成功，生成 948,829 bytes 的 `authoring-check.apk`（SHA-256 `B754722A9725FF5CEAE349F3465C8102FAD26385C752FD091DBE90AD22669A9D`），日志 [`logs/round6-device-build.txt`](logs/round6-device-build.txt)。只验证了构建，没有安装或声称新测试包已在真机运行。
- `python tools/sync_cpp_tutorial.py --check`、教程示例 SHA-256 清单、全部 Markdown 本地链接及 `git diff --check` 通过。
- 本轮没有重新编译或安装设备 instrumentation APK，也没有重跑 MI8 真机；上面是主机、JVM、Android29 NDK 严格编译和 APK 静态内容验证。Round 5 的 MI8 真机结果对应改名前 API，不把它写成 Round 6 的新真机日志。

**教程复查修正（2026-12-24）**：提交 `a3a1135` 后逐段复查发现，教程虽然已改到 `gg::Input` / `gg::Library` / `gg::memory`，仍残留三处旧版兼容说法和若干旧底层名称：第 78 行称 `findUniqueU32*` 仍保留、第 118 行仍列 `gg::findUniqueU32`、第 172 行称旧 `value_search` 仍可打开保存；另有 `gs` 别名和 `lastError/readU32/writeU32` 排错说明。现已统一为当前三个头的公共写法，明确旧 `findUniqueU32*`、`scanValue32` 和 `value_search` 均已删除；`docs/cpp-project-studio.md` 中两处旧值搜索口径一并修正。只改文档及由 `tools/sync_cpp_tutorial.py` 生成的 App 内置手册，公共头文件哈希未变。
