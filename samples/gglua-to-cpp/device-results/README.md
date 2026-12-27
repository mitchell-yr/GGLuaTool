# GGLua → C++ 真机验收（MI 8，2026-12-26）

结果：**`GGLUA DEVICE CHECK PASS`**。

- 设备：Xiaomi MI 8（`e848a359`），Android 10 / API 29，`arm64-v8a`，
  `Xiaomi/dipper/dipper:10/QKQ1.190828.002/V12.5.2.0.QEACNXM:user/release-keys`。
- 编译器：GGTool Clang `0.5.0`（`com.ggtool.clang.plugin`，`state=2`，同调试签名）。
- 测试包：`com.ggtool.gglua.check`，由 [设备测试壳](../device/GgLuaCheck.java) 和
  [靶场](../device/GgLuaFixture.cpp) 单独编译；测试进程只操作自己的内存，不附加、
  不修改第三方进程，也不读写用户的 GGtool 项目。
- 最终测试 APK（1,123,167 bytes，SHA-256
  `10097917235ea30e3bf46fcd5b8aae062df4970f4aa865ae42b7f7f698266f14`）不入库。
  可通过 `samples/gglua-to-cpp/device/build.ps1` 重建。

## 1. 实际链路

以下步骤全部在 MI 8 的测试 APK 进程内发生：

1. 读取测试 APK 自带的原始四函数 Lua 文件。
2. 调用生产 `GgLuaCppConverter.findFunctions` 和 `GgLuaCppConverter.convert`，
   得到 a、b、c、d 四个完整 `gg::Result run(gg::Context&)` / `GG_MODULE(run)` 模块。
   另有从同一转换器生成的 `d_first_edit` 前缀变体，只用于观察 d 的中间写入；
   原始函数 d 未改，仍完整执行并恢复。
3. 在生产 `CppProject` 中保存为单源码模块，复制 `ggtool.h`、`ggsearch.h`、
   `gglua_runtime.h` 三个头；重新打开验证元数据、源码和三份头文件。
4. `CppBuildInputs.pack` → `CppBuilder.compile` → 已安装的 GGTool Clang 0.5.0；
   对生成 `.so` 运行 `CppElfVerifier.check` 并记录字节数、耗时、SHA-256。
5. 由生产 `ModuleRuntime.invoke` 加载生成 `.so`，在真实 Android 进程的
   `/proc/self/mem` 与 `/proc/self/maps` 上执行搜索、读取、写入、读回。
6. 靶场由测试 APK 自己加载；在每次执行前后由原生快照直接读取靶场字节，不采信
   模块自报结果。所有模块返回的 `rc=0` 才视为入口成功。

这验证了转换器核心、生成源码、生产工程格式、真实插件编译和真机运行时；
**没有点验编辑器里的“转换为 C++ 模块”弹窗/Sheet 的 UI 自动化**。

## 2. 真机结果

| 函数 | 模块输出 / 实际观测 |
| --- | --- |
| `a` | `修改成功 rc=0`。`165;30` 首搜得到 5 条成员地址；`searchNumber("30", FLOAT)` 在现有结果上 refine 到 3 条；`editAll` 只把 `A1[1,2]` 和 `A2[1]` 从 `30.0f` 改成 `0.1f`（`0x3dcccccd`）。`A1[0]=A2[0]=165.0f`、近似但不匹配的 `AX` 及其他全部靶场均未变。 |
| `b` | `修改成功 rc=0`。三轮 `clearResults`/新联合搜索后，B1 的 F32 `3.0` 变 `3000.0`；B2 的 DWORD `12` 变 `3000`；B3 的 DWORD `180` 变 `999999`。相邻整数/浮点字段和 BX1–BX3 三个不完整诱饵均未变。 |
| `c` | `此改修改几率较高 rc=0`。`-9999` 搜索总候选 24 条，前 20 条（按地址升序，来自靶场第 0–19 行）被 `getResults(20)` 加载；`#jg=20` 的循环把各地址 `+8` 的 DWORD 写成 `99999999`（`0x05f5e0ff`），源字段/两守卫/第 20–21 行靶场均未变。另外 2 条候选排在靶场之后、不属于已加载前缀，未参与写入；没有对那两条外部地址做独立断言。 |
| `d_first_edit`（验证用前缀） | `修改成功 rc=0`。仅为可观测性：证明 `setRanges(REGION_JAVA_HEAP)`、九值 FLOAT 联合搜索、refine 到两个 `1.0` 后 `editAll("1000")` 确实把匿名靶场 D 的 `[3]`、`[5]` 写成 `1000.0f`；其他七项和文件映射 `DF` 未变。 |
| `d`（原始完整函数） | `修改成功 rc=0`。用 `searchNumber("1000")` 在已编辑的现有结果上继续筛选，再 `editAll("1")`；最终匿名 D 恢复为 `360,0,0,1,-1,1,2,2,0`，内容相同但文件映射的 `DF` 诱饵始终未被选中或修改。 |

