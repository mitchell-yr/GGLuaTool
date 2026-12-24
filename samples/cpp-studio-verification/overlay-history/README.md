# 真实悬浮窗：安全开关历史恢复、OFF 停止调度与点击写入

2026-12-23 在 MI 8（`e848a359`，Android 10 / API 29，arm64-v8a，1080×2248 @ 440dpi）上，用
真实的悬浮窗控件、真实的 `InjectionOverlay` 调度和当前 `libggtool_runtime.so` 执行了一轮
冷启动回归。输入通过 `adb shell input tap` 投递到悬浮窗进程，不是直接调用 C++ 模块；读取目标
由 `com.ggtool.vmpfixture` 的 JNI `NativeFixture.snapshot()` 完成。没有修改主 App、运行器、
插件、注入器、SDK ABI 或项目 schema。

## 验证载体

- **被验证的运行器**：测试包内的 `classes2.dex` 是当前
  `app/src/main/assets/inject/bridge.dex`，SHA-256 `b477daf01b8aec556d6ba6321f8913e51cc06fc1ef5b03039fa8f551643843ee`；
  `lib/arm64-v8a/libggtool_runtime.so` 是当前资产，8,248 bytes，SHA-256
  `a2332e8c305c5a3077803eff0ee628e8cd34d42a03c16ee1ae1153ea3b77f4c9`。两者都与历史
  [overlay-v2 注入包](../overlay-v2/UILab-periodic-injected.apk)中的对应条目逐字一致。
- **容器**：以该历史注入包为测试壳，保留其原始靶场入口 dex、bridge dex、运行器和已修改的
  清单；换入新的模块与 `assets/ggtool_inject.json` 后用本机 Android Debug 密钥重新签名。
  因此 [overlay-history-injected.apk](artifacts/overlay-history-injected.apk) 是专用验收包，
  不是 App 的发布产物，也不作为注入器签名测试的替代。
- **模块**：`samples/cpp-authoring/native/ui.cpp` 经本轮重新构建的设备测试
  `AuthoringCheck`、GGTool Clang 0.5.0 编译得到。完整运行仍输出 20 个模块通过和
  `SDK CHECK PASS`，见 [插件编译及消息回归](logs/plugin-compile-and-message-regression.txt)；
  本轮从中拉取的 `last-native_ui.so` 即 [native_ui.so](artifacts/native_ui.so)。该示例只在
  `event=click,id=apply` 且 `arm=true` 时写 T1；纯 tick、`arm` 的 change 事件不会写。
- **控件配置**：[native-ui-config.json](artifacts/native-ui-config.json) 将新验收包的 `arm`
  初始值设为 `false`、`speed` 初始值设为 `75`，按钮事件为 `id=apply,event=click`，模块周期
  设为 1000 ms。`pm clear com.ggtool.vmpfixture` 清除旧偏好后，在 MIUI 设置页重新允许
  “显示在应用上层”，未使用测试修改系统权限以外的入口。

| 产物 | 大小（bytes） | SHA-256 |
| --- | ---: | --- |
| [overlay-history-injected.apk](artifacts/overlay-history-injected.apk) | 275,200 | `b4cf255c80d584d9ca10182c07c1990f128482b83f0a2566feaf03326b203510` |
| [native_ui.so](artifacts/native_ui.so) | 689,712 | `95ef01818c09c6e0f1a6cb6ad19fc522d2b21c62fcfc2b8a357fe9b4c61eb925` |
| [native-ui-config.json](artifacts/native-ui-config.json) | 10,945 | `2a3fe8b720fdb0ab11314afbbe2f5ded5dbdf9916ff95a7b1163c2e29652516b` |

最终 APK 安装后在设备上 `sha256sum` 回读相同。该 APK 保留下来的 `classes2.dex`、运行器和
模块摘要也分别与上表或当前 App 资产一致。

## 实测结果

设备完整标签输出分别保存在 [session1](logs/session1-queued-arm-and-first-ticks.txt)、
[session2 完整日志](logs/session2-full.txt) 和 [session3 完整日志](logs/session3-off-refusal-full.txt)。
以下时间均取自这些原始 logcat 行的主线程/调度线程时间；偏好 XML 来自
`run-as com.ggtool.vmpfixture cat shared_prefs/ggtool_overlay_ui.xml`。

### 1. 首次无历史值：默认关闭、OFF 排队、ON 投递，随后 OFF 停止

