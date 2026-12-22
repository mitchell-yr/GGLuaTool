# VMP 靶场：`vmp.*` 真机验证样例

这个目录是一个最小化的端到端验证：一个不依赖第三方库的 Android App 持有可写的原生目标值，一份简单 Lua 脚本用 ggtool 导出的本地 VM 产物在官方 GameGuardian 中运行，真实改写 App 的一个 DWORD，并核对其它值没有变化。

## 靶场与预期

App 包名 `com.ggtool.vmpfixture`，界面名 **VMP 靶场**。JNI 库把两组 DWORD 放在 native `.data`：

| | 值 | 说明 |
|---|---|---|
| `target[0..5]` | `1121, 555, 79, 888, 2468, 1357` | 精确匹配的真实目标 |
| `shadow[0..5]` | `1100, 600, 100, 900, 2500, 1400` | 每个位置都在同一个 8 位粗桶里，但不是精确模式 |

脚本搜索 `1121;555;0x4f;888;2468;1357`，只应得到 1 个**可写**命中；两轮诱饵之后把该命中的第一个 DWORD 从 1121 改为 `12648430`（`0x00C0FFEE`）。最终：

| 字段 | 初始 | 运行后 |
|---|---|---|
| T0 | 1121 / `0x00000461` | **12648430 / `0x00C0FFEE`** |
| T1..T5 | 555, 79, 888, 2468, 1357 | 全部不变 |
| S0..S5 | 1100, 600, 100, 900, 2500, 1400 | 全部不变 |

界面每 250 ms 通过 JNI 读原生数组并显示；它只是观察内存，不做任何写入判分。为便于外部核对，App 还提供两个显式广播：

```powershell
adb shell am broadcast -a com.ggtool.vmpfixture.DUMP   -n com.ggtool.vmpfixture/.FixtureReceiver
adb shell am broadcast -a com.ggtool.vmpfixture.RESET  -n com.ggtool.vmpfixture/.FixtureReceiver
adb logcat -d -s VmpFixture:I *:S
```

## 文件

| 文件 | 用途 |
|---|---|
| [app/src/main/java/.../MainActivity.java](app/src/main/java/com/ggtool/vmpfixture/MainActivity.java) | 单 Activity 深色界面，轮询显示 12 个原生值 |
| [app/src/main/jni/vmpfixture.c](app/src/main/jni/vmpfixture.c) | `.data` 数组、读写/复位 JNI、目标与对照地址 |
| [script/vmp_real_check.lua](script/vmp_real_check.lua) | 可读脚本：范围保存/恢复、`searchGroup`、两轮 `decoyTransactions`、`editAll`、回读断言 |
| [out/vmp-fixture.apk](out/vmp-fixture.apk) | 已签名安装包，16,863 bytes，SHA-256 `7BB8DBB0917BD3C9C25E34035DB690F280DB7F70261A8A76DF3CEAE86C3C6CD1` |
| [out/vmp_real_check.luac](out/vmp_real_check.luac) | 用 ggtool 实际 `LocalLuaVm.compile` 导出的受保护脚本，17,480 bytes，SHA-256 `404ED012D38E216543612093FBF3B60A3F994A449CE5CE5064F0E8853FC463BE` |
| [tools/CompileProtectedScript.java](tools/CompileProtectedScript.java) | 调用项目真实 VM 导出器的小工具，不复制 SDK 或解释器 |
| [tools/BuildSample.ps1](tools/BuildSample.ps1) | 复现 APK 与受保护脚本的构建脚本（需要 Android SDK 35、NDK 和一个 JDK；先编译 ggtool） |

`out` 还保存最终真机运行证据：

- [01-app-initial.png](out/01-app-initial.png)：脚本运行前界面，T0=1121，所有对照值初始。
- [02-gg-pass.png](out/02-gg-pass.png)：官方 GG 浮窗中的 `RESULT=PASS`、`hits=1`、`decoys=2`、`written=1`、`readBackMatches=true`。
- [03-app-after.png](out/03-app-after.png)、[04-app-after-status.png](out/04-app-after-status.png)：脚本结束后 App 的实时状态，T0=12648430，其余 target 与 shadow 全部未变。
- [05-gg-most-script-calls.log.txt](out/05-gg-most-script-calls.log.txt)：开启 GG 自身 **Log most script calls** 后，GG 写出的原始调用日志，不是 mock 或脚本伪造。
- [06-real-device-script-and-app-log.txt](out/06-real-device-script-and-app-log.txt)：脚本打印的 PASS 摘要与 App 独立 `DUMP` 日志。