`c` 的 2 条额外候选说明：对进程内全范围搜索，真实进程除靶场外仍可能自带同值数据；
本测试的约定是 `getResults(20)` 只允许命中排序后的前 20 条。preflight 逐条核对了
这 20 条地址、类型和值；最终写入断言覆盖靶场前 20 行和相邻守卫。

`d` 的 `REGION_JAVA_HEAP` 在此版本中按文档所述近似映射为可写的 anonymous/ashmem。
靶场 D 是测试自建的 `mmap` 匿名区，**不是 ART 管理的 Java 对象**；`DF` 是同一
DSO `.data` 的文件映射副本，用来验证过滤确实排除了文件映射。该结果证明近似范围
在本靶场上选中匿名区且排除文件映射，不能外推为真实游戏 Java 堆对象的写入兼容性。

## 3. 真机暴露并已修复的问题

第一版只在合成后端通过。MI 8 上逐层失败并修复如下；修复保留在公共头/转换器中，
不只是改测试数据绕过。

1. **范围过大，`ByteLimit`**：原默认范围选择全部可读映射。实际进程只读的
   `[anon:cfi shadow]` 就有约 2.0 GiB，再加 ART 空间，总可读约 3.6 GiB，第一次
   搜索在 2 GiB 预算处返回 Partial。现在转换运行时把未 `setRanges` 的默认范围
   定义为 GG 的默认堆范围思路（C/C++ heap 到 Anonymous，含 Java heap），只取其中
   可写的 anonymous/ashmem 区域；显式指定 code/other 时不做全局只写过滤。
2. **运行中线程栈读取 EIO**：动态 GC/ART worker 线程栈、`[anon:thread signal stack]`、
   `[anon:dalvik-indirect ref table]` 及带 guard page 的无名线程栈，在扫描期间可能
   被替换/退出，`/proc/self/mem` 返回 `EIO`，GGS 核心据实报 Partial。运行时现在跳过
   这些线程内部区（名字含 `thread`、`indirect ref table`，或无名且前后都是不可读
   guard page 的小映射）；普通匿名堆/靶场不跳。`gglua_runtime.h` 也在 Partial
   错误中报告 stop 原因、候选数、扫描区域、字节数、读错数和耗时，便于后续定位。
3. **进程内搜索了自己的解析/结果数据**：第一次范围修复后 `a.group` 出现大量
   `libc_malloc` 内的假命中，地址按 72 字节排列。根因是 `Hit` 含原始 `value` 且
   `std::vector<Hit>` 自己就在被扫描的堆里；`GroupPattern.tokens` 也含明文查询值，
   64 KiB 扫描缓冲又会复制已读内存。修复：
   - group 在进入搜索前把解析 tokens 的整个地址区间从 `SearchSpace` 排除；
   - 扫描缓冲在 Android 上改为**选好范围后**新 `mmap` 的临时区，不在本次范围内；
   - `Session::start`（所有单值/未知值初扫路径）与 `startGroup`
     扫描期间把真实值编码进 `Hit::serial`，命中值先用不匹配占位符；扫描结束、排序后
     再恢复 `.value` 与序号；
   - `Session` 析构 / `clear` 清零结果缓冲；运行时在下次全扫描前、`clearResults`、
     `refine` 换入新候选后、`getResults` 换 loaded 前清零候选/已加载的 `Hit` 存储；
     `page` 临时结果的 `hits` 也在拷贝后清零。
   `ggsearch.h` 本轮加固了 `Session::start` 与 `startGroup` 的命中值缓冲；共享扫描缓冲
   已替换到 Android 新映射，但字节/模式窗口扫描（`scanWindows`）未纳入本次真机验收，
   不宣称它已完成同等加固。
4. **API 29 小问题**：手动组装的设备测试壳不能用 API 33 的
   `InputStream.readAllBytes`；转换器里的 `Set.of/List.of` 依赖 desugaring，测试壳
   没有带该库。已将前者改为循环读取，并将转换器的这两个集合调用改成
   `HashSet(Arrays.asList(...))` / `Collections.emptyList()`；行为不变，生成源码逐字
   一致，真机生成成功。
5. **仅在外部存储保存产物导致 dlopen 被 linker namespace 拒绝**：证据副本仍在应用
   外部目录，实际加载使用应用私有 cache 中的同一产物路径；两者 SHA-256 校验相同。

## 4. 证据文件

- [`summary.txt`](summary.txt)：测试壳写出的完整最终日志；末行
  `GGLUA DEVICE CHECK PASS`。
