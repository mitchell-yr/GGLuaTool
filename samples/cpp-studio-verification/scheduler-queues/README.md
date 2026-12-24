# 真机调度：多模块排队、执行中 OFF、旧式与高级共存、重注入重启

日期：2026-12-24。**设备为小米 `M2012K10C`，序列号 `oftw7tjrjfmnbm4x`，Android 11 / API 30，arm64-v8a，1080×2400。** 原验收机 MI 8 `e848a359` 在本轮已不在 ADB 中；以下真实设备结果全部来自 M2012K10C，不写成 MI 8 结果。插件为 GGTool Clang 0.5.0，安装包 SHA-256 `446aca5abf0dc03f50c846c1f09476853a8ba5fc68c60f0e624c33051e247aa3`。

## 载体与可复现性

- 新探针源码在 [`samples/cpp-authoring/scheduler/`](../../cpp-authoring/scheduler/)；均通过 Android 29 NDK `-std=c++17 -O2 -Wall -Wextra -Werror` 严格编译。
- `AuthoringCheck` 新增 compile-only 分支，走真实 `CppBuildInputs` → `CppBuilder` → 插件服务 → ELF 校验路径。一次完整设备运行中原有 21 个运行用例继续全过，6 个调度探针成功编译并写入 `last-*.so`，最终 `SDK CHECK PASS` / `INSTRUMENTATION_CODE: -1`，见 [`api30-probe-compile-first.txt`](logs/api30-probe-compile-first.txt)。
- 六个实际插件产物保存在 [`artifacts/`](artifacts/)：`sched_a.so`、`sched_b_legacy.so`、`sched_c.so`、`inflight_probe.so`、`version_v1.so`、`version_v2.so`。其中 `sched_b_legacy` 是直接手写旧签名 `gg_user_entry`、不含 `ggtool.h`/`GG_MODULE` 的源码；其余使用高级 SDK。
- [`repackage.py`](repackage.py) 从既有 UILab 测试壳保留原靶场 launcher、当前 `classes2.dex`（bridge `b477…43ee`）和 `libggtool_runtime.so`（`a233…f4c9`），只替换 `ggtool_inject.json` 与模块库。四个测试包及其实际配置在 [`artifacts/`](artifacts/) 与 [`artifacts/configs/`](artifacts/configs/)。它们是测试包，不是 App 发布产物。
- 所有安装经 `adb install -r -t -g`，重签后安装哈希与产物一致；本轮另外修正了测试壳重建时 `resources.arsc` 应保持 stored 以通过 Android 11 安装校验的问题。悬浮窗由 `adb shell input tap` 真实点击，不是直接调用 Activity/调度方法。

## 1. 500/1000/2000 ms 三模块同项目排队、串行与 OFF

配置 `cadence`：同一 `ggtool_inject.json` 中三个 enabled 模块同时存在、总开关初始 OFF：

| 模块 | 实现 | 设置间隔 | 每次实际工作 | 观察请求/EXEC | EXEC→下次请求最小/最大 | 本次实测次数 |
| --- | --- | ---: | ---: | ---: | --- | --- |
| m_500_adv | 高级 SDK / `sched_a.so` | 500 ms | 220 ms 休眠 | 28 / 28 | 566 / 692 ms | 28 |
| m_1000_legacy | 旧式手写 `gg_user_entry` / `sched_b_legacy.so` | 1000 ms | 180 ms 休眠 | 18 / 18 | 1049 / 1177 ms | 18 |
| m_2000_adv | 高级 SDK / `sched_c.so` | 2000 ms | 260 ms 休眠 | 9 / 9 | 2322 / 2333 ms | 9 |

探针故意在业务体内休眠以放大排队现象；这是调度测试替身行为，普通配方不应这样阻塞。原始 [`cadence-threadtime.log`](logs/cadence-threadtime.log) 显示：

- 55 条 `UI_REQUEST` 与 55 条 `EXEC` 一一对应，全部 `TID=23573`，同一后台线程；按时间排序严格交替为“请求 → 同模块 EXEC → 下一条请求”，没有任何跨模块重叠。
- 每次 `UI_REQUEST` 到对应 `EXEC` 的实测耗时与源码休眠一致：220–223 / 180–182 / 261–262 ms。
- 调度器在模块完成后计时下个周期；三个模块的 EXEC→下次请求间隔均不小于各自设定值。因 80 ms 轮询与其它模块排队，实际可能更长；这不是硬实时定时器。
- 三个模块的返回计数各自递增且保持到本次会话结束，旧式手写结果 `legacy-handwritten n=… rc=0` 与两个高级 SDK 模块结果同时可见。见[运行中截图（三模块）](screenshots/02-cadence-running.png)。
- `10:33:40.900` 最后一条 EXEC；`10:33:40.977` 真实点击总开关得到 `STATE enabled=false`；`10:34:06.452` 插入 `QueueProbe: OBSERVED_AFTER_OFF_QUIET_WINDOW`，其间 **25.475 秒 0 条 UI_REQUEST/EXEC**。见[停止后的截图](screenshots/03-cadence-stopped.png)。