## 在真机上运行

验证环境：Xiaomi MI 8 `dipper`，Android 10 / SDK 29，arm64-v8a，已 root；官方 GameGuardian 101.1（BUILD 16142）。官方 GG 的包名是 `catch_.me_.if_.you_.can_`。其它版本/设备需重新确认 GG 的分组结果和范围行为。

1. 安装并启动 App。MIUI 可能拦截普通 `adb install`，本机用 root `pm install`：

   ```powershell
   adb push out/vmp-fixture.apk /data/local/tmp/vmp-fixture.apk
   adb shell "su -c 'pm install -r /data/local/tmp/vmp-fixture.apk'"
   adb shell am start -W -n com.ggtool.vmpfixture/.MainActivity
   ```

2. 把受保护脚本推到 GG 默认会填入的路径（文件内容是 VM `.luac` 镜像；`com.ggtool.vmpfixture.lua` 只是 GG 对这个目标包名使用的文件名）：

   ```powershell
   adb push out/vmp_real_check.luac /storage/emulated/0/Download/com.ggtool.vmpfixture.lua
   ```

3. 在 GG 浮窗选择目标进程 **`[PID] VMP 靶场 [x64]`**，打开 **更多/菜单 → 执行脚本**，路径指向上面的文件并点 **执行**。脚本会自己保存 `gg.getRanges()`，临时设 `0x7FFFFFFF`（包含 App 原生数据及 `allocatePage` 临时页），结束时清结果并恢复。**需要脚本使用 ggtool 的本地 VM，并显式调用 `vmp.*`；普通 `gg` 脚本没有这层处理。**

4. 等约 20 秒，预期看到：

   ```text
   VMP 真机验证 PASS
   hits=1
   hitAddress=509854141184
   decoys=2
   written=1
   readBackMatches=true
   rangesAfter=262207
   RESULT=PASS
   ```

   此轮命中地址十进制 509854141184 等于 `0x76B5ACCB00`，与结束时 App 显示的 `target @ 0x76B5ACCB00` 一致。脚本不打印替换值或完整真实模式；请在 App 上或通过 `DUMP` 广播核对终值。要再试一次先广播 `RESET`（或强停后重开 App；脚本也支持直接对另一初始值重跑，但 T0 已变后搜索应当 0 命中）。

5. 可选：在 GG 的“执行脚本”对话框点“更多”，勾选 **Log most script calls**，执行并关闭 PASS 弹窗后，GG 会把调试日志写到 `/storage/emulated/0/Notes/<脚本名>_...log.txt`。本轮还生成了 `.lasm` 等调试文件；它们是分析面，验证后已从设备删除，不要把它们当作发布产物。

## 最终真机证据

最终一次 PASS 运行（[06 日志](out/06-real-device-script-and-app-log.txt)）：

```text
15:23:32.968 rangesBefore=262207
15:23:32.977 rangesActive=2147483647
15:23:43.478 hits=1
15:23:43.478 hitAddress=509854141184
15:23:53.402 decoys=2
15:23:53.463 written=1
15:23:53.473 readBackMatches=true
15:23:53.504 rangesAfter=262207
15:23:53.505 RESULT=PASS
15:24:16.990 VmpFixture: DUMP target=12648430,555,79,888,2468,1357 shadow=1100,600,100,900,2500,1400
```

GG 自己的调用日志（[05 原文](out/05-gg-most-script-calls.log.txt)）中真正的调用序列可概括为：