- [`mi8-am-instrument.txt`](mi8-am-instrument.txt)：`adb shell am instrument -w -r`
  原始输出，`INSTRUMENTATION_CODE: -1`，包含上述最终结果。整个测试（preflight 的
  多次全内存搜索 + 5 次真实插件编译 + 5 次执行）历时约 341 秒。
- [`a.cpp`](a.cpp) / [`a.so`](a.so)、[`b.cpp`](b.cpp) / [`b.so`](b.so)、
  [`c.cpp`](c.cpp) / [`c.so`](c.so)、[`d.cpp`](d.cpp) / [`d.so`](d.so)：四个原始
  函数在设备上真实生成并编译的源码/产物；[`d_first_edit.cpp`](d_first_edit.cpp) /
  [`d_first_edit.so`](d_first_edit.so) 是验证用前缀变体。
- [`proc-self-maps.txt`](proc-self-maps.txt)：测试进程 2044 行的 `/proc/self/maps`
  快照，用于复核范围选择（CFI shadow、ART 线程区等）。
- [`CHECKSUMS.sha256`](CHECKSUMS.sha256)：证据文件摘要与最终测试 APK 记录。

设备端最终生成源码和 `.so` 摘要：

| 函数 | 源码 SHA-256 | .so bytes | 编译 ms | .so SHA-256 |
| --- | --- | ---: | ---: | --- |
| a | `95259ade…d4376a95` | 802448 | 14065 | `79aec61a…5b2f5db3` |
| b | `ec5ec941…283df268` | 805616 | 14621 | `c5fc1583…e236e324` |
| c | `274549f8…242b300e` | 809760 | 14401 | `7d262ccf…4d391c35` |
| d | `038c7005…0be571b5` | 805648 | 14249 | `9945c329…cf047ca0` |
| d_first_edit | `12964de5…821982d0` | 804520 | 14366 | `0e78ddb0…0089a1c4` |

完整摘要见 `summary.txt` 与 `CHECKSUMS.sha256`。

## 5. 复现

```powershell
$env:ANDROID_HOME = 'C:\Users\21851\AppData\Local\Android\Sdk'
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
$ndk = Join-Path $env:ANDROID_HOME 'ndk\27.3.13390308'

# 需先构建过 :app:assembleDebug 以生成 AIDL Java；脚本只编译/签名测试 APK，不安装。
.\samples\gglua-to-cpp\device\build.ps1 -Ndk $ndk

$adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
& $adb -s e848a359 install -r -t .\build\gglua-device\gglua-check.apk
# MIUI 若弹出 USB 安装确认，需要在设备上点“继续安装”。

# 先启动一次编译器插件（MIUI 会拦截后台自动绑定；该 APK 与插件必须同签名）。
& $adb -s e848a359 shell am start -n com.ggtool.clang.plugin/.ToolchainActivity
& $adb -s e848a359 shell am instrument -w -r `
    com.ggtool.gglua.check/mituran.gglua.tool.cppstudio.GgLuaCheck

# 拉取测试壳写到应用外部目录的证据。
& $adb -s e848a359 pull `
    /sdcard/Android/data/com.ggtool.gglua.check/files/gglua-device `
    .\build\gglua-device\evidence
```

主机/NDK 回归与 JVM 回归仍需另跑；见仓库
[gglua-to-cpp.md](../../../docs/gglua-to-cpp.md) 与本次最终日志。

本轮代码修改后的本地回归（2026-12-26）：

- `samples/cpp-authoring/check.ps1 -Ndk ...`：exit 0；日志包含
  `SEARCH CORE TESTS PASS`、`GGLUA RUNTIME TESTS PASS`、
  `android29 strict: PASS gglua_runtime.cpp`。
- `GGTOOL_TEST_CPP=1 .\gradlew.bat :app:testDebugUnitTest`：`BUILD SUCCESSFUL`；
  JUnit XML 合计 **55 suites / 397 tests，0 failures / 0 errors / 0 skipped**，包含
  `LuaCppExecutionTest` 的生成内存模块 g++ 语法检查。
- `.\gradlew.bat :app:assembleDebug`：`BUILD SUCCESSFUL`。

## 6. 范围限制

这是**真机自进程靶场**，证明转换出的 C++ 模块能在 MI 8 的真实 Android 10 上由
实际 GGTool Clang 编译并在真实 `/proc/self/mem` reader/writer 上完成 a–d；
不等同于对任意游戏进程、反作弊/SELinux、跨进程附加、GG 原版加密/模糊/指针/XOR/
AUTO 搜索、未接入 API 的兼容性。未在真机上自动化 Lua 编辑器弹窗/项目列表 UI。
未测试多线程同时操作同一进程搜索、长时间运行或所有 GG range 组合。