## 2. 总开关在执行体中间关闭

配置 `inflight`：单模块 `m_inflight`，每次 native 先休眠 1500 ms，醒来后再递增自身静态计数并返回 `inflight-completed n=…`。原始 [`inflight-threadtime.log`](logs/inflight-threadtime.log)：

- 第一次 ON：`10:34:53.127 STATE enabled=true` 与 `UI_REQUEST module=m_inflight`；`10:34:54.198 STATE enabled=false`，距请求 **1071 ms**，小于 1500 ms 执行体，此时 native 尚未返回；本会话未出现该次 `EXEC`。
- 等待其返回后再次 ON（`10:35:00.961`）：`10:35:02.462 EXEC module=m_inflight n=1 result=inflight-completed n=2 rc=0`。运行器会话计数重新从 1，而 `.so` 内计数已是 **2**，证明被 OFF 穿越的第一次 native 调用确实运行到睡眠结束并完成了计数；OFF 只停止后续调度，不取消已在执行的调用，也不回滚它的副作用。
- 第二会话正常周期继续：`10:35:04.481` 请求 → `10:35:05.983 EXEC … n=2 result=inflight-completed n=3`。随后 `10:35:08.009` 再次请求，`10:35:09.458 STATE enabled=false`（1449 ms 后，仍小于 1500 ms）；此后到 `10:35:13.028` 的观察标记没有任何 `EXEC` 或新 `UI_REQUEST`。
- 注：运行器日志的 `n=` 是“本次 ON 会话的执行序号”，SDK 返回串里的 `n=` 是库内静态计数，两者不是同一计数器。证据截图为 [OFF 后停止态](screenshots/05-inflight-after-off.png)、[第二次会话返回 n=2](screenshots/06-inflight-second-on-count2.png)。

## 3. 重新注入安装、进程重启与新库版本

配置 `version` 的单次模块 id 固定 `m_vercheck`、库文件名固定 `libggm_m_vercheck.so`。`version-v1` 包内是插件编译的 `version_v1.so`，`version-v2` 包内是重新编译的 `version_v2.so`，其余壳、SDK、运行器相同。

- v1 安装回读哈希 `d4ed…aaf0`；目标进程 PID **24404**，真实 ON 后 `10:35:34.757 EXEC module=m_vercheck n=1 result=library-version=v1 rc=0`，见 [`version-v1.log`](logs/version-v1.log) 和 [v1 截图](screenshots/08-version-v1.png)。
- 在 v1 进程仍存活时 `adb install -r -t -g version-v2.apk`；安装后立即 `pidof` 为空，系统已结束旧进程；安装包回读 SHA-256 `2accc4…85ff`，与 v2 产物一致。
- 重新启动得到新 PID **24671**，展开浮窗点 ON 后 `10:35:50.754 EXEC module=m_vercheck n=1 result=library-version=v2 rc=0`，见 [`version-v2.log`](logs/version-v2.log) 和 [v2 截图](screenshots/09-version-v2.png)。
- 这验证实际安装更新包迫使目标结束，随后启动的新进程才加载新库；不是运行时热替换。源码/产物修改后的“请重新注入并强制停止重启”界面文案由 JVM 契约测试覆盖，未在本设备截图点验。

## 限制

- 这是 `M2012K10C / Android 11 / API 30` 的结果，不是已下线的 MI 8。它覆盖应用层调度和真实插件编译，但 Android 版本不同。
- 周期探针是专门编写的测试替身（精确休眠时长、固定返回文本），不是普通业务配方性能测量；只证明当前运行器实际调度行为。
- 测试包、编译工具包和插件在验收后已从该设备卸载，`com.ggtool.vmpfixture` 无 PID；见 [`device-cleanup.txt`](logs/device-cleanup.txt)。该设备开始前没有这些三个包，因此是本轮新增后清理。
- 同一批源码第二次用插件编译得到同样大小但不同 SHA-256 的 `.so`（例如 `sched_a` 第一次 `f176…c95b`，第二次 `6c88…0149`）。核对第一次保留产物：ELF `DT_SONAME` 是 `libggm_c9e3181a7fdab023d104596b.so`，这是插件给该次编译任务生成的库身份；`AuthoringCheck` 每次创建新的临时项目，第二次任务的身份不同，等长 SONAME 写入 `.dynstr` 后使整文件 SHA 改变而文件大小不变。这解释了为什么产物 SHA 不能当成源码是否变化的依据；工作台用 `CppBuildInputs` 的源码/头内容摘要判断重编。该探针不是可复现构建，产品也不宣称逐字节可复现。

设备信息、环境、产物哈希和截图分别见 [`device.txt`](logs/device.txt)、[`environment.txt`](logs/environment.txt)、[`sha256.txt`](logs/sha256.txt) 与 [`screenshots/`](screenshots/)。