```text
gg.getRanges() -> 262207
gg.setRanges(... all positive regions ...)   # 在脚本里保存后临时设置
gg.clearResults()
gg.searchNumber("1024~1279;512~767;0~255;768~1023;2304~2559;1280~1535", gg.TYPE_DWORD)
--[[ found: 18834 ]]                         # GG 把组匹配展开为逐值记录
gg.getResults(100000.0)
--[[ count: 18834 ]]
gg.getValues({ 42 entries })                 # 7 个首值候选 × 6 个 DWORD
gg.getRangesList()                           # 丢弃 r--p / r-xp 初始值副本
gg.allocatePage(gg.PROT_READ | gg.PROT_WRITE, 0)
gg.setValues({ 3 × TYPE_DWORD })              # 诱饵 1 写入 arena
gg.searchNumber("1923602533;1319989727;1384353797", gg.TYPE_DWORD) -> found 3
gg.getResults(1024) -> count 3
gg.editAll("3041023205", gg.TYPE_DWORD)       # 只改 arena
gg.setValues({ 3 × TYPE_DWORD })              # 诱饵 2
gg.searchNumber("4133969787;2380190013;3777051293", gg.TYPE_DWORD) -> found 3
gg.editAll("681382372", gg.TYPE_DWORD)        # 只改 arena
gg.setValues({ 16 × TYPE_BYTE in arena })     # 4 个完整候选值，每个拆成 4 字节
gg.copyMemory(0x77a169e018, 0x76b5accb00, 4)  # 从 arena 的实际槽搬到真实目标
gg.getValues({ target }) -> read back matches
gg.clearResults()
gg.setRanges(saved) -> 262207
```

关键事实是两轮 `found: 3`、两次假 `editAll`、真实目标只出现在唯一一条 `copyMemory` 中；精确的随机值见[原始日志](out/05-gg-most-script-calls.log.txt)。正式写入的 16 个字节在 `0x77a169e018..0x77a169e027`，源槽 `0x77a169e018` 四个字节为 `238,255,192,0`（小端即 `0x00C0FFEE`）。最终原始日志全文不含 `12648430`、`00C0FFEE`、`1121;555` 或完整真实模式；`gg.alert` 只报告 `readBackMatches=true` 等泛化状态。

真机首轮并没有直接通过；实际暴露并修正了四类桌面 LuaJ mock 看不到的差异：

1. GG 的 `tostring` 给整数加 `.0`；桌面 LuaJ 的 `%.0f` 也给 `.0`。`vmp_number` 改为纯整数逐位格式化，覆盖到无符号 DWORD 上界 `4294967295`。
2. GG 分组搜索的 `getResults` 是**逐值记录**，不是组头。精确查 6 个值返回 18 条；粗查 18834 条超过旧默认 5000。现按首 token 数值筛选候选、默认/样例上限 100000，并保留原上限触顶失败关闭。
3. 同一份 ELF 初始值在本机出现 3 个精确起点：`r--p`、`r-xp` 和真正的 `rw-p`。GG 的 `copyMemory` 写只读页的私有副本也会返回 `true`，所以 `searchGroup` 用 `gg.getRangesList()` 过滤为可写命中；否则会误报 3 个目标并尝试写只读副本。
4. GG 的 `vmp_rng / 2147483647` 被截成 0（`math.type(vmp_rng) == "integer"`），导致第一版诱饵全是 `1;1;1`、安全判断跳过全部 `editAll`（`decoys=0`）。私有 PRNG 改为整数乘积再缩放；同一设备重跑 `decoys=2`，两次假模式均为不同的高熵数值。

详细设计边界见 [本地 VM 保护文档](../../docs/Lua本地VM保护.md) 的 `vmp` 章节。单元测试位于 [LocalVmHardeningTest.java](../../app/src/test/java/mituran/gglua/tool/LocalVmHardeningTest.java)，包含上述真机结果形态的 mock 回归；最终全量 `22 suites / 165 tests / 0 failures`，并成功 `:app:assembleDebug`。

## 重新构建

先在仓库根目录执行 `.\gradlew.bat :app:compileDebugJavaWithJavac`，然后：

```powershell
.\samples\vmp-real-check\tools\BuildSample.ps1 -SdkRoot $env:ANDROID_HOME -JavaHome $env:JAVA_HOME -OutDir .\samples\vmp-real-check\out
```

构建脚本会重新生成签名 APK，并用当前 ggtool 的 `LocalLuaVm.compile` 导出脚本。受保护产物每次导出的随机编码不同，所以重建后的 `.luac`/APK SHA-256 可以与上表不同；行为与源码相同。最终真机证据对应上表列出的原始产物哈希（不要把重建产物与旧证据混为同一次导出）。