测试前 `pm clear`，首次展开并进入控件页时没有 `ggtool_overlay_ui.xml`。从
[首次控件截图](screenshots/02-fresh-controls.png)可见默认值；随即点 `arm` 时日志为
`UI_EVENT key=arm event=change value=true ... seq=1 active=false`，说明点击前的快照确为关。
总开关 OFF 时该事件只置为待投递，没有 `UI_REQUEST` 或 `EXEC`；偏好此时写入
`value_arm=true`。

点击顶部总开关 ON 后：

- `23:49:28.532 STATE enabled=true`，首个请求为 `seq=1,event=change,id=arm,value=true`，C++ 返回
  `idle rc=0`；这是刚才 OFF 时排队的真实控件事件。
- 之后 `n=2…5` 均为 `event="",id="",value=""` 的纯 tick，快照仍为 `arm=true,speed=75`，
  C++ 均返回 `idle`。不存在把纯 tick 当作按钮操作的情况。
- 控件页保持打开时再点顶部总开关 OFF：最后一条执行是 `23:49:40.189 EXEC ... n=12`，
  `23:49:40.822 STATE enabled=false`，随后 3.75 秒内到 `23:49:44.572` 的 JNI DUMP 都没有新的
  `UI_REQUEST` 或 `EXEC`，目标仍为 `target=1121,555,79,888,2468,1357`，见
  [OFF 停止日志](logs/session1-off-stops.txt)。
- OFF 期间把滑杆点到 80：`UI_EVENT key=speed event=change value=80 ... seq=2 active=false`，
  没有执行；偏好为 `value_arm=true,value_speed=80`，见
  [保存 speed 日志](logs/session1-save-speed80.txt)。此处只改浮窗本地值，未触碰 native 目标。

### 2. 冷启动后恢复为开：只做纯 tick，真实按钮才写入

强制结束进程（`pidof` 为空）后重新启动，新 PID 21852。启动日志只有
`PROVIDER_ON_CREATE/CONFIG/INSTALL/OVERLAY_ATTACHED` 和靶场 `ACTIVITY`；总开关仍为 OFF，未
发送任何 `UI_REQUEST`。偏好 XML 仍为 `value_arm=true,value_speed=80`，见
[冷启动日志](logs/session2-cold-launch.txt) 与 [重启前偏好](logs/session2-prefs-before-kill.xml)。

点总开关 ON 后观察 3.6 秒：

- 首条执行是 `23:50:19.550 EXEC ... n=1 result=idle rc=0`，请求为
  `seq=0,event="",id="",value="",values={"arm":"true",...,"speed":"80",...}`。`seq=0` 和空事件
  说明恢复的是值快照，不是重新发送了控件事件；期间 **0 条 `UI_EVENT`**。
- 恢复后的连续四次执行 `n=1…4` 全部 `idle`，JNI DUMP
  `23:50:23.162 target=1121,555,79,888,2468,1357 shadow=...`：即使 `arm=true` 且 `speed=80`，
  没有真实点击就不写入。见 [恢复为开日志](logs/session2-restored-on-ticks.txt)。

在悬浮窗的控件页真实点“发送到 C++”：

- `23:50:27.843 UI_EVENT key=apply event=click value=1 target=m_0a11ab01 seq=1 active=true`；
- `23:50:27.854` 的请求是 `seq=1,event=click,id=apply,value=1`，快照仍为 `arm=true`、`speed=80`；
- `23:50:27.936 EXEC ... n=9 result=applied 80 rc=0`；
- JNI 独立读回 `23:50:29.500 target=1121,80,79,888,2468,1357 shadow=1100,600,100,900,2500,1400`。
  仅 T1 从 555 变为 80，其余 target 和 shadow 均未变。见
  [点击写入日志](logs/session2-click-applied80.txt) 与[写入后的界面](screenshots/07-click-applied80.png)。

### 3. 周期节拍、串行执行与 OFF：单模块观测

[session2 完整日志](logs/session2-full.txt)里总开关启用期间共有 17 条纯 tick、1 条 click 请求和
18 条对应 `EXEC`。每条 `EXEC` 都在下一条 `UI_REQUEST` 前完成，全部由同一后台线程（PID
21852 / TID 22406）执行。排除 click 占用的那个周期，相邻纯 tick 间隔为
**1.055–1.064 秒**；包含 click 的跨度是 2.035 秒，不是定时器额外停顿。

第二次 OFF 的日志：最后一条执行 `23:50:37.470 EXEC n=18 result=idle rc=0`，
`23:50:37.860 STATE enabled=false`，到 `23:50:41.494` 的 JNI DUMP 仍为
`target=1121,80,...` 但没有新的请求或执行。OFF 只停止后续调用，不撤销之前的写入，这与设计
和浮窗提示一致；见 [结束 OFF 日志](logs/session2-full.txt)及[停止后的界面](screenshots/08-final-off-stopped80.png)。

### 4. 保存为关并再次冷启动：真实点击被拒绝、目标不变

总开关 OFF 时点 `arm`，记录 `23:50:57.110 UI_EVENT key=arm event=change value=false ... seq=2 active=false`，
偏好变为 `value_arm=false,value_speed=80`，见
[保存关的日志](logs/session2-save-off-event.txt)。随后再次强停并冷启动，新 PID 23629；打开
控件页、总开关 ON 后，周期请求快照为 `arm=false,speed=80`，四次 tick 均 `idle`。

真实点按钮得到：

- `23:51:10.831 UI_EVENT key=apply event=click value=1 ... seq=1 active=true`；
- `23:51:10.913 UI_REQUEST ... "event":"click","id":"apply","value":"1",... "arm":"false","speed":"80"`；
- 同一时刻 `EXEC ... n=5 result=refused: arm is OFF rc=50`；
- JNI 读回 `23:51:12.100 target=1121,555,79,888,2468,1357 shadow=1100,600,100,900,2500,1400`，
  整个数组与基线一致。见 [关闭状态真实点击日志](logs/session3-off-refusal-full.txt)与
  [拒绝后的界面](screenshots/09-restored-off-click-refused50.png)。

验证后经靶场显式 `RESET` 广播恢复完整初始快照，并再次 DUMP 确认，见
[fixture-reset.txt](logs/fixture-reset.txt)。

## 结论范围与仍未覆盖

本轮补强了设计 11.5 的三条证据：**无历史值初始关闭、分别保存开/关后冷启动恢复、恢复为开
不触发按钮事件；总开关 OFF 后三秒以上无后续调度；真实点击经浮窗→原运行器→当前插件编译的
生产 UI 示例写入 T1 并由 JNI 独立读回**。这些都是单模块、同一私有靶场的实测。

以下仍未在这一轮验证，不勾选相关设计项：多模块之间的串行/排队、其他输入控件和输入法提交、
真实 500/2000 ms 等全部间隔组合、总开关 ON/OFF 时执行中模块的边界、修改源码重注入后必须
重启目标、同项目旧式手写模块与高级模块同时运行、编辑器配方持久化，以及首次使用者任务。
G2a 仍为 0 人，G2b 未通过，M4B 继续暂缓。未发现需要修改生产运行器的缺陷。

测试包已卸载；原靶场包从本轮开始前的 APK 备份恢复，设备回读 SHA-256
`66f1f624439173a6ed966ae14004d18c2bd34c71113204cdba1ba8b8a67e3a0b`，其悬浮窗权限重新允许，
进程未启动且临时 `com.ggtool.authoring.check` 不存在；见 [恢复后的设备状态](logs/device-after-restore.txt)。

## 重新产出与复现

`artifacts/native_ui.so` 来自本轮 `AuthoringCheck` 运行后设备上的
`Android/data/com.ggtool.authoring.check/files/last-native_ui.so`。可用
`repackage.py` 从仓库内历史 UILab 测试壳和该二进制重新生成未签名包；随后用 Android SDK
的 `zipalign` 与 `apksigner` 配合本机 Android Debug keystore 签名，所得 APK SHA-256 应与
上表一致：

```powershell
python samples/cpp-studio-verification/overlay-history/repackage.py
# 将 build/overlay-history-check/repacked-unsigned.apk 以 4 字节对齐后执行 apksigner sign；
# 输入为上面脚本输出，签名输出去 build/overlay-history-check/repacked.apk。
```

实际交互使用坐标点击（1080×2248 屏幕），顺序和坐标可由截图与日志复现：折叠气泡
`(975,2050)`、控件标签 `(461,1814)`、总开关展开后 `(1019,827)`、`arm` `(956,1248)`、滑杆
`(850,1642)`、按钮 `(645,1986)`。验证包先 `pm clear`，再在 MIUI“显示在应用上层”设置允许，
否则清数据后 `SYSTEM_ALERT_WINDOW` 会回到 ignore。每次冷启动用
`am force-stop com.ggtool.vmpfixture` 后从启动器打开，不保留进程内状态。

完整源码和交付物 SHA-256 见 [logs/sha256.txt](logs/sha256.txt)。
